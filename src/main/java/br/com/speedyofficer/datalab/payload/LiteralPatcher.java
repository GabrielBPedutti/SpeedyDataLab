package br.com.speedyofficer.datalab.payload;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.w3c.dom.*;

/** Parsers validate the model; only approved string intervals are edited in the original. */
public final class LiteralPatcher {

    private LiteralPatcher() {
    }

    public record Patch(int start, int end, String replacement) {
    }

    public static List<Patch> diff(String old, String value) {
        int prefixo = 0;
        while (prefixo < old.length() && prefixo < value.length() && old.charAt(prefixo) == value.charAt(prefixo)) {
            prefixo++;
        }

        int sufixo = 0;
        while (sufixo < old.length() - prefixo && sufixo < value.length() - prefixo
                && old.charAt(old.length() - 1 - sufixo) == value.charAt(value.length() - 1 - sufixo)) {
            sufixo++;
        }

        String trechoOriginal = old.substring(prefixo, old.length() - sufixo);
        String trechoNovo = value.substring(prefixo, value.length() - sufixo);
        List<Patch> saida = new ArrayList<>();
        if (trechoOriginal.isEmpty() || trechoNovo.isEmpty()) {
            return trechoOriginal.equals(trechoNovo) ? saida : List.of(new Patch(prefixo, prefixo
                    + trechoOriginal.length(), trechoNovo));
        }
        if ((long) trechoOriginal.length() * trechoNovo.length() > 2_000_000) {
            throw new IllegalArgumentException("Texto alterado excede limite do planejador de intervalos");
        }

        // A subsequência comum mantém os caracteres intermediários que ainda podem ser aproveitados.
        int[][] lcs = new int[trechoOriginal.length() + 1][trechoNovo.length() + 1];
        for (int indiceOriginal = trechoOriginal.length() - 1; indiceOriginal >= 0; indiceOriginal--) {
            for (int indiceNovo = trechoNovo.length() - 1; indiceNovo >= 0; indiceNovo--) {
                lcs[indiceOriginal][indiceNovo] = trechoOriginal.charAt(indiceOriginal) == trechoNovo.charAt(indiceNovo)
                        ? 1 + lcs[indiceOriginal + 1][indiceNovo + 1]
                        : Math.max(lcs[indiceOriginal + 1][indiceNovo], lcs[indiceOriginal][indiceNovo + 1]);
            }
        }

        int indiceOriginal = 0;
        int indiceNovo = 0;
        int inicio = -1;
        int novoInicio = -1;

        while (indiceOriginal < trechoOriginal.length() || indiceNovo < trechoNovo.length()) {
            if (indiceOriginal < trechoOriginal.length() && indiceNovo < trechoNovo.length()
                    && trechoOriginal.charAt(indiceOriginal) == trechoNovo.charAt(indiceNovo)) {
                if (inicio >= 0) {
                    saida.add(new Patch(prefixo + inicio, prefixo + indiceOriginal, trechoNovo.substring(novoInicio,
                            indiceNovo)));
                    inicio = -1;
                }
                indiceOriginal++;
                indiceNovo++;
            } else {
                if (inicio < 0) {
                    inicio = indiceOriginal;
                    novoInicio = indiceNovo;
                }
                if (indiceNovo < trechoNovo.length() && (indiceOriginal == trechoOriginal.length()
                        || lcs[indiceOriginal][indiceNovo + 1] >= lcs[indiceOriginal + 1][indiceNovo])) {
                    indiceNovo++;
                } else {
                    indiceOriginal++;
                }
            }
        }
        if (inicio >= 0) {
            saida.add(new Patch(prefixo + inicio, prefixo + indiceOriginal, trechoNovo.substring(novoInicio, indiceNovo)));
        }

        return saida;
    }

    public static String apply(String original, List<Patch> patches) {
        List<Patch> ordenado = new ArrayList<>(patches);
        ordenado.sort(Comparator.comparingInt(Patch::start));
        StringBuilder textoMontado = new StringBuilder();
        int deslocamento = 0;

        for (Patch edicaoPontual : ordenado) {
            if (edicaoPontual.start() < deslocamento || edicaoPontual.end() < edicaoPontual.start()
                    || edicaoPontual.end() > original.length()) {
                throw new IllegalArgumentException("Intervalos de sanitizacao conflitantes");
            }
            textoMontado.append(original, deslocamento, edicaoPontual.start()).append(edicaoPontual.replacement());
            deslocamento = edicaoPontual.end();
        }

        return textoMontado.append(original, deslocamento, original.length()).toString();
    }

