package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.payload.CoBrokerFields;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import static br.com.speedyofficer.datalab.generation.ImportedValues.erroDeValidacao;
import static br.com.speedyofficer.datalab.generation.ImportedValues.map;
import static br.com.speedyofficer.datalab.generation.ImportedValues.normalizarValorImportado;
import static br.com.speedyofficer.datalab.generation.ImportedValues.obterTexto;
import static br.com.speedyofficer.datalab.generation.ImportedValues.unirChaves;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;

/** Validates and applies edits to the original XML, JSON and positional data. */
final class ImportedArtifactEditor {

    private final Catalog catalogoDeContratos;

    ImportedArtifactEditor(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    byte[] editarArtefato(byte[] bytes, Charset codificacao, String formato, Map<String, Object> modelo, Map<String,
            Object> opcoes,
            Map<String, Object> referencia, Set<String> alterado, Set<String> tratados) {
        try {
            opcoes = new LinkedHashMap<>(opcoes);
            String origem = codificacao.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            String resultado = switch (formato) {
                case "XML" -> editarXml(origem, opcoes, referencia, alterado, tratados);
                case "JSON" -> editarJson(origem, opcoes, referencia, alterado, tratados);
                case "BATCH" -> editarBatch(origem, obterTexto(modelo, "layout"), opcoes, referencia, alterado, tratados);
                default -> throw erroDeValidacao("Formato importado sem edicao");
            };
            ByteBuffer codificado = codificacao.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(resultado));
            byte[] bytesDeSaida = new byte[codificado.remaining()];
            codificado.get(bytesDeSaida);
            return bytesDeSaida;
        } catch (IllegalArgumentException excecao) {
            throw excecao;
        } catch (Exception excecao) {
            throw erroDeValidacao("Nao foi possivel editar os intervalos da massa importada");
        }
    }

    private String editarXml(String original, Map<String, Object> opcoes, Map<String, Object> referencia,
            Set<String> alterado,
            Set<String> tratados) throws Exception {
        Document documento = ExportContracts.parse(original.startsWith("\uFEFF") ? original.substring(1) : original);
        NodeList entradas = documento.getElementsByTagNameNS("*", "xmlEntrada");
        if (!"xmlEntrada".equals(documento.getDocumentElement().getLocalName()) && entradas.getLength() == 1) {
            Element entrada = (Element) entradas.item(0);
            if (entrada.getFirstChild() instanceof Element) {
                throw erroDeValidacao("XML composto sem mapeamento de edicao");
            }

            String interno = editarXml(entrada.getTextContent(), opcoes, referencia, alterado, tratados);
            return editarFolhaSoap(original, entrada.getTextContent(), interno);
        }

        String origem = editarCorretoraNoXml(original, map(opcoes.get("__coBrokerEdits")));
        documento = ExportContracts.parse(origem.startsWith("\uFEFF") ? origem.substring(1) : origem);
        if (alterado.contains("installments")) {
            var linhas = Pattern.compile("(?s)<registro15Parcelas(?:\\s[^>]*)?>.*?</registro15Parcelas>").matcher(origem);
            var correspondencias = new ArrayList<String>();
            int inicio = -1, fim = -1;

            while (linhas.find()) {
                if (inicio < 0) {
                    inicio = linhas.start();
                }
                fim = linhas.end();
                correspondencias.add(linhas.group());
            }
            if (correspondencias.isEmpty()) {
                throw erroDeValidacao("Parcelas XML sem estrutura revisada");
            }

            int quantidade = lerInteiro(opcoes, "installments");
            String separador = origem.substring(inicio, fim).contains("\r\n") ? "\r\n" : "";
            var reconstruido = new ArrayList<String>();

            for (int indice = 0; indice < quantidade; indice++) {
                reconstruido.add(editarRegistroXml(correspondencias.get(Math.min(indice,
                        correspondencias.size() - 1)), opcoes, indice + 1));
            }
            origem = LiteralPatcher.apply(origem,
                    List.of(new LiteralPatcher.Patch(inicio, fim, String.join(separador, reconstruido))));
            documento = ExportContracts.parse(origem.startsWith("\uFEFF") ? origem.substring(1) : origem);
        }

        NodeList nos = documento.getElementsByTagName("*");
        var pesos = new ArrayList<Long>();

        for (int indice = 0; indice < nos.getLength(); indice++) {
            Element elemento = (Element) nos.item(indice);
            String nome = normalizar(elemento.getLocalName() == null ? elemento.getTagName() : elemento.getLocalName());
            if (temAncestral(elemento, "registro50Cobertura") && correspondeAoPremioDaCobertura(nome)) {
                pesos.add(Long.parseLong(elemento.getTextContent()));
            }
        }
        prepararCoberturas(opcoes, alterado, pesos);
        int parcela = 0;

        for (int indice = 0; indice < nos.getLength(); indice++) {
            Element elementoDoEnvelope = (Element) nos.item(indice);
            if (elementoDoEnvelope.getFirstChild() instanceof Element) {
                continue;
            }

            String nome = normalizar(elementoDoEnvelope.getLocalName() == null ? elementoDoEnvelope.getTagName()
                    : elementoDoEnvelope.getLocalName());
            boolean emParcela = temAncestral(elementoDoEnvelope, "registro15Parcelas"),
                    cobertura = temAncestral(elementoDoEnvelope, "registro50Cobertura");
            if (nome.equals("numeroparcelaproposta")) {
                parcela++;
            }

            String valor = resolverSubstituicao(nome, elementoDoEnvelope.getTextContent(), opcoes, referencia,
                    alterado, emParcela, cobertura,
                    Math.max(1, parcela), tratados);
            if (valor != null) {
                elementoDoEnvelope.setTextContent(valor);
            }
        }

        return LiteralPatcher.xml(origem, documento);
    }

