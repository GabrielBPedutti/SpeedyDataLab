package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.payload.CoBrokerFields;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.erroDeValidacao;

final class ScenarioPayloadParser {

    record Value(String record, String name, String value, String key, JsonNode definition) {

        String normalized() {
            return Synthetic.normalized(name).replaceFirst("\\d+$", "");
        }
    }

    record Item(String product, String movement, String channel, String profile, String step, boolean returned,
            Map<String, Object> options, Map<String, Object> overrides, String previousPolicy) {
    }

    private final Catalog catalogoDeContratos;

    ScenarioPayloadParser(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    List<Item> interpretar(MassaImporter.FileOutput arquivo, PayloadSource origem, String indicio) {
        String texto = new String(Base64.getDecoder().decode(arquivo.contentBase64()),
                Charset.forName(arquivo.encoding()));
        String bom = texto.startsWith("\uFEFF") ? "\uFEFF" : "";
        if (!bom.isEmpty()) {
            texto = texto.substring(1);
        }
        if (arquivo.format().equals("BATCH")) {
            var envelopes = new ArrayList<Integer>();
            var cabecalhos = java.util.regex.Pattern.compile("(?m)^(?:HE|01)").matcher(texto);

            while (cabecalhos.find()) {
                envelopes.add(cabecalhos.start());
            }
            if (envelopes.size() > 1) {
                var interpretado = new ArrayList<Item>();
                for (int indice = 0; indice < envelopes.size(); indice++) {
                    String parte = bom + texto.substring(envelopes.get(indice),
                            indice + 1 < envelopes.size() ? envelopes.get(indice + 1) : texto.length());
                    var filho = new MassaImporter.FileOutput(arquivo.name(), arquivo.format(), arquivo.encoding(),
                            arquivo.contract(), arquivo.layout(),
                            Base64.getEncoder().encodeToString(parte.getBytes(Charset.forName(arquivo.encoding()))));
                    var origemFilha = new PayloadSource(origem.name(),
                            (origem.step() == null ? "arquivo" : origem.step()) + "-lote-" + (indice + 1),
                                    origem.movement(),
                            origem.direction());
                    interpretado.addAll(interpretar(filho, origemFilha, indicio));
                }

                return interpretado;
            }

            List<String> linhas = texto.lines().toList();
            String raiz = arquivo.layout().equals("santander-emissao-propostas") || arquivo.layout().endsWith("-TProcesso")
                    || arquivo.layout().contains("5177Apolice") ? "05"
                            : arquivo.layout().endsWith("Parcela") ? "P2"
                                    : arquivo.layout().endsWith("Comissao") ? "C4" : "CT";
            long quantidade = linhas.stream().filter(linha -> linha.startsWith(raiz)).count();
            if (quantidade > 1) {
                long clientes = linhas.stream().filter(linha -> linha.startsWith("CL")).count();
                if (clientes > 1 && clientes != quantidade) {
                    throw erroDeValidacao("Agrupamento de segurados e apolices ambiguo");
                }

                String limite = clientes == quantidade ? "CL" : raiz;
                var inicios = new ArrayList<Integer>();
                var iniciosDasLinhas = java.util.regex.Pattern.compile("(?m)^" + java.util.regex.Pattern.quote(limite))
                        .matcher(texto);
                while (iniciosDasLinhas.find()) {
                    inicios.add(iniciosDasLinhas.start());
                }

                var interpretado = new ArrayList<Item>();
                String cabecalho = bom + texto.substring(0, inicios.get(0));

                for (int indice = 0; indice < inicios.size(); indice++) {
                    String parte = cabecalho
                            + texto.substring(inicios.get(indice), indice + 1 < inicios.size() ? inicios.get(indice
                                + 1) : texto.length());
                    var filho = new MassaImporter.FileOutput(arquivo.name(), arquivo.format(), arquivo.encoding(),
                            arquivo.contract(), arquivo.layout(),
                            Base64.getEncoder().encodeToString(parte.getBytes(Charset.forName(arquivo.encoding()))));
                    var origemFilha = new PayloadSource(origem.name(),
                            (origem.step() == null
                                    ? (ScenarioNames.obterOrdemNoNome(origem.name()) == null ? "arquivo"
                                            : "passo-" + ScenarioNames.obterOrdemNoNome(origem.name()))
                                    : origem.step()) + "-registro-" + (indice + 1),
                            origem.movement(), origem.direction());
                    interpretado.addAll(interpretar(filho, origemFilha, indicio));
                }

                return interpretado;
            }
        }

        var valores = new ArrayList<Value>();
        String produto, movimento, canal = arquivo.format(), perfil;
        boolean retornado = false;

        try {
            if (canal.equals("JSON")) {
                String contrato = switch (arquivo.contract() == null ? "" : arquivo.contract()) {
                    case "AC-PropostaRequest" -> "PropostaRequest";
                    case "ACHDI-CotacaoRequest" -> "CotacaoRequest";
                    default -> arquivo.contract();
                };
                movimento = switch (contrato == null ? "" : contrato) {
                    case "CotacaoRequest" -> "COTACAO";
                    case "PropostaRequest" -> "EMISSAO";
                    case "CrivoRequest" -> "CRIVO";
                    case "VistoriaRequest" -> "VISTORIA";
                    default -> throw erroDeValidacao("Contrato JSON sem movimento de cenario");
                };
                JsonNode raiz = Catalog.JSON.readTree(texto);
                coletarValoresJson(raiz, contrato, 0, valores);
                produto = identificarProdutoDaRequisicao(buscarValor(valores, "codigoseguradora"));
            } else if (canal.equals("XML")) {
                Document documento = ExportContracts.parse(texto);
                Element raiz = documento.getDocumentElement();
                if (!obterNomeLocal(raiz).equals("xmlEntrada")) {
                    var entradas = documento.getElementsByTagNameNS("*", "xmlEntrada");
                    if (entradas.getLength() != 1) {
                        throw erroDeValidacao("XML sem proposta SA inequivoca");
                    }

                    Element entrada = (Element) entradas.item(0);
                    if (entrada.getFirstChild() instanceof Element) {
                        raiz = entrada;
                    } else {
                        raiz = ExportContracts.parse(entrada.getTextContent()).getDocumentElement();
                    }
                }
                if (!obterNomeLocal(raiz).equals("xmlEntrada")) {
                    throw erroDeValidacao("Contrato XML sem movimento de cenario");
                }
                coletarValoresXml(raiz, valores);
                movimento = "EMISSAO";
                produto = "SA";
                if (!"0142".equals(preencherComZeros(buscarValor(valores, "codigoseguradora"), 4))) {
                    throw erroDeValidacao("Seguradora do XML contradiz SA");
                }
            } else if (canal.equals("BATCH")) {
                JsonNode layout = catalogoDeContratos.layout(arquivo.layout());
                produto = identificarProdutoDoLayout(arquivo.layout(), indicio);
                retornado = !arquivo.layout().endsWith("-TProcesso")
                        && !arquivo.layout().equals("santander-emissao-propostas");
                var contagens = new HashMap<String, Integer>();
                int raizes = 0;
                var tiposPessoa = Record13Layouts.originalTypes(texto);

                for (String linha : texto.lines().toList()) {
                    if (linha.isBlank() || PositionalVariants.literalMarker(arquivo.layout(), linha)) {
                        continue;
                    }
                    if (linha.length() < 2) {
                        throw erroDeValidacao("Registro posicional incompleto");
                    }

                    String codigo = linha.substring(0, 2);
                    int ocorrencia = contagens.merge(codigo, 1, Integer::sum);
                    if (codigo.equals(retornado && !produto.equals("ACAllianz") ? "CT" : "05")) {
                        raizes++;
                    }

                    JsonNode registro = null;
                    for (JsonNode registroCatalogo : layout.path("registros")) {
                        if (registroCatalogo.path("codigo").asText().equals(codigo)) {
                            registro = registroCatalogo;
                        }
                    }
                    if (registro == null) {
                        throw erroDeValidacao("Registro fora do layout");
                    }
                    registro = codigo.equals("13") && Record13Layouts.supports(arquivo.layout())
                            ? Record13Layouts.view(arquivo.layout(),
                                    tiposPessoa.getOrDefault(linha.substring(2, 14), "UNKNOWN"), linha)
                            : PositionalVariants.record(arquivo.layout(), registro, linha);
                    for (JsonNode campoCatalogo : registro.path("campos")) {
                        int inicio = campoCatalogo.path("inicio").asInt() - 1, fim = campoCatalogo.path("fim").asInt();
                        if (fim > linha.length()) {
                            throw erroDeValidacao("Registro menor que o layout");
                        }

                        String nome = campoCatalogo.path("nome").asText();
                        valores.add(new Value(codigo, nome, linha.substring(inicio, fim).strip(),
                                "batch." + (retornado ? "VOLTA" : "IDA") + "." + codigo + "." + nome
                                        + (ocorrencia > 1 ? "[" + ocorrencia + "]" : ""),
                                campoCatalogo));
                    }
                }
                if (raizes > 1) {
                    throw erroDeValidacao("Arquivo com varias propostas/apolices exige separacao por passos");
                }

                String seguradora = valores.stream()
                        .filter(valorExtraido -> valorExtraido.normalized().contains("susep")
                            || valorExtraido.normalized().equals("codigodaseguradora")
                                || valorExtraido.normalized().equals("codigoseguradora"))
                        .map(Value::value)
                        .filter(valor -> !valor.isBlank())
                        .findFirst()
                        .orElse("");
                if (!seguradora.isBlank() && !preencherComZeros(seguradora, 4).equals(
                        Map.of("SA", "1589", "ACSA", "1589", "ACAllianz", "5177", "ACHDI", "6572").get(produto))) {
                    throw erroDeValidacao("Seguradora do arquivo contradiz o produto");
                }
                if (!retornado) {
                    movimento = "EMISSAO";
                } else if (arquivo.layout().endsWith("PropostasRecusadas")) {
                    movimento = "RECUSA";
                } else if (arquivo.layout().endsWith("Parcela")) {
                    movimento = "PARCELA";
                } else if (arquivo.layout().endsWith("Comissao")) {
                    movimento = "COMISSAO";
                } else if (arquivo.layout().endsWith("ParcelaComissao")) {
                    movimento = ScenarioNames.identificarMovimentoPeloNome(origem.name());
                    if (movimento == null) {
                        throw erroDeValidacao("Parcela/comissao sem identificacao inequivoca");
                    }
                } else {
                    String tipo = valores.stream()
                            .filter(valorExtraido -> valorExtraido.normalized().startsWith("codigodotipodecontrato")
                                    || valorExtraido.normalized().equals("tipocontrato")
                                    || valorExtraido.normalized().equals("codigooperacaoorigem"))
                            .map(Value::value)
                            .findFirst()
                            .orElse("");
                    int codigo = lerInteiro(tipo);
                    movimento = produto.equals("SA") ? switch (codigo) {
                        case 1 -> "EMISSAO";
                        case 2 -> "RENOVACAO";
                        case 3, 6 -> "ENDOSSO";
                        case 5 -> "CANCELAMENTO";
                        default -> throw erroDeValidacao("Tipo de contrato DOC SA desconhecido");
                    } : switch (codigo) {
                        case 1 -> "EMISSAO";
                        case 4 -> "ENDOSSO";
                        case 12 -> "CANCELAMENTO";
                        case 15 -> "RENOVACAO";
                        default -> throw erroDeValidacao("Tipo de contrato desconhecido");
                    };
                }
            } else {
                throw erroDeValidacao("Arquivo sem movimento de cenario");
            }
        } catch (IllegalArgumentException excecao) {
            throw excecao;
        } catch (Exception excecao) {
            throw erroDeValidacao("Estrutura de movimento invalida");
        }
        if (origem.movement() != null && !origem.movement().equals(movimento)) {
            throw erroDeValidacao("Passo e conteudo indicam movimentos diferentes");
        }

        String movimentoDoNome = ScenarioNames.identificarMovimentoPeloNome(origem.name());
        if (movimentoDoNome != null && !movimentoDoNome.equals(movimento)) {
            throw erroDeValidacao("Nome e conteudo indicam movimentos diferentes");
        }

        var opcoes = extrairOpcoes(valores, retornado, produto);
        if (retornado && produto.equals("SA") && movimento.equals("EMISSAO") && opcoes.containsKey("proposal")) {
            String proposta = preencherComZeros(opcoes.get("proposal").toString(), 12);
            opcoes.put("proposal", proposta);
            // The SA positional parser only accepts proposals beginning with zero.
            // A DOC carrying a twelve-digit nonzero prefix can only be regenerated via XML.
            if (proposta.charAt(0) != '0') {
                canal = "XML";
            }
        }

        for (Value valorExtraido : valores) {
            if (List.of("dataatual", "datatransmissaoproposta").contains(valorExtraido.normalized())
                    && !valorExtraido.value().isBlank()) {
                opcoes.put("__referenceDate", interpretarData(valorExtraido.value()).toString());
                break;
            }
        }

        var coberturas = valores.stream()
                .filter(valorExtraido -> valorExtraido.normalized().contains("codigocobertura")
                    || valorExtraido.normalized().equals("codigodacobertura"))
                .filter(valorExtraido -> !valorExtraido.value().isBlank())
                .map(valorExtraido -> lerInteiro(valorExtraido.value()))
                .toList();
        perfil = produto.equals("SA") ? (coberturas.contains(1) || coberturas.contains(198) ? "CASCO" : "RCF")
                : "PADRAO";
        var personalizacoes = new LinkedHashMap<String, Object>();
        var campos = new HashSet<String>();

        for (JsonNode campoCatalogo : catalogoDeContratos.generationFields(produto, movimento, canal)) {
            campos.add(campoCatalogo.path("key").asText());
        }

        for (Value valorExtraido : valores) {
            String nomeNormalizado = valorExtraido.normalized();
            if (temTratamentoControlado(nomeNormalizado) && !CoBrokerFields.key(valorExtraido.key())
                    || nomeNormalizado.startsWith("tipoderegistro")
                    || nomeNormalizado.equals("tiporegistro") || nomeNormalizado.contains("filler")
                        || nomeNormalizado.equals("fill") || nomeNormalizado.startsWith("ignorar")
                    || nomeNormalizado.contains("sequencial") || nomeNormalizado.contains("quantidade")
                        && nomeNormalizado.contains("registro")) {
                continue;
            }
            if (nomeNormalizado.startsWith("data") && nomeNormalizado.contains("vencimento")
                    && List.of("CR", "15", "PropostaParcelaRequest").contains(valorExtraido.record())
                    && opcoes.containsKey("startDate")) {
                int ocorrencia = valorExtraido.key().startsWith("batch.")
                        ? Integer.parseInt(obterIndice(valorExtraido.key()))
                        : Integer.parseInt(valorExtraido.key().split("\\.")[2]);
                if (interpretarData(valorExtraido.value())
                        .equals(LocalDate.parse(opcoes.get("startDate").toString()).plusMonths(ocorrencia - 1))) {
                    continue;
                }
            }

            String chaveNormalizada = valorExtraido.key()
                    .replaceAll("\\[\\d+\\]$", "")
                    .replaceAll("(request\\.[^.]+\\.)\\d+\\.", "$1*.");
            if (!campos.contains(chaveNormalizada)) {
                throw erroDeValidacao("Campo importado sem equivalente na geracao: " + valorExtraido.name());
            }

            Object conteudo = valorExtraido.value();
            String tipoPosicional = valorExtraido.definition().path("tipo").asText();
            if (List.of("NUMERO", "DECIMAL").contains(tipoPosicional) && valorExtraido.value().matches("[0-9]+")) {
                boolean dominioLiteral = false;
                for (JsonNode permitido : valorExtraido.definition().path("valoresPermitidos")) {
                    if (permitido.asText().equals(valorExtraido.value())) {
                        dominioLiteral = true;
                    }
                }
                if (!dominioLiteral) {
                    conteudo = valorExtraido.value().replaceFirst("^0+(?!$)", "");
                }
            }

            String tipo = valorExtraido.definition().path("type").asText();
            if (List.of("Long", "Integer", "Double", "BigDecimal").contains(tipo) && !valorExtraido.value().isBlank()) {
                conteudo = new java.math.BigDecimal(valorExtraido.value());
            }
            personalizacoes.put(valorExtraido.key(), conteudo);
        }
        consolidarRepeticoes(personalizacoes);
        String anterior = valores.stream()
                .filter(valorExtraido -> List.of("numeroapoliceanterior", "apoliceanterior")
                    .contains(valorExtraido.normalized()))
                .map(Value::value)
                .filter(valor -> !valor.isBlank() && !valor.matches("0+"))
                .findFirst()
                .orElse("");
        if (!anterior.isBlank()) {
            anterior = montarApoliceCompleta(anterior, opcoes);
        }

        String passo = origem.step() == null ? (ScenarioNames.obterOrdemNoNome(origem.name()) == null ? null
                : "passo-" + ScenarioNames.obterOrdemNoNome(origem.name())) : origem.step();
        var modelo = new LinkedHashMap<String, Object>();
        modelo.put("name", arquivo.name());
        modelo.put("format", arquivo.format());
        modelo.put("encoding", arquivo.encoding());
        modelo.put("layout", arquivo.layout());
        modelo.put("contract", arquivo.contract());
        modelo.put("movement", movimento);
        modelo.put("direction", origem.direction() != null ? origem.direction()
                : canal.equals("XML") ? "SOAP" : canal.equals("JSON") ? "JAVA" : retornado ? "VOLTA" : "IDA");
        modelo.put("contentBase64", arquivo.contentBase64());
        opcoes.put("__sourceArtifacts", List.of(modelo));
        return List.of(new Item(produto, movimento, canal, perfil, passo, retornado, opcoes, personalizacoes, anterior));
    }

    private static void consolidarRepeticoes(Map<String, Object> personalizacoes) {
        var grupos = new LinkedHashMap<String, List<String>>();
        for (String chave : personalizacoes.keySet()) {
            if (chave.startsWith("batch.") || chave.matches("request\\.[^.]+\\.\\d+\\..*")) {
                grupos.computeIfAbsent(chave.startsWith("batch.") ? chave.replaceFirst("\\[\\d+\\]$", "")
                        : chave.replaceFirst("(request\\.[^.]+\\.)\\d+\\.", "$1*."), naoUsado -> new ArrayList<>())
                        .add(chave);
            }
        }

        for (var grupo : grupos.entrySet()) {
            if (grupo.getValue().size() > 1) {
                Object valor = personalizacoes.get(grupo.getValue().get(0));
                if (grupo.getValue().stream().allMatch(chave -> Objects.equals(valor, personalizacoes.get(chave)))) {
                    grupo.getValue().forEach(personalizacoes::remove);
                    personalizacoes.put(grupo.getKey(), valor);
                }
            }
        }
    }

    private void coletarValoresJson(JsonNode raiz, String contrato, int indice, List<Value> saida) {
        for (JsonNode campoCatalogo : catalogoDeContratos.fields(contrato)) {
            String nome = campoCatalogo.path("name").asText();
            JsonNode valor = raiz.get(nome);
            if (valor == null || valor.isNull()) {
                continue;
            }
            if (nome.equals("ListaParcelas") || nome.equals("ListaCoberturas")) {
                String filho = nome.equals("ListaParcelas") ? "PropostaParcelaRequest" : "PropostaCoberturaRequest";
                int indiceItem = 0;

                for (JsonNode linha : valor) {
                    coletarValoresJson(linha, filho, ++indiceItem, saida);
                }
                continue;
            }
            if (valor.isArray() && valor.isEmpty()) {
                continue;
            }
            if (valor.isContainerNode()) {
                throw erroDeValidacao("Colecao sem mapeamento de cenario: " + nome);
            }
            saida.add(new Value(contrato, nome, valor.asText(),
                    "request." + contrato + "." + (indice > 0 ? indice + "." : "") + nome, campoCatalogo));
        }
        if (contrato.equals("PropostaRequest")) {
            for (String nome : List.of("ListaParcelas", "ListaCoberturas")) {
                JsonNode vetor = raiz.path(nome);
                if (!vetor.isMissingNode() && !vetor.isArray()) {
                    throw erroDeValidacao("Colecao de proposta invalida");
                }

                String filho = nome.equals("ListaParcelas") ? "PropostaParcelaRequest" : "PropostaCoberturaRequest";
                int indiceFilho = 0;

                for (JsonNode linha : vetor) {
                    coletarValoresJson(linha, filho, ++indiceFilho, saida);
                }
            }
        }
    }

    private void coletarValoresXml(Element raiz, List<Value> saida) {
        for (JsonNode campo : catalogoDeContratos.xmlFields()) {
            if (CoBrokerFields.NAMES.contains(campo.path("name").asText())) {
                String nome = campo.path("name").asText();
                NodeList nos = raiz.getElementsByTagNameNS("*", nome);
                if (nos.getLength() > 1) {
                    throw erroDeValidacao("Campo XML de corretor duplicado");
                }
                if (nos.getLength() == 1) {
                    saida.add(new Value("XML", nome, nos.item(0).getTextContent(), "xml." + nome, campo));
                }
            }
        }

        for (String contrato : List.of("PropostaRequest", "PropostaParcelaRequest", "PropostaCoberturaRequest")) {
            String grupo = contrato.equals("PropostaParcelaRequest") ? "registro15Parcelas"
                    : contrato.equals("PropostaCoberturaRequest") ? "registro50Cobertura" : null;
            NodeList grupos = grupo == null ? null : raiz.getElementsByTagNameNS("*", grupo);
            int quantidade = grupos == null ? 1 : grupos.getLength();

            for (int indice = 0; indice < quantidade; indice++) {
                for (JsonNode campoCatalogo : catalogoDeContratos.fields(contrato)) {
                    String nome = campoCatalogo.path("name").asText();
                    if (campoCatalogo.path("type").asText().startsWith("List")) {
                        continue;
                    }

                    String tag = Character.toLowerCase(nome.charAt(0)) + nome.substring(1);
                    Element escopo = grupos == null ? raiz : (Element) grupos.item(indice);
                    NodeList nos = escopo.getElementsByTagNameNS("*", tag);
                    // Sanitizer already checks each message policy. Repeated messages remain in the literal template.
                    if (nos.getLength() > 1
                            && Set.of("numeroItemSeguro90", "numeroSequenciaMensagem90", "textoMensagem90")
                                    .contains(tag)) {
                        for (int indiceInterno = 0; indiceInterno < nos.getLength(); indiceInterno++) {
                            if (!nos.item(indiceInterno).getParentNode().getNodeName().equals("registro90Mensagens")) {
                                throw erroDeValidacao("Mensagem XML fora da estrutura");
                            }
                        }
                        continue;
                    }
                    if (nos.getLength() > 1) {
                        throw erroDeValidacao("Campo XML duplicado");
                    }
                    if (nos.getLength() == 1) {
                        saida.add(new Value(contrato, nome, nos.item(0).getTextContent(),
                                "request." + contrato + "." + (grupos != null ? (indice + 1) + "." : "") + nome,
                                        campoCatalogo));
                    }
                }
            }
        }

        for (JsonNode campo : catalogoDeContratos.xmlFields()) {
            String nome = campo.path("name").asText();
            if (!nome.matches(".*\\d{2}$") || saida.stream().anyMatch(valor -> valor.name().equalsIgnoreCase(nome))) {
                continue;
            }

            NodeList nos = raiz.getElementsByTagNameNS("*", nome);
            if (nos.getLength() == 1 && nos.item(0).getChildNodes().getLength() <= 1) {
                saida.add(new Value("XML", nome, nos.item(0).getTextContent(), "xml." + nome, campo));
            }
        }
    }

    private Map<String, Object> extrairOpcoes(List<Value> valores, boolean retornado, String produto) {
        var saida = new LinkedHashMap<String, Object>();
        for (Value valorExtraido : valores) {
            String nomeNormalizado = valorExtraido.normalized(), bruto = valorExtraido.value();
            if (bruto.isBlank()) {
                continue;
            }

            String chave = null;
            if (nomeNormalizado.equals("numeroproposta") || nomeNormalizado.equals("numerodaproposta")
                    || nomeNormalizado.equals("codigodaproposta")) {
                chave = "proposal";
            } else if (nomeNormalizado.contains("sucursal")) {
                chave = "branch";
            } else if (nomeNormalizado.equals("carteira")) {
                chave = "portfolio";
            } else if (nomeNormalizado.equals("apolice") || nomeNormalizado.equals("numeroapolice")
                    || nomeNormalizado.equals("numerodaapolice")) {
                chave = "policyNumber";
            } else if (nomeNormalizado.startsWith("tipopessoa") || nomeNormalizado.equals("tipodepessoa")
                    || nomeNormalizado.equals("codigotipopessoa")) {
                chave = "personType";
            } else if (nomeNormalizado.contains("chassi") && !nomeNormalizado.startsWith("indicador")) {
                chave = "chassis";
            } else if (nomeNormalizado.equals("placa") || nomeNormalizado.equals("numeroplacaauto")) {
                chave = "plate";
            } else if (nomeNormalizado.contains("fipe")) {
                chave = "fipe";
            } else if (nomeNormalizado.contains("cep") && !nomeNormalizado.contains("logradouro")) {
                chave = "postalCode";
            } else if (nomeNormalizado.contains("anomodelo")) {
                chave = "modelYear";
            } else if ((nomeNormalizado.contains("formapagamento") || nomeNormalizado.contains("formadepagamento"))
                    && !nomeNormalizado.contains("descricao")) {
                chave = "paymentCode";
            } else if (nomeNormalizado.contains("numeroendosso") || nomeNormalizado.equals("endosso")
                    || nomeNormalizado.contains("numerodeendosso")) {
                chave = "endorsementNumber";
            } else if (nomeNormalizado.contains("motivo") && nomeNormalizado.contains("cancelamento")) {
                chave = "cancelReason";
            } else if (nomeNormalizado.contains("numeroparcela") && !valorExtraido.record().equals("15")
                    && !valorExtraido.record().equals("CR")
                    && !valorExtraido.record().equals("PropostaParcelaRequest")) {
                chave = "parcelNumber";
            } else if (List.of("datanascimento", "datadenascimento", "datanascimentosegurado").contains(nomeNormalizado)) {
                chave = "birthDate";
            } else if (nomeNormalizado.startsWith("data") && (nomeNormalizado.contains("iniciovigencia")
                    || nomeNormalizado.contains("iniciodavigencia"))) {
                chave = "startDate";
            } else if (nomeNormalizado.startsWith("data")
                    && (nomeNormalizado.contains("fimvigencia") || nomeNormalizado.contains("finaldavigencia")
                        || nomeNormalizado.contains("terminovigencia"))) {
                chave = "endDate";
            } else if (nomeNormalizado.startsWith("data") && (nomeNormalizado.contains("cancelamento")
                    || nomeNormalizado.contains("emissaoendosso"))) {
                chave = "effectDate";
            } else if ((nomeNormalizado.contains("valorpremioliquido") || nomeNormalizado.equals("valordopremioliquido"))
                    && !List.of("15", "CR", "PropostaParcelaRequest").contains(valorExtraido.record())) {
                chave = "premiumCents";
            } else if (nomeNormalizado.equals("quantidadeparcelas") || nomeNormalizado.equals("numerodeparcelas")) {
                chave = "installments";
            } else if (nomeNormalizado.equals("percentualdecomissaocorretagem")
                    || nomeNormalizado.equals("percentualcomissaocalculopremio")
                    || nomeNormalizado.equals("percentualcomissao") && valorExtraido.record().equals("CotacaoRequest")) {
                chave = "commissionBasisPoints";
            } else if (nomeNormalizado.equals("danosmateriais")) {
                chave = "materialLimitCents";
            } else if (nomeNormalizado.equals("danoscorporais")) {
                chave = "bodilyLimitCents";
            } else if (nomeNormalizado.equals("numerocpfcgc") || nomeNormalizado.equals("numerodocpfoucgc")
                    || nomeNormalizado.equals("cpfcnpjdocliente")
                    || nomeNormalizado.equals("numerodocumento")) {
                chave = "document";
            }
            if (chave == null) {
                continue;
            }

            Object valor = bruto;
            if (chave.equals("proposal") && bruto.matches("[0-9]+")) {
                valor = bruto.replaceFirst("^0+(?!$)", "");
            }
            if (List.of("branch", "portfolio", "policyNumber").contains(chave)) {
                valor = preencherComZeros(bruto, chave.equals("policyNumber") ? 6 : 3);
            } else if (chave.endsWith("Cents") || List.of("installments", "commissionBasisPoints").contains(chave)) {
                valor = Long.parseLong(bruto);
            } else if (chave.endsWith("Date")) {
                if (bruto.replace("/", "").replace("-", "").matches("0+")) {
                    continue;
                }
                valor = interpretarData(bruto).toString();
            } else if (chave.equals("paymentCode")) {
                valor = retornado && produto.equals("SA") && lerInteiro(bruto) == 20 ? "06" : preencherComZeros(bruto, 2);
            } else if (chave.equals("personType")) {
                if (bruto.equalsIgnoreCase("F")) {
                    valor = "1";
                } else if (bruto.equalsIgnoreCase("J")) {
                    valor = "2";
                } else {
                    int tipo = lerInteiro(bruto);
                    valor = tipo == 13 ? "1" : tipo == 14 ? "2" : String.valueOf(tipo);
                }
            } else if (chave.equals("document")) {
                String pessoa = valores.stream()
                        .filter(campo -> Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa")
                                .contains(campo.normalized()))
                        .map(Value::value)
                        .filter(tipo -> !tipo.isBlank())
                        .findFirst()
                        .orElse("");
                String tipoDocumento = Set.of("1", "13", "F").contains(pessoa.toUpperCase(Locale.ROOT)) ? "CPF"
                        : Set.of("2", "14", "J").contains(pessoa.toUpperCase(Locale.ROOT)) ? "CNPJ" : valorExtraido.name();
                valor = TaxDocument.parse(tipoDocumento, bruto).value();
            }
            if (chave.equals("commissionBasisPoints") && nomeNormalizado.equals("percentualcomissaocalculopremio")
                    && valorExtraido.record().equals("PropostaRequest")) {
                valor = new java.math.BigDecimal(bruto)
                        .divide(java.math.BigDecimal.valueOf(1_000_000), 0, java.math.RoundingMode.HALF_UP)
                        .longValueExact();
            }
            saida.putIfAbsent(chave, valor);
        }
        if (!saida.containsKey("installments")) {
            long quantidade = valores.stream()
                    .filter(valorExtraido -> valorExtraido.record().equals("PropostaParcelaRequest")
                            && valorExtraido.normalized().contains("numeroparcela"))
                    .count();
            if (quantidade > 0) {
                saida.put("installments", quantidade);
            }
        }

        for (Value valorExtraido : valores) {
            if (valorExtraido.normalized().contains("codigocobertura")
                    || valorExtraido.normalized().equals("codigodacobertura")) {
                if (valorExtraido.value().isBlank()) {
                    continue;
                }

                int cobertura = lerInteiro(valorExtraido.value());
                String chave = cobertura == 2 || cobertura == 203 ? "materialLimitCents"
                        : cobertura == 3 || cobertura == 204 ? "bodilyLimitCents" : null;
                if (chave != null) {
                    String prefixo = valorExtraido.key().substring(0, valorExtraido.key().lastIndexOf('.') + 1);
                    for (Value limite : valores) {
                        if (limite.record().equals(valorExtraido.record())
                                && (limite.normalized().contains("valorseguradocobertura")
                                        || limite.normalized().equals("valordaimportanciasegurada"))
                                && (limite.key().startsWith(prefixo))
                                && (!valorExtraido.key().startsWith("batch.")
                                    || obterIndice(valorExtraido.key()).equals(obterIndice(limite.key())))) {
                            saida.putIfAbsent(chave, Long.parseLong(limite.value()));
                            break;
                        }
                    }
                }
            }
        }

        return saida;
    }

    private boolean temTratamentoControlado(String nomeNormalizado) {
        if (Set.of("danosmateriais", "danoscorporais").contains(nomeNormalizado)) {
            return true;
        }
        if (nomeNormalizado.contains("cpf") || nomeNormalizado.contains("cnpj") || nomeNormalizado.contains("cgc")) {
            return Set.of("numerocpfcgc", "numerodocpfoucgc", "cpfcnpjdocliente").contains(nomeNormalizado);
        }
        if (nomeNormalizado.contains("percentual") && nomeNormalizado.contains("comissao")) {
            return Set.of("percentualcomissao", "percentualcomissaocalculopremio", "percentualdecomissaocorretagem")
                    .contains(nomeNormalizado);
        }
        if (Set.of("numerodocumento", "codigotipopessoa").contains(nomeNormalizado)) {
            return true;
        }

        return nomeNormalizado.contains("proposta") && nomeNormalizado.startsWith("numero")
                || nomeNormalizado.equals("codigodaproposta")
                || nomeNormalizado.contains("sucursal") || nomeNormalizado.equals("carteira") || nomeNormalizado
                    .contains("apolice") && !nomeNormalizado.contains("custo")
                || nomeNormalizado.startsWith("tipo") && nomeNormalizado.contains("pessoa") || nomeNormalizado
                    .contains("chassi") && !nomeNormalizado.startsWith("indicador")
                || nomeNormalizado.contains("placa") || nomeNormalizado.contains("fipe") || nomeNormalizado
                    .contains("cep") || nomeNormalizado.contains("anomodelo")
                || nomeNormalizado.contains("formapagamento") || nomeNormalizado.contains("formadepagamento")
                || nomeNormalizado.contains("endosso") && nomeNormalizado.contains("numero")
                    || nomeNormalizado.equals("endosso")
                || nomeNormalizado.contains("motivo") && nomeNormalizado.contains("cancelamento")
                    || correspondeADataPrincipal(nomeNormalizado) || nomeNormalizado.contains("valorpremio")
                || nomeNormalizado.contains("valordopremio") || nomeNormalizado.contains("valoriof")
                    || nomeNormalizado.equals("valordoiof")
                || nomeNormalizado.contains("valortotalpremio") || nomeNormalizado.contains("valortotalparcela")
                    || nomeNormalizado.contains("quantidadeparcelas")
                || nomeNormalizado.equals("numerodeparcelas") || nomeNormalizado.contains("numeroparcela")
                    || nomeNormalizado.contains("numerodaparcela")
                || nomeNormalizado.contains("valordaprimeiraparcela") || nomeNormalizado.contains("valordasdemaisparcelas")
                || nomeNormalizado.equals("valordovencimento") || nomeNormalizado.equals("valorliquido")
                    || nomeNormalizado.contains("valorseguradocobertura")
                || nomeNormalizado.equals("valordaimportanciasegurada") || nomeNormalizado.contains("codigocobertura")
                || nomeNormalizado.equals("codigodacobertura")
                    || nomeNormalizado.startsWith("codigodotipodecontrato") || nomeNormalizado.equals("tipocontrato")
                || nomeNormalizado.equals("tipopacote") || nomeNormalizado.contains("cpf") || nomeNormalizado
                    .contains("cnpj") || nomeNormalizado.contains("cgc")
                || nomeNormalizado.contains("percentual") && nomeNormalizado.contains("comissao");
    }

    private boolean correspondeADataPrincipal(String nomeNormalizado) {
        return nomeNormalizado.startsWith("data")
                && (nomeNormalizado.contains("iniciovigencia") || nomeNormalizado.contains("iniciodavigencia")
                    || nomeNormalizado.contains("fimvigencia")
                        || nomeNormalizado.contains("finaldavigencia") || nomeNormalizado.contains("terminovigencia")
                        || List.of("datanascimento", "datadenascimento", "datanascimentosegurado",
                                "datatransmissaoproposta", "dataatual").contains(nomeNormalizado)
                        || nomeNormalizado.contains("cancelamento") || nomeNormalizado.contains("emissaoendosso"));
    }

    private static String obterIndice(String chave) {
        var correspondencia = java.util.regex.Pattern.compile("\\[(\\d+)\\]$").matcher(chave);
        return correspondencia.find() ? correspondencia.group(1) : "1";
    }

    private static String montarApoliceCompleta(String valor, Map<String, Object> opcoes) {
        if (valor.matches("04\\.\\d{3}\\.\\d{3}\\.\\d{6}")) {
            return valor;
        }

        String digitos = valor.replace(".", "");
        while (digitos.length() > 14 && digitos.startsWith("0")) {
            digitos = digitos.substring(1);
        }
        if (digitos.length() == 14 && digitos.startsWith("04")) {
            return "04." + digitos.substring(2, 5) + "." + digitos.substring(5, 8) + "." + digitos.substring(8);
        }
        if (digitos.matches("0*\\d{6}")) {
            return "04." + opcoes.getOrDefault("branch", "001") + "." + opcoes.getOrDefault("portfolio", "904") + "."
                    + preencherComZeros(digitos, 6);
        }
        throw erroDeValidacao("Referencia de apolice invalida");
    }

    private static String identificarProdutoDoLayout(String layout, String indicio) {
        for (String produto : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            if (layout.startsWith(produto + "-")) {
                return produto;
            }
        }
        if (layout.startsWith("hdi-") || layout.equals("santander-emissao-propostas")) {
            return "SA";
        }
        throw erroDeValidacao("Layout sem produto inequivoco");
    }

    private static String identificarProdutoDaRequisicao(String valor) {
        return switch (preencherComZeros(valor, 4)) {
            case "0142" -> "ACSA";
            case "0002" -> "ACAllianz";
            case "0046" -> "ACHDI";
            case "0107" -> "ACZurich";
            default -> throw erroDeValidacao("Seguradora JSON desconhecida");
        };
    }

    private static String buscarValor(List<Value> valores, String normalizado) {
        return valores.stream().filter(valorExtraido -> valorExtraido.normalized().equals(normalizado))
                .map(Value::value).findFirst().orElse("");
    }

    private static String obterNomeLocal(Element elemento) {
        return elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName();
    }

    private static int lerInteiro(String valor) {
        try {
            return Integer.parseInt(valor);
        } catch (Exception excecao) {
            throw erroDeValidacao("Codigo numerico de movimento invalido");
        }
    }

    private static String preencherComZeros(String valor, int largura) {
        if (valor == null || !valor.matches("\\d+")) {
            throw erroDeValidacao("Identificador numerico invalido");
        }
        if (valor.length() > largura) {
            if (!valor.substring(0, valor.length() - largura).matches("0+")) {
                throw erroDeValidacao("Identificador excede tamanho");
            }
            valor = valor.substring(valor.length() - largura);
        }

        return "0".repeat(largura - valor.length()) + valor;
    }

    private static LocalDate interpretarData(String valor) {
        try {
            if (valor.matches("\\d{8}")) {
                return LocalDate.parse(valor,
                        DateTimeFormatter.ofPattern("ddMMuuuu").withResolverStyle(ResolverStyle.STRICT));
            }
            if (valor.matches("\\d{2}/\\d{2}/\\d{4}")) {
                return LocalDate.parse(valor,
                        DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));
            }

            return LocalDate.parse(valor.substring(0, 10));
        } catch (Exception excecao) {
            throw erroDeValidacao("Data do movimento invalida");
        }
    }
}
