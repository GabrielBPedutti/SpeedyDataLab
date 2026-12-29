package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Field;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.decodificar;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.erroDeValidacao;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.coletarElementosXml;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.separarLinhas;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.preencherEspacos;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.removerBom;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.isEditavel;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.normalizarNomeDoCampo;

final class WorkspaceReader {

    private final Catalog catalogoDeContratos;

    WorkspaceReader(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    List<Part> lerArquivo(File arquivo, String indicio) {
        String texto = decodificar(arquivo);
        if (arquivo.format().equals("BATCH")) {
            return lerBatch(arquivo, texto);
        }

        Part parte = new Part();
        parte.id = arquivo.id() + "-conteudo";
        parte.idArquivo = arquivo.id();

        try {
            if (arquivo.format().equals("JSON")) {
                JsonNode raiz = Catalog.JSON.readTree(removerBom(texto));
                lerJson(arquivo, raiz, "", parte);
            } else if (arquivo.format().equals("XML")) {
                Document documento = ExportContracts.parse(removerBom(texto));
                var produtos = documento.getElementsByTagName("PRODUTO");
                if (produtos.getLength() > 1) {
                    var todos = new ArrayList<Element>();
                    coletarElementosXml(documento.getDocumentElement(), todos);
                    var separado = new ArrayList<Part>();

                    for (int indice = 0; indice < produtos.getLength(); indice++) {
                        Element produto = (Element) produtos.item(indice);
                        Part filho = new Part();
                        filho.idArquivo = arquivo.id();
                        int posicao = todos.indexOf(produto);
                        filho.id = arquivo.id() + "-produto-" + posicao;
                        lerXml(arquivo, produto, "", filho, new int[] { posicao });
                        separado.add(filho);
                    }

                    return separado;
                }

                int[] indicesXml = { 0 };
                lerXml(arquivo, documento.getDocumentElement(), "", parte, indicesXml);
            } else if (arquivo.format().equals("TEXT")) {
                Field campo = new Field(arquivo.id() + ":texto", "Texto", "texto", "texto", texto, "text", true, 0);
                parte.posicoes.add(new Slot(campo, arquivo.id(), -1, null, -1, null));
            }
        } catch (Exception excecao) {
            throw erroDeValidacao("Nao foi possivel ler os campos do arquivo " + arquivo.id());
        }

        return List.of(parte);
    }

    private void lerJson(File arquivo, JsonNode no, String ponteiro, Part parte) {
        if (no.isObject()) {
            no.fields()
                    .forEachRemaining(itemDoMapa -> lerJson(arquivo, itemDoMapa.getValue(),
                            ponteiro + "/" + itemDoMapa.getKey().replace("~", "~0").replace("/", "~1"), parte));
        } else if (no.isArray()) {
            for (int indice = 0; indice < no.size(); indice++) {
                lerJson(arquivo, no.get(indice), ponteiro + "/" + indice, parte);
            }
        } else {
            String nome = ponteiro.substring(ponteiro.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
            String tipo = no.isBoolean() ? "boolean"
                    : no.isNumber() ? no.isIntegralNumber() ? "number" : "decimal" : "text";
            Field campo = montarCampo(arquivo, ponteiro, nome, no.isNull() ? "" : no.asText(), tipo, 0,
                    no.isNull() ? false : isEditavel(nome));
            parte.posicoes.add(new Slot(campo, arquivo.id(), -1, ponteiro, -1, no));
        }
    }

    private void lerXml(File arquivo, Element elemento, String caminho, Part parte, int[] contador) {
        int indice = contador[0]++;
        String nome = elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName();
        String proximo = caminho + "/" + nome + "[" + indice + "]";
        boolean filhos = false;

        for (Node noFilho = elemento.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
            if (noFilho instanceof Element filho) {
                filhos = true;
                lerXml(arquivo, filho, proximo, parte, contador);
            }
        }
        if (!filhos) {
            String conteudo = elemento.getTextContent();
            if (Set.of("xmlEntrada", "xmlSaida", "return", "resultado").contains(nome)
                    && conteudo.stripLeading().startsWith("<")) {
                try {
                    Document aninhado = ExportContracts.parse(conteudo);
                    Part interno = new Part();
                    lerXml(arquivo, aninhado.getDocumentElement(), proximo, interno, new int[] { 0 });

                    for (Slot posicao : interno.posicoes) {
                        parte.posicoes.add(new Slot(posicao.field(), arquivo.id(), -1, "xml:" + posicao.xmlIndex(),
                                indice, null));
                    }
                    return;
                } catch (Exception ignorado) {
                }
            }

            Field campo = montarCampo(arquivo, proximo, nome, conteudo, "text", 0,
                    isEditavel(nome) && !Set.of("xmlEntrada", "xmlSaida").contains(nome));
            parte.posicoes.add(new Slot(campo, arquivo.id(), -1, null, indice, null));
        }
    }

    private List<Part> lerBatch(File arquivo, String texto) {
        JsonNode layout = catalogoDeContratos.layout(arquivo.layout());
        List<String> linhas = separarLinhas(texto);
        var partes = new ArrayList<Part>();
        Part atual = null;
        int limite = 0;
        boolean renovacaoAutomatica = RenewalDetails.automatic(arquivo.layout());
        boolean renovacaoBruta = RenewalDetails.supports(arquivo.layout()) || renovacaoAutomatica;
        boolean propostas = arquivo.layout().equals("santander-emissao-propostas")
                || arquivo.layout().endsWith("-TProcesso")
                || arquivo.layout().contains("5177Apolice");
        String raiz = arquivo.layout().endsWith("RenovacaoAutomatica") ? "02"
                : arquivo.layout().endsWith("PropostasRecusadas") ? "CE"
                        : propostas ? "05"
                                : arquivo.layout().endsWith("Parcela") ? "P2"
                                        : arquivo.layout().endsWith("Comissao") ? "C4" : "CT";
        boolean limiteCl = linhas.stream().anyMatch(linhaRegistro -> removerBom(linhaRegistro).startsWith("CL"));
        Map<String, String> pessoas = Record13Layouts.supports(arquivo.layout()) ? Record13Layouts.originalTypes(texto)
                : Map.of();
        for (int indiceLinha = 0; indiceLinha < linhas.size(); indiceLinha++) {
            String linha = removerBom(linhas.get(indiceLinha)),
                    codigo = renovacaoAutomatica ? RenewalDetails.code(arquivo.layout(), linha)
                            : renovacaoBruta ? "" : linha.length() < 2 ? "" : linha.substring(0, 2);
            if (linha.isBlank() || PositionalVariants.literalMarker(arquivo.layout(), linha)) {
                continue;
            }
            if (Set.of("HE", "01", "00", "TR", "99").contains(codigo)) {
                continue;
            }

            boolean raizAdicional = limiteCl && codigo.equals(raiz) && atual != null
                    && atual.posicoes.stream().anyMatch(posicao -> posicao.field().path().contains("." + raiz + "."));
            if (atual == null || renovacaoBruta || codigo.equals(limiteCl ? "CL" : raiz) || raizAdicional
                    || arquivo.layout().endsWith("ParcelaComissao") && Set.of("05", "15").contains(codigo)) {
                Part anterior = atual;
                atual = new Part();
                atual.idArquivo = arquivo.id();
                atual.registro = codigo;
                atual.id = arquivo.id() + "-registro-" + (++limite);
                if (raizAdicional) {
                    for (Slot posicao : anterior.posicoes) {
                        if (posicao.field().path().contains(".CL.")) {
                            atual.posicoes.add(posicao);
                            atual.linhas.add(posicao.line());
                        }
                    }
                }
                partes.add(atual);
            }
            atual.linhas.add(indiceLinha);
            JsonNode registro = null;

            for (JsonNode registroCatalogo : layout.path("registros")) {
                if (registroCatalogo.path("codigo").asText().equals(codigo)) {
                    registro = registroCatalogo;
                }
            }
            if (registro == null) {
                continue;
            }
            registro = codigo.equals("13") && Record13Layouts.supports(arquivo.layout())
                    ? Record13Layouts.view(arquivo.layout(), pessoas.getOrDefault(linha.substring(2, 14),
                        "UNKNOWN"), linha)
                    : PositionalVariants.record(arquivo.layout(), registro, linha);
            for (JsonNode definicao : registro.path("campos")) {
                int inicio = definicao.path("inicio").asInt() - 1, fim = definicao.path("fim").asInt();
                if (fim > linha.length()) {
                    continue;
                }

                String nome = definicao.path("nome").asText(),
                        caminho = "linha[" + (indiceLinha + 1) + "]." + codigo + "." + nome + "@" + (inicio + 1)
                                + "-" + fim;
                String tipo = definicao.path("tipo").asText();
                Field campo = montarCampo(arquivo, caminho, nome, linha.substring(inicio, fim).strip(),
                        tipo.equals("NUMERO") ? "number"
                                : tipo.equals("DECIMAL") ? "decimal" : tipo.equals("DATA") ? "date" : "text",
                        fim - inicio, isEditavel(nome));
                atual.posicoes.add(new Slot(campo, arquivo.id(), indiceLinha, null, -1, definicao));
            }
        }
        if (partes.isEmpty()) {
            Part parte = new Part();
            parte.idArquivo = arquivo.id();
            parte.id = arquivo.id() + "-conteudo";
            partes.add(parte);
        }

        return partes;
    }

    private Field montarCampo(File arquivo, String caminho, String nome, String valor, String tipo, int largura,
            boolean editavel) {
        String rotulo = WorkspaceFieldPresentation.obterRotulo(nome);
        if (correspondeADocumentoDaCotacao(arquivo, caminho, nome)) {
            rotulo = "Número do documento da cotação";
        }

        return new Field(arquivo.id() + ":" + caminho, rotulo, nome, caminho, valor, tipo,
                editavel && WorkspaceFieldPresentation.isEditavel(nome), largura);
    }

    private static boolean correspondeADocumentoDaCotacao(File arquivo, String caminho, String nome) {
        return nome.equals("NumeroDocumento")
                && (Set.of("CotacaoRequest", "ACHDI-CotacaoRequest").contains(String.valueOf(arquivo.contract()))
                        && caminho.equals("/NumeroDocumento")
                        || arquivo.contract() != null && arquivo.contract().equals("SA-HDI-Request")
                                && caminho.equals("/Documento/NumeroDocumento"));
    }

    void identificarMovimento(Part parte, File arquivo, String indicio) {
        String contrato = arquivo.contract() == null ? "" : arquivo.contract(), layout = arquivo.layout() == null
                ? "" : arquivo.layout();
        parte.produto = layout.startsWith("SA-") || layout.equals("santander-emissao-propostas")
                || layout.startsWith("hdi-") ? "SA"
                        : layout.contains("-") ? layout.substring(0, layout.indexOf('-'))
                                : contrato.startsWith("SA-") ? "SA" : contrato.startsWith("ACHDI-") ? "ACHDI" : "";
        String ramo = buscarValor(parte, "sucursal", "codigosucursal", "codigodasucursal", "propostaapolicesucursal"),
                carteira = buscarValor(parte, "carteira", "propostaapolicecarteira");
        String politica = buscarValor(parte, "apolice", "numeroapolice", "numerodaapolice", "propostaapolicenumero",
                "cdapolice");
        parte.proposta = normalizar(buscarValor(parte, "numeroproposta", "numerodaproposta", "codigodaproposta",
                "proposta",
                "propostanumero", "propostaapolicenumeropropostaseguradora"));
        if (parte.proposta.matches("0+")) {
            parte.proposta = "";
        }
        parte.apolice = montarApoliceCompleta(politica, ramo, carteira);
        String ramoAnterior = buscarValor(parte, "propostaapoliceanteriorsucursal"),
                carteiraAnterior = buscarValor(parte, "propostaapoliceanteriorcarteira");
        parte.apoliceAnterior = montarApoliceCompleta(obterApoliceAnterior(parte), ramoAnterior.isBlank() ? ramo
                : ramoAnterior,
                carteiraAnterior.isBlank() ? carteira : carteiraAnterior);
        parte.endosso = normalizar(buscarValor(parte, "numeroendosso", "numerodeendosso", "endosso"));
        registrarReferencia(parte, "QUOTE_AC", buscarValor(parte, "numerocotacaoautocompara"));
        registrarReferencia(parte, "QUOTE_VC", buscarValor(parte, "numerocotacaovc"));
        registrarReferencia(parte, "CALC_AC", buscarValor(parte, "numerocalculoautocompara", "numerocalculo"));
        registrarReferencia(parte, "PROPOSAL_AC", buscarValor(parte, "numeropropostaautocompara"));
        if (parte.proposta.isBlank() && parte.referencias.containsKey("PROPOSAL_AC")) {
            parte.proposta = parte.referencias.get("PROPOSAL_AC");
            parte.tipoDaProposta = "AC";
        }

        String seguradora = normalizar(buscarValor(parte, "codigoseguradora", "codigodaseguradora", "seguradora",
                "susep"));
        boolean requisicaoAc = temContratoAutoCompara(contrato);
        String detectado = requisicaoAc ? switch (seguradora) {
            case "142" -> "ACSA";
            case "2" -> "ACAllianz";
            case "46" -> "ACHDI";
            case "107" -> "ACZurich";
            default -> "";
        } : switch (seguradora) {
            case "142", "1589" -> indicio != null && indicio.equals("ACSA") ? "ACSA" : "SA";
            case "5177" -> "ACAllianz";
            case "6572" -> "ACHDI";
            case "6203" -> "ACZurich";
            default -> "";
        };
        if (requisicaoAc) {
            parte.produto = !detectado.isBlank() ? detectado
                    : indicio != null && Set.of("ACSA", "ACAllianz", "ACHDI", "ACZurich").contains(indicio) ? indicio : "";
        } else if (parte.produto.isBlank()) {
            parte.produto = !detectado.isBlank() ? detectado : indicio == null ? "" : indicio;
        }
        if (arquivo.format().equals("BATCH")) {
            if (layout.endsWith("-TProcessoRenovacao")) {
                parte.movimento = "RENOVACAO";
            } else if (layout.endsWith("-TProcesso") || layout.equals("santander-emissao-propostas")) {
                parte.movimento = "EMISSAO";
            } else if (layout.endsWith("RenovacaoAutomatica")) {
                parte.movimento = "RENOVACAO";
            } else if (layout.endsWith("PropostasRecusadas")) {
                parte.movimento = "RECUSA";
            } else if (layout.endsWith("ParcelaComissao")) {
                parte.movimento = "PARCELA_COMISSAO";
            } else if (layout.endsWith("Parcela")) {
                parte.movimento = "PARCELA";
            } else if (layout.endsWith("Comissao")) {
                parte.movimento = "COMISSAO";
            } else {
                String tipo = normalizar(buscarValor(parte, "codigodotipodecontrato", "tipocontrato",
                        "codigooperacaoorigem"));
                parte.movimento = parte.produto.equals("SA") ? switch (tipo) {
                    case "1" -> "EMISSAO";
                    case "2" -> "RENOVACAO";
                    case "3", "6" -> "ENDOSSO";
                    case "5" -> "CANCELAMENTO";
                    default -> "ARQUIVO";
                } : switch (tipo) {
                    case "1" -> "EMISSAO";
                    case "4" -> "ENDOSSO";
                    case "12" -> "CANCELAMENTO";
                    case "15" -> "RENOVACAO";
                    default -> "ARQUIVO";
                };
            }

            var campos = new LinkedHashMap<String, String>();
            for (Slot posicao : parte.posicoes) {
                campos.putIfAbsent(posicao.field().name(), posicao.field().value());
            }
            parte.movimento = WorkspaceMovementRules.identificarMovimentoBatch(parte.produto, layout, parte.registro,
                    campos);
        } else if (contrato.contains("Response") || contrato.contains("Retorno") || contrato.contains("Modelo")) {
            parte.movimento = "RESPOSTA";
        } else if (contrato.equals("SA-HDI-Request")) {
            parte.movimento = "COTACAO";
        } else if (contrato.contains("Cotacao") || contrato.contains("CalcularCotacao")
                || contrato.contains("Oferta")) {
            parte.movimento = "COTACAO";
        } else if (contrato.contains("Proposta") || contrato.contains("ConfProposta")
                || parte.posicoes.stream().anyMatch(posicao -> posicao.field().path().contains("registro05"))) {
            parte.movimento = "EMISSAO";
        } else if (contrato.contains("Crivo")) {
            parte.movimento = "CRIVO";
        } else if (contrato.contains("Vistoria")) {
            parte.movimento = "VISTORIA";
        }
    }

    private static String buscarValor(Part parte, String... nomes) {
        Set<String> desejado = Set.of(nomes);
        return parte.posicoes.stream()
                .filter(posicao -> desejado.contains(normalizarNomeDoCampo(posicao.field().name()))
                    && !posicao.field().value().isBlank())
                .sorted(Comparator.comparingInt(
                        posicao -> posicao.field().path().contains(".CT.") || posicao.field().path().contains(".05.")
                                ? 0 : 1))
                .map(posicao -> posicao.field().value())
                .findFirst()
                .orElse("");
    }

    private static String obterApoliceAnterior(Part parte) {
        // CT's full previous-policy reference is authoritative; its earlier short field cannot
        // borrow the renewed policy's branch when the renewal changed branches.
        for (String nome : List.of("numeroapoliceanterior", "numerodaapoliceanterior", "propostaapoliceanterior",
                "apoliceanterior", "numapoliceant")) {
            String candidato = buscarValor(parte, nome);
            if (!candidato.isBlank() && !candidato.replaceAll("[.0 ]", "").isEmpty()) {
                return candidato;
            }
        }

        return "";
    }

    private static boolean temContratoAutoCompara(String contrato) {
        return Set
                .of("CotacaoRequest", "PropostaRequest", "CrivoRequest", "VistoriaRequest", "AC-PropostaRequest",
                        "ACHDI-CotacaoRequest")
                .contains(contrato);
    }

    private static String normalizar(String valor) {
        return valor.trim().replaceFirst("^0+(?!$)", "");
    }

    private static void registrarReferencia(Part parte, String tipo, String valor) {
        if (!valor.isBlank()) {
            String normalizado = valor.strip();
            if (normalizado.matches("[0-9]+")) {
                normalizado = normalizar(normalizado);
            }
            if (!normalizado.matches("0+")) {
                parte.referencias.put(tipo, normalizado);
            }
        }
    }

    private static String montarApoliceCompleta(String valor, String ramo, String carteira) {
        if (valor.isBlank() || valor.replaceAll("[.0 ]", "").isEmpty()) {
            return "";
        }

        String apoliceSemSeparadores = valor.replace(".", "").replace(" ", "");
        while (apoliceSemSeparadores.length() > 14 && apoliceSemSeparadores.startsWith("0")) {
            apoliceSemSeparadores = apoliceSemSeparadores.substring(1);
        }
        if (apoliceSemSeparadores.matches("04\\d{12}")) {
            return apoliceSemSeparadores;
        }
        apoliceSemSeparadores = normalizar(apoliceSemSeparadores);
        if (apoliceSemSeparadores.matches("\\d{1,6}") && !ramo.isBlank() && !carteira.isBlank()) {
            return "04" + preencherEspacos(normalizar(ramo), 3) + preencherEspacos(normalizar(carteira), 3)
                    + preencherEspacos(apoliceSemSeparadores, 6);
        }

        return apoliceSemSeparadores;
    }
}