    Map<String, Object> obterAlteracoesDeCorretagem(MovementSpec item) {
        if (!item.options().containsKey("__sourceOverrides")) {
            return Map.of();
        }

        var antes = normalizarChaves(map(item.options().get("__sourceOverrides")));
        var depois = normalizarChaves(item.overrides());
        var edicoes = new LinkedHashMap<String, Object>();

        for (String chave : unirChaves(antes.keySet(), depois.keySet())) {
            if (!Objects.equals(antes.get(chave), depois.get(chave))) {
                if (!CoBrokerFields.key(chave)) {
                    throw erroDeValidacao("Edicao avancada da massa importada ainda sem mapeamento literal");
                }

                String valor = depois.containsKey(chave) ? String.valueOf(depois.get(chave)) : "";
                if (!valor.isEmpty() && chave.startsWith("xml.percentual") && !valor.matches("[0-9]+")) {
                    throw erroDeValidacao("Percentual de co-corretor exige valor na escala do XML: " + chave);
                }
                edicoes.put(chave.substring(4), valor);
            }
        }

        return edicoes;
    }

    private String editarCorretoraNoXml(String origem, Map<String, Object> edicoes) throws Exception {
        for (var edicao : edicoes.entrySet()) {
            String nome = edicao.getKey(), valor = edicao.getValue().toString();
            Document documento = ExportContracts.parse(origem.startsWith("\uFEFF") ? origem.substring(1) : origem);
            NodeList nos = documento.getElementsByTagNameNS("*", nome);
            if (nos.getLength() > 1) {
                throw erroDeValidacao("Campo XML de corretor duplicado");
            }

            var campo = Pattern.compile("(?s)<(" + Pattern.quote(nome) + ")(?:\\s[^>]*)?(?:/\\s*>|>.*?</\\1\\s*>)")
                    .matcher(origem);
            String escapado = valor.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            String tag = "<" + nome + ">" + escapado + "</" + nome + ">";
            if (nos.getLength() == 1) {
                if (!temAncestral((Element) nos.item(0), "registro28CoCorretorAssemelhado") || !campo.find()) {
                    throw erroDeValidacao("Campo de corretor fora do registro28");
                }

                int inicio = campo.start(), fim = campo.end();
                String bruto = campo.group();
                if (campo.find()) {
                    throw erroDeValidacao("Intervalo de corretor ambiguo");
                }
                if (bruto.matches("(?s).*?/\\s*>")) {
                    String expandido = bruto.substring(0, bruto.lastIndexOf('/')) + ">" + escapado + "</" + nome + ">";
                    origem = LiteralPatcher.apply(origem, List.of(new LiteralPatcher.Patch(inicio, fim, expandido)));
                } else {
                    nos.item(0).setTextContent(valor);
                    origem = LiteralPatcher.xml(origem, documento);
                }
            } else if (!valor.isEmpty()) {
                NodeList grupos = documento.getElementsByTagNameNS("*", "registro28CoCorretorAssemelhado");
                if (grupos.getLength() > 1) {
                    throw erroDeValidacao("Registro28 duplicado");
                }

                var grupo = Pattern.compile(
                        "(?s)<registro28CoCorretorAssemelhado(?:\\s[^>]*)?(?:/\\s*>|>.*?</registro28CoCorretorAssemelhado\\s*>)")
                        .matcher(origem);
                if (grupos.getLength() == 1) {
                    if (!grupo.find()) {
                        throw erroDeValidacao("Registro28 sem intervalo literal");
                    }

                    String bruto = grupo.group();
                    if (bruto.matches("(?s).*?/\\s*>")) {
                        String proximo = bruto.substring(0, bruto.lastIndexOf('/')) + ">" + tag
                                + "</registro28CoCorretorAssemelhado>";
                        origem = LiteralPatcher.apply(origem,
                                List.of(new LiteralPatcher.Patch(grupo.start(), grupo.end(), proximo)));
                    } else {
                        int fim = grupo.start() + bruto.lastIndexOf("</registro28CoCorretorAssemelhado");
                        origem = LiteralPatcher.apply(origem, List.of(new LiteralPatcher.Patch(fim, fim, tag)));
                    }
                } else {
                    if (!"xmlEntrada".equals(documento.getDocumentElement().getTagName())) {
                        throw erroDeValidacao("Raiz XML sem intervalo para corretor");
                    }

                    int fim = origem.lastIndexOf("</xmlEntrada>");
                    if (fim < 0) {
                        throw erroDeValidacao("Raiz XML sem fechamento");
                    }
                    origem = LiteralPatcher.apply(origem, List.of(new LiteralPatcher.Patch(fim, fim,
                            "<registro28CoCorretorAssemelhado>" + tag + "</registro28CoCorretorAssemelhado>")));
                }
            }
        }

        return origem;
    }