    public static final class Frame {

        final String caminhoDoCampo;
        final boolean isObjetoJson;
        int indiceAtual;
        private String nomeDoCampo;

        public Frame(String caminho, boolean isObjeto) {
            this.caminhoDoCampo = caminho;
            this.isObjetoJson = isObjeto;
        }

        public void setField(String field) {
            this.nomeDoCampo = field;
        }

        public String next() {
            return caminhoDoCampo + "/" + (isObjetoJson ? nomeDoCampo.replace("~", "~0").replace("/", "~1")
                    : indiceAtual++);
        }
    }

    public static List<Patch> jsonPatches(String original, JsonNode resolved) throws Exception {
        int bom = original.startsWith("\uFEFF") ? 1 : 0;
        List<Patch> edicoesPontuais = new ArrayList<>();
        Deque<Frame> pilha = new ArrayDeque<>();

        try (JsonParser analisador = Catalog.JSON.getFactory().createParser(original.substring(bom))) {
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
                    pilha.push(new Frame(caminho, token == JsonToken.START_OBJECT));
                    continue;
                }
                if (token.isNumeric()) {
                    JsonNode substituicao = resolved.at(caminho);
                    if (substituicao.isIntegralNumber() && !substituicao.asText().equals(analisador.getText())) {
                        int inicio = bom + (int) analisador.currentTokenLocation().getCharOffset();
                        edicoesPontuais.add(new Patch(inicio, inicio + analisador.getText().length(),
                                substituicao.asText()));
                    }
                    continue;
                }
                if (token != JsonToken.VALUE_STRING) {
                    continue;
                }

                String valor = resolved.at(caminho).asText();
                if (valor.equals(analisador.getText())) {
                    continue;
                }

                int inicio = bom + (int) analisador.currentTokenLocation().getCharOffset(), fim = inicio + 1;
                boolean escapado = false;

                while (fim < original.length()) {
                    char caractere = original.charAt(fim++);
                    if (escapado) {
                        escapado = false;
                    } else if (caractere == '\\') {
                        escapado = true;
                    } else if (caractere == '"') {
                        break;
                    }
                }

                String bruto = original.substring(inicio + 1, fim - 1);
                int[] deslocamentos = mapearPosicoesJson(bruto, analisador.getText());

                for (Patch edicaoPontual : diff(analisador.getText(), valor)) {
                    String valorEscapado = Catalog.JSON.writeValueAsString(edicaoPontual.replacement());
                    edicoesPontuais.add(new Patch(inicio + 1 + deslocamentos[edicaoPontual.start()], inicio + 1
                            + deslocamentos[edicaoPontual.end()],
                            valorEscapado.substring(1, valorEscapado.length() - 1)));
                }
            }
        }

        return edicoesPontuais;
    }

    public static String json(String original, JsonNode resolved) throws Exception {
        return apply(original, jsonPatches(original, resolved));
    }

    private static int[] mapearPosicoesJson(String bruto, String decodificado) {
        int[] deslocamentos = new int[decodificado.length() + 1];
        int indiceLiteral = 0, indiceDecodificado = 0;

        while (indiceLiteral < bruto.length()) {
            deslocamentos[indiceDecodificado++] = indiceLiteral;
            if (bruto.charAt(indiceLiteral) == '\\') {
                indiceLiteral += bruto.charAt(indiceLiteral + 1) == 'u' ? 6 : 2;
            } else {
                indiceLiteral++;
            }
        }
        deslocamentos[indiceDecodificado] = bruto.length();
        if (indiceDecodificado != decodificado.length()) {
            throw new IllegalArgumentException("Token JSON sem mapa lexical inequivoco");
        }

        return deslocamentos;
    }

    private record XmlFrame(Element element, int start) {
    }

    public static List<Patch> xmlPatches(String original, Document resolved) throws Exception {
        List<Element> elementos = new ArrayList<>();
        coletarElementos(resolved.getDocumentElement(), elementos);
        int indiceElemento = 0;
        Deque<XmlFrame> pilha = new ArrayDeque<>();
        List<Patch> edicoesPontuais = new ArrayList<>();

        for (int posicao = 0; posicao < original.length();) {
            int inicio = original.indexOf('<', posicao);
            if (inicio < 0) {
                break;
            }
            if (original.startsWith("<!--", inicio)) {
                posicao = localizarTerminador(original, inicio, "-->");
                continue;
            }
            if (original.startsWith("<![CDATA[", inicio)) {
                posicao = localizarTerminador(original, inicio, "]]>");
                continue;
            }
            if (original.startsWith("<?", inicio)) {
                posicao = localizarTerminador(original, inicio, "?>");
                continue;
            }

            int fim = localizarFimDaTag(original, inicio);
            String tag = original.substring(inicio, fim);
            if (tag.startsWith("</")) {
                XmlFrame quadro = pilha.pop();
                boolean folha = true;

                for (Node noFilho = quadro.element().getFirstChild(); noFilho != null; noFilho
                        = noFilho.getNextSibling()) {
                    if (noFilho instanceof Element) {
                        folha = false;
                    }
                }
                if (folha) {
                    gerarEdicoesDaFolha(original, quadro.start(), inicio, quadro.element().getTextContent(),
                            edicoesPontuais);
                }
            } else {
                if (tag.startsWith("<!")) {
                    throw new IllegalArgumentException("Declaracao XML sem politica");
                }
                if (indiceElemento >= elementos.size()) {
                    throw new IllegalArgumentException("Estrutura XML divergente");
                }

                Element no = elementos.get(indiceElemento++);
                if (!tag.matches("(?s).*?/\\s*>")) {
                    pilha.push(new XmlFrame(no, fim));
                } else if (!no.getTextContent().isEmpty()) {
                    throw new IllegalArgumentException("Elemento vazio alterado sem intervalo");
                }
            }
            posicao = fim;
        }
        if (!pilha.isEmpty() || indiceElemento != elementos.size()) {
            throw new IllegalArgumentException("Estrutura XML divergente");
        }

        return edicoesPontuais;
    }

    public static String xml(String original, Document resolved) throws Exception {
        return apply(original, xmlPatches(original, resolved));
    }

    private static void coletarElementos(Element no, List<Element> saida) {
        saida.add(no);
        for (Node noFilho = no.getFirstChild(); noFilho != null; noFilho = noFilho.getNextSibling()) {
            if (noFilho instanceof Element elemento) {
                coletarElementos(elemento, saida);
            }
        }
    }

    private static int localizarTerminador(String texto, int inicio, String terminador) {
        int fim = texto.indexOf(terminador, inicio + 2);
        if (fim < 0) {
            throw new IllegalArgumentException("XML incompleto");
        }

        return fim + terminador.length();
    }

    private static int localizarFimDaTag(String texto, int inicio) {
        char delimitador = 0;
        for (int indice = inicio + 1; indice < texto.length(); indice++) {
            char caractere = texto.charAt(indice);
            if (delimitador != 0) {
                if (caractere == delimitador) {
                    delimitador = 0;
                }
            } else if (caractere == '\'' || caractere == '"') {
                delimitador = caractere;
            } else if (caractere == '>') {
                return indice + 1;
            }
        }
        throw new IllegalArgumentException("Tag XML incompleta");
    }

    private record Decoded(String text, int[] offsets, int base, boolean cdata) {
    }

    private static Decoded decodificarFolha(String original, int inicio, int fim) throws Exception {
        String bruto = original.substring(inicio, fim);
        boolean cdata = bruto.startsWith("<![CDATA[") && bruto.endsWith("]]>")
                && !bruto.substring(9, bruto.length() - 3).contains("]]>");
        if (cdata) {
            String valor = bruto.substring(9, bruto.length() - 3);
            StringBuilder normalizado = new StringBuilder();
            List<Integer> posicoes = new ArrayList<>();

            for (int indice = 0; indice < valor.length(); indice++) {
                posicoes.add(indice);
                char caractere = valor.charAt(indice);
                if (caractere == '\r') {
                    normalizado.append('\n');
                    if (indice + 1 < valor.length() && valor.charAt(indice + 1) == '\n') {
                        indice++;
                    }
                } else {
                    normalizado.append(caractere);
                }
            }
            posicoes.add(valor.length());
            return new Decoded(normalizado.toString(), posicoes.stream().mapToInt(Integer::intValue).toArray(),
                    inicio + 9, true);
        }
        if (bruto.contains("<")) {
            throw new IllegalArgumentException("Folha XML mista exige politica de intervalos");
        }

        StringBuilder valor = new StringBuilder();
        List<Integer> deslocamentos = new ArrayList<>();
        int indice = 0;

        while (indice < bruto.length()) {
            deslocamentos.add(indice);
            char caractere = bruto.charAt(indice);
            if (caractere == '&') {
                int fechamento = bruto.indexOf(';', indice);
                if (fechamento < 0) {
                    throw new IllegalArgumentException("Entidade XML incompleta");
                }

                String entidade = bruto.substring(indice + 1, fechamento);
                String decodificado = switch (entidade) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    default -> {
                        if (!entidade.startsWith("#")) {
                            throw new IllegalArgumentException("Entidade XML desconhecida");
                        }

                        int pontoDeCodigo = entidade.startsWith("#x") ? Integer.parseInt(entidade.substring(2), 16)
                                : Integer.parseInt(entidade.substring(1));
                        yield new String(Character.toChars(pontoDeCodigo));
                    }
                };
                valor.append(decodificado);
                if (decodificado.length() == 2) {
                    deslocamentos.add(indice);
                }
                indice = fechamento + 1;
            } else if (caractere == '\r') {
                valor.append('\n');
                indice += indice + 1 < bruto.length() && bruto.charAt(indice + 1) == '\n' ? 2 : 1;
            } else {
                valor.append(caractere);
                indice++;
            }
        }
        deslocamentos.add(bruto.length());
        return new Decoded(valor.toString(), deslocamentos.stream().mapToInt(Integer::intValue).toArray(), inicio, false);
    }

    private static String escapar(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#13;");
    }

    private static void gerarEdicoesDaFolha(String original, int inicio, int fim, String substituicao,
            List<Patch> edicoesPontuais)
            throws Exception {
        // Do not inspect unchanged mixed leaves: comments and PI stay literal.
        String bruto = original.substring(inicio, fim);
        if (bruto.contains("<") && !(bruto.startsWith("<![CDATA[") && bruto.endsWith("]]>")
                && !bruto.substring(9, bruto.length() - 3).contains("]]>"))) {
            var documento = ExportContracts.parse("<leaf>" + bruto + "</leaf>");
            if (documento.getDocumentElement().getTextContent().equals(substituicao)) {
                return;
            }
            throw new IllegalArgumentException("Folha XML com comentario/PI exige revisao");
        }

        Decoded decodificado = decodificarFolha(original, inicio, fim);
        if (decodificado.text().equals(substituicao)) {
            return;
        }
        if (decodificado.text().stripLeading().startsWith("<")) {
            Document resolvido = ExportContracts.parse(substituicao);
            for (Patch edicaoPontual : xmlPatches(decodificado.text(), resolvido)) {
                edicoesPontuais.add(new Patch(decodificado.base() + decodificado.offsets()[edicaoPontual.start()],
                        decodificado.base() + decodificado.offsets()[edicaoPontual.end()],
                        decodificado.cdata() ? edicaoPontual.replacement() : escapar(edicaoPontual.replacement())));
            }
            return;
        }

        for (Patch edicaoPontual : diff(decodificado.text(), substituicao)) {
            String alterado = edicaoPontual.replacement();
            if (decodificado.cdata() && alterado.contains("]]>")) {
                throw new IllegalArgumentException("Substituicao nao cabe no CDATA original");
            }
            edicoesPontuais.add(new Patch(decodificado.base() + decodificado.offsets()[edicaoPontual.start()],
                    decodificado.base() + decodificado.offsets()[edicaoPontual.end()], decodificado.cdata()
                            ? alterado : escapar(alterado)));
        }
    }
}
