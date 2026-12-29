package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Edit;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.erroDeValidacao;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.preencherEspacos;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.removerBom;

final class WorkspaceEditor {

    private WorkspaceEditor() {
    }

    static void validarEdicao(Slot posicao, String valor) {
        if (posicao.field().width() > 0 && valor.length() > posicao.field().width()) {
            throw erroDeValidacao("Valor excede o tamanho do campo " + posicao.field().name());
        }
        if (posicao.field().type().equals("number") && !valor.isBlank()
                && !valor.matches(posicao.line() >= 0 ? "[0-9]+" : "-?[0-9]+")) {
            throw erroDeValidacao("Valor inteiro invalido");
        }
        if (posicao.line() >= 0 && posicao.field().type().equals("decimal") && !valor.isBlank()
                && !valor.matches("[0-9]+")) {
            throw erroDeValidacao("Valor posicional deve manter a escala inteira do arquivo");
        }
        if (posicao.field().type().equals("decimal") && posicao.line() < 0 && !valor.isBlank()) {
            try {
                new BigDecimal(valor);
            } catch (Exception excecao) {
                throw erroDeValidacao("Valor numerico invalido");
            }
        }
        if (posicao.field().type().equals("boolean") && !Set.of("true", "false").contains(valor)) {
            throw erroDeValidacao("Valor booleano invalido");
        }
    }

    static String aplicarEdicoes(File arquivo, String original, List<Edit> edicoes, Map<String, Slot> posicoes) {
        if (edicoes.isEmpty()) {
            return original;
        }

        try {
            if (arquivo.format().equals("TEXT")) {
                return edicoes.get(0).value();
            }
            if (arquivo.format().equals("JSON")) {
                JsonNode arvore = Catalog.JSON.readTree(removerBom(original));
                Map<String, String> escalares = new HashMap<>();

                for (Edit edicao : edicoes) {
                    Slot posicao = posicoes.get(edicao.fieldId());
                    JsonNode pai = arvore.at(posicao.pointer().substring(0, posicao.pointer().lastIndexOf('/')));
                    String chaveApontada = posicao.pointer()
                            .substring(posicao.pointer().lastIndexOf('/') + 1)
                            .replace("~1", "/")
                            .replace("~0", "~");
                    JsonNode valor = posicao.definition().isNumber() ? Catalog.JSON.readTree(edicao.value())
                            : posicao.definition().isBoolean() ? BooleanNode.valueOf(Boolean.parseBoolean(edicao.value()))
                                    : TextNode.valueOf(edicao.value());
                    if (valor == null) {
                        throw erroDeValidacao("Valor JSON vazio");
                    }
                    if (pai.isObject()) {
                        ((ObjectNode) pai).set(chaveApontada, valor);
                    } else {
                        ((ArrayNode) pai).set(Integer.parseInt(chaveApontada), valor);
                    }
                    if (posicao.definition().isNumber() || posicao.definition().isBoolean()) {
                        escalares.put(posicao.pointer(), edicao.value());
                    }
                }

                var edicoesPontuais = new ArrayList<>(LiteralPatcher.jsonPatches(original, arvore));
                var numerico = gerarEdicoesEscalaresJson(original, escalares);
                edicoesPontuais.removeIf(edicaoPontual -> numerico.stream().anyMatch(novaEdicao ->
                        novaEdicao.start() == edicaoPontual.start()));
                edicoesPontuais.addAll(numerico);
                return LiteralPatcher.apply(original, edicoesPontuais);
            }
            if (arquivo.format().equals("XML")) {
                String origem = original;
                Map<Integer, List<Edit>> edicoesInternas = new LinkedHashMap<>();
                var direto = new ArrayList<Edit>();

                for (Edit edicao : edicoes) {
                    Slot posicao = posicoes.get(edicao.fieldId());
                    if (posicao.pointer() != null && posicao.pointer().startsWith("xml:")) {
                        edicoesInternas.computeIfAbsent(posicao.xmlIndex(), chave -> new ArrayList<>()).add(edicao);
                    } else {
                        direto.add(edicao);
                    }
                }

                Document documento = ExportContracts.parse(removerBom(origem));
                var elementos = new ArrayList<Element>();
                coletarElementos(documento.getDocumentElement(), elementos);

                for (var entrada : edicoesInternas.entrySet()) {
                    Element externo = elementos.get(entrada.getKey());
                    String interno = externo.getTextContent();
                    Map<Integer, String> alteracoes = new LinkedHashMap<>();

                    for (Edit edicao : entrada.getValue()) {
                        alteracoes.put(Integer.parseInt(posicoes.get(edicao.fieldId()).pointer().substring(4)),
                                edicao.value());
                    }
                    externo.setTextContent(editarXml(interno, alteracoes));
                }
                origem = LiteralPatcher.xml(origem, documento);
                Map<Integer, String> alteracoes = new LinkedHashMap<>();

                for (Edit edicao : direto) {
                    alteracoes.put(posicoes.get(edicao.fieldId()).xmlIndex(), edicao.value());
                }

                return editarXml(origem, alteracoes);
            }
            if (arquivo.format().equals("BATCH")) {
                var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
                List<String> linhas = separarLinhas(original);
                List<Integer> deslocamentos = localizarLinhas(original);

                for (Edit edicao : edicoes) {
                    Slot posicao = posicoes.get(edicao.fieldId());
                    int inicio = posicao.definition().path("inicio").asInt() - 1, fim =
                            posicao.definition().path("fim").asInt(),
                            bom = linhas.get(posicao.line()).startsWith("\uFEFF") ? 1 : 0;
                    String anterior = removerBom(linhas.get(posicao.line())).substring(inicio, fim), valor = edicao.value();
                    String preenchido = valor.equals(anterior.strip()) ? anterior
                            : posicao.field().type().equals("number") || posicao.field().type().equals("decimal")
                                    || posicao.field().type().equals("date") ? preencherEspacos(valor, fim - inicio)
                                            : valor + " ".repeat(fim - inicio - valor.length());
                    edicoesPontuais.add(new LiteralPatcher.Patch(deslocamentos.get(posicao.line()) + bom + inicio,
                            deslocamentos.get(posicao.line()) + bom + fim, preenchido));
                }

                return LiteralPatcher.apply(original, edicoesPontuais);
            }
            throw erroDeValidacao("Arquivo sem edicao literal");
        } catch (IllegalArgumentException excecao) {
            throw excecao;
        } catch (Exception excecao) {
            throw erroDeValidacao("Nao foi possivel aplicar a edicao literal");
        }
    }