    private String editarRegistroXml(String origem, Map<String, Object> opcoes, int numero) throws Exception {
        Document documento = ExportContracts.parse(origem.startsWith("\uFEFF") ? origem.substring(1) : origem);
        NodeList nos = documento.getElementsByTagName("*");

        for (int indice = 0; indice < nos.getLength(); indice++) {
            Element elemento = (Element) nos.item(indice);
            if (elemento.getFirstChild() instanceof Element) {
                continue;
            }

            String nomeNormalizado = normalizar(elemento.getTagName());
            String valor = calcularValorParcela(nomeNormalizado, opcoes, numero, elemento.getTextContent());
            if (valor != null) {
                elemento.setTextContent(valor);
            }
        }

        return LiteralPatcher.xml(origem, documento);
    }

    private static String editarFolhaSoap(String origem, String antes, String depois) {
        var correspondencia = Pattern.compile(
                "(?s)<(?:[A-Za-z_][\\w.-]*:)?xmlEntrada(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z_][\\w.-]*:)?xmlEntrada\\s*>")
                .matcher(origem);
        if (!correspondencia.find() || correspondencia.find()) {
            throw erroDeValidacao("Folha SOAP sem intervalo inequivoco");
        }
        correspondencia.reset();
        correspondencia.find();
        String bruto = correspondencia.group(1);
        int base = correspondencia.start(1);
        if (bruto.contains("<")) {
            throw erroDeValidacao("Folha SOAP composta exige politica literal");
        }

        var deslocamentos = new ArrayList<Integer>();
        var decodificado = new StringBuilder();

        for (int indiceOriginal = 0; indiceOriginal < bruto.length();) {
            int inicio = indiceOriginal;
            char caractere = bruto.charAt(indiceOriginal++);
            String valor;
            if (caractere == '&') {
                int fim = bruto.indexOf(';', indiceOriginal);
                if (fim < 0) {
                    throw erroDeValidacao("Entidade SOAP invalida");
                }

                String entidade = bruto.substring(indiceOriginal, fim);
                valor = switch (entidade) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    default -> {
                        try {
                            int codigo = entidade.startsWith("#x") ? Integer.parseInt(entidade.substring(2), 16)
                                    : Integer.parseInt(entidade.substring(1));
                            yield new String(Character.toChars(codigo));
                        } catch (Exception excecao) {
                            throw erroDeValidacao("Entidade SOAP nao reconhecida");
                        }
                    }
                };
                indiceOriginal = fim + 1;
            } else if (caractere == '\r') {
                if (indiceOriginal < bruto.length() && bruto.charAt(indiceOriginal) == '\n') {
                    indiceOriginal++;
                }
                valor = "\n";
            } else {
                valor = String.valueOf(caractere);
            }

            for (int indiceNovo = 0; indiceNovo < valor.length(); indiceNovo++) {
                deslocamentos.add(inicio);
            }
            decodificado.append(valor);
        }
        deslocamentos.add(bruto.length());
        if (!decodificado.toString().equals(antes)) {
            throw erroDeValidacao("SOAP sem mapa lexical coerente");
        }