    static String selecionarLinhas(File arquivo, String origem, List<Part> partes, Set<String> selecionado) {
        Set<Integer> manter = new HashSet<>(), associado = new HashSet<>();
        for (Part parte : partes) {
            associado.addAll(parte.linhas);
            if (selecionado.contains(parte.id)) {
                manter.addAll(parte.linhas);
            }
        }

        List<String> linhas = separarLinhas(origem);
        List<Integer> inicios = localizarLinhas(origem);
        // Associate transport wrappers with their own envelope; do not retain headers from other proposals.
        var envelopes = new ArrayList<Integer>();
        for (int indice = 0; indice < linhas.size(); indice++) {
            String codigo = removerBom(linhas.get(indice));
            if (codigo.startsWith("HE") || codigo.startsWith("01") && !RenewalDetails.supports(arquivo.layout())) {
                envelopes.add(indice);
            }
        }
        if (envelopes.isEmpty()) {
            envelopes.add(0);
        }

        Set<Integer> retido = new HashSet<>();
        for (int indiceEnvelope = 0; indiceEnvelope < envelopes.size(); indiceEnvelope++) {
            int inicio = envelopes.get(indiceEnvelope), fim = indiceEnvelope + 1 < envelopes.size()
                    ? envelopes.get(indiceEnvelope + 1) : linhas.size();
            boolean envelopeSelecionado = false;

            for (int indice = inicio; indice < fim; indice++) {
                if (manter.contains(indice)) {
                    envelopeSelecionado = true;
                    break;
                }
            }
            if (envelopeSelecionado) {
                for (int indice = inicio; indice < fim; indice++) {
                    if (!associado.contains(indice) || manter.contains(indice)) {
                        retido.add(indice);
                    }
                }
            }
        }

        StringBuilder textoMontado = new StringBuilder();
        for (int indice = 0; indice < linhas.size(); indice++) {
            if (retido.contains(indice)) {
                int fim = indice + 1 < inicios.size() ? inicios.get(indice + 1) : origem.length();
                textoMontado.append(origem, inicios.get(indice), fim);
            }
        }

        String resultado = textoMontado.toString();
        if (origem.startsWith("\uFEFF") && !resultado.startsWith("\uFEFF")) {
            resultado = "\uFEFF" + resultado;
        }

        return recalcularContagens(arquivo, resultado);
    }