        var tokensOriginais = separarTokens(antes);
        var tokensNovos = separarTokens(depois);
        int quantidadeTokensOriginais = tokensOriginais.size(), quantidadeTokensNovos = tokensNovos.size();
        if ((long) quantidadeTokensOriginais * quantidadeTokensNovos > 4_000_000) {
            throw erroDeValidacao("Edicao SOAP excede limite literal");
        }
        int[][] comprimentos = new int[quantidadeTokensOriginais + 1][quantidadeTokensNovos + 1];
        for (int indiceOriginal = quantidadeTokensOriginais - 1; indiceOriginal >= 0; indiceOriginal--) {
            for (int indiceNovo = quantidadeTokensNovos - 1; indiceNovo >= 0; indiceNovo--) {
                comprimentos[indiceOriginal][indiceNovo] =
                        tokensOriginais.get(indiceOriginal).equals(tokensNovos.get(indiceNovo)) ? 1
                        + comprimentos[indiceOriginal + 1][indiceNovo + 1]
                        : Math.max(comprimentos[indiceOriginal + 1][indiceNovo],
                            comprimentos[indiceOriginal][indiceNovo + 1]);
            }
        }

        var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
        int indiceOriginal = 0, indiceNovo = 0, posicao = 0, inicio = -1;
        var substituicao = new StringBuilder();

        while (indiceOriginal < quantidadeTokensOriginais || indiceNovo < quantidadeTokensNovos) {
            if (indiceOriginal < quantidadeTokensOriginais && indiceNovo < quantidadeTokensNovos
                    && tokensOriginais.get(indiceOriginal).equals(tokensNovos.get(indiceNovo))) {
                if (inicio >= 0) {
                    edicoesPontuais.add(new LiteralPatcher.Patch(base + deslocamentos.get(inicio), base
                            + deslocamentos.get(posicao),
                            escapar(substituicao.toString())));
                    inicio = -1;
                    substituicao.setLength(0);
                }
                posicao += tokensOriginais.get(indiceOriginal++).length();
                indiceNovo++;
            } else {
                if (inicio < 0) {
                    inicio = posicao;
                }
                if (indiceNovo < quantidadeTokensNovos && (indiceOriginal == quantidadeTokensOriginais
                        || comprimentos[indiceOriginal][indiceNovo + 1] >= comprimentos[indiceOriginal
                        + 1][indiceNovo])) {
                    substituicao.append(tokensNovos.get(indiceNovo++));
                } else {
                    posicao += tokensOriginais.get(indiceOriginal++).length();
                }
            }
        }
        if (inicio >= 0) {
            edicoesPontuais.add(new LiteralPatcher.Patch(base + deslocamentos.get(inicio), base
                    + deslocamentos.get(posicao),
                    escapar(substituicao.toString())));
        }