    private static String recalcularContagens(File arquivo, String origem) {
        if (RenewalDetails.supports(arquivo.layout())) {
            return origem;
        }

        List<String> linhas = separarLinhas(origem);
        List<Integer> inicios = localizarLinhas(origem);
        var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
        int inicioEnvelope = 0;
        if (RenewalDetails.automatic(arquivo.layout())) {
            for (int indice = 0; indice < linhas.size(); indice++) {
                if (removerBom(linhas.get(indice)).startsWith("999999999999")) {
                    edicoesPontuais.add(new LiteralPatcher.Patch(inicios.get(indice) + 12, inicios.get(indice) + 19,
                            preencherEspacos(String.valueOf(linhas.size()), 7)));
                }
            }

            return LiteralPatcher.apply(origem, edicoesPontuais);
        }

        for (int indice = 0; indice < linhas.size(); indice++) {
            String linha = removerBom(linhas.get(indice));
            if (linha.startsWith("HE") || linha.startsWith("01")) {
                inicioEnvelope = indice;
            }
            if (linha.startsWith("TR") && linha.length() >= 12) {
                long quantidade = linhas.subList(inicioEnvelope, indice + 1).stream().filter(linhaRegistro ->
                        !linhaRegistro.isBlank()).count();
                edicoesPontuais.add(new LiteralPatcher.Patch(inicios.get(indice) + 2, inicios.get(indice) + 12,
                        preencherEspacos(String.valueOf(quantidade), 10)));
            }
        }
        if (arquivo.layout().endsWith("-TProcesso") || arquivo.layout().endsWith("ParcelaComissao")
                || arquivo.layout().equals("santander-emissao-propostas")) {
            for (int indice = 0; indice < linhas.size(); indice++) {
                if (removerBom(linhas.get(indice)).startsWith("01") && removerBom(linhas.get(indice)).length() >= 100) {
                    int fim = indice + 1;
                    while (fim < linhas.size() && !removerBom(linhas.get(fim)).startsWith("01")) {
                        fim++;
                    }

                    long quantidade = linhas.subList(indice, fim).stream().filter(linhaRegistro ->
                            !linhaRegistro.isBlank()).count();
                    int bom = linhas.get(indice).startsWith("\uFEFF") ? 1 : 0;
                    edicoesPontuais.add(new LiteralPatcher.Patch(inicios.get(indice) + bom + 93, inicios.get(indice)
                            + bom + 100,
                            preencherEspacos(String.valueOf(quantidade), 7)));
                }
            }
        }

        return LiteralPatcher.apply(origem, edicoesPontuais);
    }

    static String selecionarPartesXml(String origem, List<Part> partes, Set<String> selecionado) {
        Set<Integer> remover = new HashSet<>();
        for (Part parte : partes) {
            if (!selecionado.contains(parte.id) && parte.id.contains("-produto-")) {
                remover.add(Integer.parseInt(parte.id.substring(parte.id.lastIndexOf('-') + 1)));
            }
        }

        var correspondencia = Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>|<\\?.*?\\?>|<[^>]+>").matcher(origem);
        var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
        Deque<int[]> pilha = new ArrayDeque<>();
        int indice = 0;

        while (correspondencia.find()) {
            String tag = correspondencia.group();
            if (tag.startsWith("<!") || tag.startsWith("<?")) {
                continue;
            }
            if (tag.startsWith("</")) {
                int[] inicio = pilha.pop();
                if (remover.contains(inicio[0])) {
                    edicoesPontuais.add(new LiteralPatcher.Patch(inicio[1], correspondencia.end(), ""));
                }
            } else {
                int atual = indice++;
                if (tag.matches("(?s).*?/\\s*>")) {
                    if (remover.contains(atual)) {
                        edicoesPontuais.add(new LiteralPatcher.Patch(correspondencia.start(), correspondencia.end(), ""));
                    }
                } else {
                    pilha.push(new int[] { atual, correspondencia.start() });
                }
            }
        }

        return LiteralPatcher.apply(origem, edicoesPontuais);
    }

    private static List<String> separarLinhas(String texto) {
        var saida = new ArrayList<String>();
        var correspondencia = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(texto);

        while (correspondencia.find()) {
            if (correspondencia.start() < texto.length()) {
                saida.add(correspondencia.group(1));
            }
        }

        return saida;
    }

    private static List<Integer> localizarLinhas(String texto) {
        var saida = new ArrayList<Integer>();
        var correspondencia = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(texto);

        while (correspondencia.find()) {
            if (correspondencia.start() < texto.length()) {
                saida.add(correspondencia.start());
            }
        }

        return saida;
    }

    private static void coletarElementos(Element no, List<Element> saida) {
        saida.add(no);
        for (Node noFilho = no.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
            if (noFilho instanceof Element elemento) {
                coletarElementos(elemento, saida);
            }
        }
    }

    private static String editarXml(String origem, Map<Integer, String> alteracoes) throws Exception {
        if (alteracoes.isEmpty()) {
            return origem;
        }
        // Expand only the self-closing leaves that are actually edited, retaining their original attributes.
        var correspondencia = Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>|<\\?.*?\\?>|<[^>]+>").matcher(origem);
        var expansoes = new ArrayList<LiteralPatcher.Patch>();
        int indice = 0;

        while (correspondencia.find()) {
            String tag = correspondencia.group();
            if (tag.startsWith("</") || tag.startsWith("<!") || tag.startsWith("<?")) {
                continue;
            }

            String valor = alteracoes.get(indice++);
            if (valor != null && !valor.isEmpty()) {
                String alterado = tag.replaceAll("(\\s[\\w.-]+:nil\\s*=\\s*(['\"]))(?:true|1)(\\2)", "$1false$3");
                if (alterado.matches("(?s).*?/\\s*>")) {
                    var nome = Pattern.compile("<([^\\s/>]+)").matcher(alterado);
                    if (!nome.find()) {
                        throw erroDeValidacao("Elemento XML invalido");
                    }

                    int barra = alterado.lastIndexOf('/');
                    alterado = alterado.substring(0, barra) + ">" + "</" + nome.group(1) + ">";
                }
                if (!alterado.equals(tag)) {
                    expansoes.add(new LiteralPatcher.Patch(correspondencia.start(), correspondencia.end(), alterado));
                }
            }
        }
        origem = LiteralPatcher.apply(origem, expansoes);
        Document documento = ExportContracts.parse(removerBom(origem));
        var elementos = new ArrayList<Element>();
        coletarElementos(documento.getDocumentElement(), elementos);

        for (var alteracao : alteracoes.entrySet()) {
            elementos.get(alteracao.getKey()).setTextContent(alteracao.getValue());
        }

        return LiteralPatcher.xml(origem, documento);
    }

    private static List<LiteralPatcher.Patch> gerarEdicoesEscalaresJson(String origem, Map<String, String> alteracoes)
            throws Exception {
        var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();
        int bom = origem.startsWith("\uFEFF") ? 1 : 0;
        Deque<LiteralPatcher.Frame> pilha = new ArrayDeque<>();

        try (JsonParser analisador = Catalog.JSON.getFactory().createParser(origem.substring(bom))) {
            JsonToken token;
            while ((token = analisador.nextToken()) != null) {
                if (token == JsonToken.FIELD_NAME) {
                    pilha.peek().setField(analisador.currentName());
                    continue;
                }
                if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
                    pilha.pop();
                    continue;
                }

                String caminho = pilha.isEmpty() ? "" : pilha.peek().next();
                if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                    pilha.push(new LiteralPatcher.Frame(caminho, token == JsonToken.START_OBJECT));
                    continue;
                }

                String valor = alteracoes.get(caminho);
                if (valor != null && !valor.equals(analisador.getText())) {
                    int inicio = bom + (int) analisador.currentTokenLocation().getCharOffset();
                    edicoesPontuais.add(new LiteralPatcher.Patch(inicio, inicio + analisador.getText().length(), valor));
                }
            }
        }

        return edicoesPontuais;
    }
}