        return LiteralPatcher.apply(origem, edicoesPontuais);
    }

    private static List<String> separarTokens(String texto) {
        var saida = new ArrayList<String>();
        var correspondencia = Pattern.compile("<[^>]*>|[^<]+").matcher(texto);

        while (correspondencia.find()) {
            saida.add(correspondencia.group());
        }
        if (!String.join("", saida).equals(texto)) {
            throw erroDeValidacao("XML sem tokens completos");
        }

        return saida;
    }

    private static String escapar(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private String editarJson(String origem, Map<String, Object> opcoes, Map<String, Object> referencia,
            Set<String> alterado,
            Set<String> tratados) throws Exception {
        if (alterado.contains("installments")) {
            throw erroDeValidacao("Alteracao da quantidade de parcelas JSON ainda sem politica literal");
        }

        JsonNode raiz = Catalog.JSON.readTree(origem.startsWith("\uFEFF") ? origem.substring(1) : origem);
        var pesos = new ArrayList<Long>();

        for (JsonNode linha : raiz.path("ListaCoberturas")) {
            linha.fields().forEachRemaining(campo -> {
                if (correspondeAoPremioDaCobertura(normalizar(campo.getKey()))) {
                    pesos.add(campo.getValue().asLong());
                }
            });
        }
        prepararCoberturas(opcoes, alterado, pesos);
        percorrerJson(raiz, opcoes, referencia, alterado, false, false, 0, tratados);
        return LiteralPatcher.json(origem, raiz);
    }

    private void percorrerJson(JsonNode no, Map<String, Object> opcoes, Map<String, Object> referencia,
            Set<String> alterado,
            boolean parcela, boolean cobertura, int numero, Set<String> tratados) {
        if (!no.isObject()) {
            return;
        }

        ObjectNode objeto = (ObjectNode) no;
        var nomes = new ArrayList<String>();
        objeto.fieldNames().forEachRemaining(nomes::add);

        for (String campo : nomes) {
            JsonNode valor = objeto.get(campo);
            if (valor.isArray()) {
                int indice = 0;
                for (JsonNode filho : valor) {
                    percorrerJson(filho, opcoes, referencia, alterado, campo.equals("ListaParcelas"),
                            campo.equals("ListaCoberturas"), ++indice, tratados);
                }
                continue;
            }
            if (valor.isContainerNode()) {
                throw erroDeValidacao("Objeto JSON sem mapeamento");
            }

            String substituicao = resolverSubstituicao(normalizar(campo), valor.asText(), opcoes, referencia,
                    alterado, parcela,
                    cobertura, Math.max(1, numero), tratados);
            if (substituicao != null) {
                if (valor.isNumber()) {
                    if (substituicao.matches("-?[0-9]+")) {
                        objeto.put(campo, Long.parseLong(substituicao));
                    } else {
                        throw erroDeValidacao("Edicao numerica JSON sem tipo integral comprovado");
                    }
                } else {
                    objeto.put(campo, substituicao);
                }
            }
        }
    }

    private String editarBatch(String origem, String identificadorLayout, Map<String, Object> opcoes, Map<String,
            Object> referencia,
            Set<String> alterado, Set<String> tratados) {
        JsonNode layout = catalogoDeContratos.layout(identificadorLayout);
        var correspondencia = Pattern.compile("([^\\r\\n]+)(\\r\\n|\\r|\\n|$)").matcher(origem);
        var linhas = new ArrayList<String>();
        var terminadores = new ArrayList<String>();

        while (correspondencia.find()) {
            linhas.add(correspondencia.group(1));
            terminadores.add(correspondencia.group(2));
        }
        if (linhas.isEmpty()) {
            throw erroDeValidacao("Arquivo posicional vazio");
        }

        String codigoParcela = linhas.stream().anyMatch(linhaRegistro -> linhaRegistro.startsWith("CR")) ? "CR" : "15";
        if (alterado.contains("installments")) {
            var posicoes = new ArrayList<Integer>();
            for (int indice = 0; indice < linhas.size(); indice++) {
                if (linhas.get(indice).startsWith(codigoParcela)) {
                    posicoes.add(indice);
                }
            }
            if (posicoes.isEmpty()) {
                throw erroDeValidacao("Arquivo sem parcelas editaveis");
            }

            int quantidade = lerInteiro(opcoes, "installments"), primeiro = posicoes.get(0);
            var linhasModelo = new ArrayList<String>();
            var terminadoresDeLinha = new ArrayList<String>();

            for (int indiceLinhaParcela : posicoes) {
                linhasModelo.add(linhas.get(indiceLinhaParcela));
                terminadoresDeLinha.add(terminadores.get(indiceLinhaParcela));
            }

            for (int indice = posicoes.size() - 1; indice >= 0; indice--) {
                linhas.remove((int) posicoes.get(indice));
                terminadores.remove((int) posicoes.get(indice));
            }

            for (int indice = 0; indice < quantidade; indice++) {
                linhas.add(primeiro + indice, linhasModelo.get(Math.min(indice, linhasModelo.size() - 1)));
                terminadores.add(primeiro + indice, terminadoresDeLinha.get(Math.min(indice,
                        terminadoresDeLinha.size() - 1)));
            }
        }

        var pesos = new ArrayList<Long>();
        for (String linha : linhas) {
            if (linha.startsWith("CC") || linha.startsWith("50")) {
                for (JsonNode registro : layout.path("registros")) {
                    if (linha.startsWith(registro.path("codigo").asText())) {
                        for (JsonNode campo : registro.path("campos")) {
                            if (correspondeAoPremioDaCobertura(normalizar(campo.path("nome").asText()))) {
                                pesos.add(Long.parseLong(
                                        linha.substring(campo.path("inicio").asInt() - 1, campo.path("fim").asInt())
                                                .strip()));
                            }
                        }
                    }
                }
            }
        }
        prepararCoberturas(opcoes, alterado, pesos);
        var textoMontado = new StringBuilder();
        int parcela = 0;

        for (int indice = 0; indice < linhas.size(); indice++) {
            String linha = linhas.get(indice), codigo = linha.substring(0, 2);
            JsonNode registro = null;

            for (JsonNode candidato : layout.path("registros")) {
                if (candidato.path("codigo").asText().equals(codigo)) {
                    registro = candidato;
                }
            }
            if (registro == null) {
                throw erroDeValidacao("Registro sem contrato");
            }
            registro = PositionalVariants.record(identificadorLayout, registro, linha);
            boolean registroDeParcela = codigo.equals("CR") || codigo.equals("15"),
                    cobertura = codigo.equals("CC") || codigo.equals("50");
            if (registroDeParcela) {
                parcela++;
            }

            var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
            for (JsonNode campo : registro.path("campos")) {
                String nome = normalizar(campo.path("nome").asText());
                int inicio = campo.path("inicio").asInt() - 1, fim = campo.path("fim").asInt();
                String anterior = linha.substring(inicio, fim);
                String valor = resolverSubstituicao(nome, anterior.strip(), opcoes, referencia, alterado,
                        registroDeParcela, cobertura,
                        Math.max(1, parcela), tratados);
                if (alterado.contains("installments") && codigo.equals("TR")
                        && nome.equals("quantidadederegistrosdemovimento")) {
                    valor = String.valueOf(linhas.size());
                }
                if (valor != null) {
                    edicoesPontuais.add(new LiteralPatcher.Patch(inicio, fim, preencherCampo(valor, anterior,
                            campo.path("tipo").asText())));
                }
            }
            textoMontado.append(LiteralPatcher.apply(linha, edicoesPontuais)).append(terminadores.get(indice));
        }

        return textoMontado.toString();
    }

    private String resolverSubstituicao(String nome, String anterior, Map<String, Object> opcoes, Map<String,
            Object> referencia,
            Set<String> alterado, boolean parcela, boolean cobertura, int numero, Set<String> tratados) {
        if (alterado.contains("paymentCode") && nome.contains("descricao")
                && (nome.contains("formapagamento") || nome.contains("formadepagamento")) && !anterior.isBlank()) {
            throw erroDeValidacao("Descricao do pagamento importado exige mapeamento antes de alterar o codigo");
        }

        String chave = mapearCampoParaOpcao(nome);
        if (chave != null && alterado.contains(chave)) {
            tratados.add(chave);
            return resolverValorOpcao(nome, chave, opcoes, anterior);
        }
        if (alterado.contains("installments")
                && (nome.contains("quantidadeparcelas") || nome.equals("numerodeparcelas"))) {
            tratados.add("installments");
            return String.valueOf(lerInteiro(opcoes, "installments"));
        }
        if (parcela && (alterado.contains("premiumCents") || alterado.contains("installments")
                || alterado.contains("startDate"))) {
            String valor = calcularValorParcela(nome, opcoes, numero, anterior);
            if (valor != null) {
                if (alterado.contains("premiumCents")) {
                    tratados.add("premiumCents");
                }
                if (alterado.contains("installments")) {
                    tratados.add("installments");
                }
                if (alterado.contains("startDate") && nome.contains("vencimento")) {
                    tratados.add("startDate");
                }

                return valor;
            }
        }
        if ((alterado.contains("premiumCents") || alterado.contains("installments"))
                && (nome.equals("valordaprimeiraparcela") || nome.equals("valordasdemaisparcelas"))) {
            int quantidade = lerInteiro(opcoes, "installments");
            long premio = lerNumero(opcoes, "premiumCents"), iof = premio * 738 / 10000;
            int indice = nome.equals("valordaprimeiraparcela") ? 1 : 2;
            return String.valueOf(indice > quantidade ? 0 : ratearValor(premio, quantidade, indice) + ratearValor(iof,
                    quantidade, indice));
        }
        if (alterado.contains("premiumCents")) {
            long premio = lerNumero(opcoes, "premiumCents"), iof = premio * 738 / 10000;
            if (cobertura && correspondeAoPremioDaCobertura(nome)) {
                tratados.add("premiumCents");
                Allocation rateio = (Allocation) opcoes.get("__coverageAllocation");
                if (rateio == null) {
                    throw erroDeValidacao("Premios de cobertura sem base proporcional");
                }

                return String.valueOf(rateio.proximoValorRateado(Long.parseLong(anterior)));
            }
            if (nome.contains("valorpremioliquido") || nome.equals("valordopremioliquido")) {
                tratados.add("premiumCents");
                return String.valueOf(premio);
            }
            if (nome.contains("valoriof") || nome.equals("valordoiof")) {
                return String.valueOf(iof);
            }
            if (nome.startsWith("valordopremiototal") || nome.contains("valortotalpremio") || nome.equals("valortotal")
                    || nome.equals("valortotalparcela")) {
                return String.valueOf(premio + iof);
            }
        }

        return null;
    }

    private String calcularValorParcela(String nome, Map<String, Object> opcoes, int indice, String anterior) {
        int quantidade = lerInteiro(opcoes, "installments");
        long premio = lerNumero(opcoes, "premiumCents"), iof = premio * 738 / 10000, premioParcela =
                ratearValor(premio, quantidade, indice),
                imposto = ratearValor(iof, quantidade, indice);
        if (nome.contains("numeroparcela") || nome.contains("numerodaparcela")) {
            return String.format("%04d", indice);
        }
        if (nome.startsWith("data") && nome.contains("vencimento")) {
            return formatarData(LocalDate.parse(String.valueOf(opcoes.get("startDate"))).plusMonths(indice - 1), anterior);
        }
        if (nome.contains("valorpremioliquido") || nome.equals("valorliquido")) {
            return String.valueOf(premioParcela);
        }
        if (nome.contains("valoriof") || nome.equals("valordoiof")) {
            return String.valueOf(imposto);
        }
        if (nome.contains("valortotalparcela") || nome.equals("valordovencimento") || nome.equals("valortotal")) {
            return String.valueOf(premioParcela + imposto);
        }

        return null;
    }

    private static String mapearCampoParaOpcao(String nome) {
        if (nome.equals("danosmateriais")) {
            return "materialLimitCents";
        }
        if (nome.equals("danoscorporais")) {
            return "bodilyLimitCents";
        }
        if (Set.of("percentualcomissao", "percentualcomissaocalculopremio", "percentualdecomissaocorretagem")
                .contains(nome)) {
            return "commissionBasisPoints";
        }
        if (nome.equals("placa") || nome.equals("numeroplacaauto")) {
            return "plate";
        }
        if (nome.contains("chassi") && !nome.startsWith("indicador")) {
            return "chassis";
        }
        if (Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa").contains(nome)) {
            return "personType";
        }
        if (nome.equals("numerocpfcgc") || nome.equals("numerodocpfoucgc") || nome.equals("cpfcnpjdocliente")
                || nome.equals("numerodocumento")) {
            return "document";
        }
        if (nome.equals("apolice") || nome.equals("numeroapolice") || nome.equals("numerodaapolice")) {
            return "policyNumber";
        }
        if (nome.contains("sucursal")) {
            return "branch";
        }
        if (nome.equals("carteira")) {
            return "portfolio";
        }
        if (nome.equals("numeroproposta") || nome.equals("numerodaproposta") || nome.equals("codigodaproposta")) {
            return "proposal";
        }
        if (!nome.contains("descricao") && (nome.contains("formapagamento") || nome.contains("formadepagamento"))) {
            return "paymentCode";
        }
        if (nome.startsWith("data") && (nome.contains("iniciovigencia") || nome.contains("iniciodavigencia"))) {
            return "startDate";
        }
        if (nome.startsWith("data") && (nome.contains("fimvigencia") || nome.contains("terminovigencia")
                || nome.contains("finaldavigencia"))) {
            return "endDate";
        }
        if (nome.startsWith("data") && (nome.contains("cancelamento") || nome.contains("emissaoendosso"))) {
            return "effectDate";
        }

        return null;
    }

    private static String resolverValorOpcao(String nome, String chave, Map<String, Object> opcoes, String anterior) {
        Object valor = opcoes.get(chave);
        if (valor == null) {
            throw erroDeValidacao("Remocao de valor importado sem regra: " + chave);
        }
        if (chave.equals("commissionBasisPoints") && nome.equals("percentualcomissaocalculopremio")) {
            return String.valueOf(Math.multiplyExact(Long.parseLong(valor.toString()), 1000000L));
        }
        if (chave.endsWith("Date")) {
            return formatarData(LocalDate.parse(valor.toString()), anterior);
        }
        if (chave.equals("personType") && (anterior.equals("F") || anterior.equals("J"))) {
            return valor.toString().equals("2") ? "J" : "F";
        }
        if (chave.equals("personType") && (anterior.equals("13") || anterior.equals("14"))) {
            return valor.toString().equals("2") ? "14" : "13";
        }
        if (chave.equals("paymentCode") && anterior.matches("0*20") && valor.toString().equals("06")) {
            return "20";
        }

        return valor.toString();
    }

    private static String formatarData(LocalDate data, String anterior) {
        return anterior.matches("\\d{8}") ? data.format(DateTimeFormatter.ofPattern("ddMMuuuu"))
                : anterior.matches("\\d{2}/\\d{2}/\\d{4}") ? data.format(DateTimeFormatter.ofPattern("dd/MM/uuuu"))
                        : data.toString();
    }

    private static String preencherCampo(String valor, String original, String tipo) {
        int largura = original.length();
        if (valor.length() > largura && valor.matches("0+[0-9]+")) {
            valor = valor.replaceFirst("^0+(?!$)", "");
        }
        if (valor.length() > largura) {
            throw erroDeValidacao("Valor alterado excede campo importado");
        }

        return tipo.equals("NUMERO") || tipo.equals("DECIMAL") || tipo.equals("DATA")
                ? "0".repeat(largura - valor.length()) + valor
                : valor + " ".repeat(largura - valor.length());
    }

    private static boolean temAncestral(Element elemento, String nome) {
        for (Node noFilho = elemento.getParentNode(); noFilho instanceof Element; noFilho = noFilho.getParentNode()) {
            if (noFilho.getLocalName() != null ? noFilho.getLocalName().equals(nome)
                    : noFilho.getNodeName().equals(nome)) {
                return true;
            }
        }

        return false;
    }

    private static String normalizar(String nome) {
        return Synthetic.normalized(nome).replaceFirst("\\d+$", "");
    }

    private static long ratearValor(long total, int quantidade, int indice) {
        return total / quantidade + (indice <= total % quantidade ? 1 : 0);
    }

    private static boolean correspondeAoPremioDaCobertura(String nome) {
        return nome.contains("valorpremio") || nome.equals("valordopremio");
    }

    private static void prepararCoberturas(Map<String, Object> opcoes, Set<String> alterado, List<Long> pesos) {
        if (alterado.contains("premiumCents") && !pesos.isEmpty()) {
            opcoes.put("__coverageAllocation", new Allocation(pesos, lerNumero(opcoes, "premiumCents")));
        }
    }

    private static final class Allocation {

        final List<Long> pesosDasCoberturas;
        final java.math.BigInteger valorTotalParaRateio, somaDosPesos;
        java.math.BigInteger pesoAcumulado = java.math.BigInteger.ZERO;
        long valorDistribuido;
        int indiceAtual;

        Allocation(List<Long> pesos, long valorTotal) {
            this.pesosDasCoberturas = List.copyOf(pesos);
            this.valorTotalParaRateio = java.math.BigInteger.valueOf(valorTotal);
            java.math.BigInteger soma = java.math.BigInteger.ZERO;

            for (long peso : pesos) {
                if (peso < 0) {
                    throw erroDeValidacao("Premios negativos exigem politica de rateio");
                }
                soma = soma.add(java.math.BigInteger.valueOf(peso));
            }
            this.somaDosPesos = soma;
        }

        long proximoValorRateado(long anterior) {
            if (indiceAtual >= pesosDasCoberturas.size() || pesosDasCoberturas.get(indiceAtual++) != anterior) {
                throw erroDeValidacao("Ordem das coberturas divergente");
            }
            if (somaDosPesos.signum() == 0) {
                return anterior;
            }
            pesoAcumulado = pesoAcumulado.add(java.math.BigInteger.valueOf(anterior));
            long acumulado = valorTotalParaRateio.multiply(pesoAcumulado).divide(somaDosPesos).longValueExact(),
                    valor = acumulado - valorDistribuido;
            valorDistribuido = acumulado;
            return valor;
        }
    }

    private static long lerNumero(Map<String, Object> mapa, String chave) {
        Object valor = mapa.get(chave);
        if (valor == null) {
            throw erroDeValidacao("Valor de referencia ausente: " + chave);
        }

        return Long.parseLong(valor.toString());
    }

    private static int lerInteiro(Map<String, Object> mapa, String chave) {
        long valor = lerNumero(mapa, chave);
        if (valor < 1 || valor > 12) {
            throw erroDeValidacao("Quantidade de parcelas invalida");
        }

        return (int) valor;
    }

    private static Map<String, Object> normalizarChaves(Map<String, Object> entrada) {
        var saida = new TreeMap<String, Object>();
        entrada.forEach((chave, valor) -> saida.put(chave, normalizarValorImportado(valor)));
        return saida;
    }

}
