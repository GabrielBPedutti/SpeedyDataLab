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
        int prefix = 0;
        while (prefix < old.length() && prefix < value.length() && old.charAt(prefix) == value.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < old.length() - prefix && suffix < value.length() - prefix
                && old.charAt(old.length() - 1 - suffix) == value.charAt(value.length() - 1 - suffix)) {
            suffix++;
        }
        String a = old.substring(prefix, old.length() - suffix), b = value.substring(prefix, value.length() - suffix);
        List<Patch> out = new ArrayList<>();
        if (a.isEmpty() || b.isEmpty()) {
            return a.equals(b) ? out : List.of(new Patch(prefix, prefix + a.length(), b));
        }
        if ((long) a.length() * b.length() > 2_000_000) {
            throw new IllegalArgumentException("Texto alterado excede limite do planejador de intervalos");
        }
        int[][] lcs = new int[a.length() + 1][b.length() + 1];
        for (int i = a.length() - 1; i >= 0; i--) {
            for (int j = b.length() - 1; j >= 0; j--) {
                lcs[i][j] = a.charAt(i) == b.charAt(j) ? 1 + lcs[i + 1][j + 1] : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        int i = 0, j = 0, start = -1, newStart = -1;
        while (i < a.length() || j < b.length()) {
            if (i < a.length() && j < b.length() && a.charAt(i) == b.charAt(j)) {
                if (start >= 0) {
                    out.add(new Patch(prefix + start, prefix + i, b.substring(newStart, j)));
                    start = -1;
                }
                i++;
                j++;
            } else {
                if (start < 0) {
                    start = i;
                    newStart = j;
                }
                if (j < b.length() && (i == a.length() || lcs[i][j + 1] >= lcs[i + 1][j])) {
                    j++;
                } else {
                    i++;
                }
            }
        }
        if (start >= 0) {
            out.add(new Patch(prefix + start, prefix + i, b.substring(newStart, j)));
        }
        return out;
    }

    public static String apply(String original, List<Patch> patches) {
        List<Patch> ordered = new ArrayList<>(patches);
        ordered.sort(Comparator.comparingInt(Patch::start));
        StringBuilder out = new StringBuilder();
        int offset = 0;
        for (Patch p : ordered) {
            if (p.start() < offset || p.end() < p.start() || p.end() > original.length()) {
                throw new IllegalArgumentException("Intervalos de sanitizacao conflitantes");
            }
            out.append(original, offset, p.start()).append(p.replacement());
            offset = p.end();
        }
        return out.append(original, offset, original.length()).toString();
    }

    public static final class Frame {

        final String path;
        final boolean object;
        int index;
        private String field;

        public Frame(String path, boolean object) {
            this.path = path;
            this.object = object;
        }

        public void setField(String field) {
            this.field = field;
        }

        public String next() {
            return path + "/" + (object ? field.replace("~", "~0").replace("/", "~1") : index++);
        }
    }

    public static List<Patch> jsonPatches(String original, JsonNode resolved) throws Exception {
        int bom = original.startsWith("\uFEFF") ? 1 : 0;
        List<Patch> patches = new ArrayList<>();
        Deque<Frame> stack = new ArrayDeque<>();
        try (JsonParser parser = Catalog.JSON.getFactory().createParser(original.substring(bom))) {
            JsonToken token;
            while ((token = parser.nextToken()) != null) {
                if (token == JsonToken.FIELD_NAME) {
                    stack.peek().setField(parser.currentName());
                    continue;
                }
                if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
                    stack.pop();
                    continue;
                }
                String path = stack.isEmpty() ? "" : stack.peek().next();
                if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                    stack.push(new Frame(path, token == JsonToken.START_OBJECT));
                    continue;
                }
                if (token.isNumeric()) {
                    JsonNode replacement = resolved.at(path);
                    if (replacement.isIntegralNumber() && !replacement.asText().equals(parser.getText())) {
                        int start = bom + (int) parser.currentTokenLocation().getCharOffset();
                        patches.add(new Patch(start, start + parser.getText().length(), replacement.asText()));
                    }
                    continue;
                }
                if (token != JsonToken.VALUE_STRING) {
                    continue;
                }
                String value = resolved.at(path).asText();
                if (value.equals(parser.getText())) {
                    continue;
                }
                int start = bom + (int) parser.currentTokenLocation().getCharOffset(), end = start + 1;
                boolean escaped = false;
                while (end < original.length()) {
                    char c = original.charAt(end++);
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        break;
                    }
                }
                String raw = original.substring(start + 1, end - 1);
                int[] offsets = jsonOffsets(raw, parser.getText());
                for (Patch p : diff(parser.getText(), value)) {
                    String escapedValue = Catalog.JSON.writeValueAsString(p.replacement());
                    patches.add(new Patch(start + 1 + offsets[p.start()], start + 1 + offsets[p.end()],
                            escapedValue.substring(1, escapedValue.length() - 1)));
                }
            }
        }
        return patches;
    }

    public static String json(String original, JsonNode resolved) throws Exception {
        return apply(original, jsonPatches(original, resolved));
    }

    private static int[] jsonOffsets(String raw, String decoded) {
        int[] offsets = new int[decoded.length() + 1];
        int i = 0, j = 0;
        while (i < raw.length()) {
            offsets[j++] = i;
            if (raw.charAt(i) == '\\') {
                i += raw.charAt(i + 1) == 'u' ? 6 : 2;
            } else {
                i++;
            }
        }
        offsets[j] = raw.length();
        if (j != decoded.length()) {
            throw new IllegalArgumentException("Token JSON sem mapa lexical inequivoco");
        }
        return offsets;
    }

    private record XmlFrame(Element element, int start) {
    }

    public static List<Patch> xmlPatches(String original, Document resolved) throws Exception {
        List<Element> elements = new ArrayList<>();
        flatten(resolved.getDocumentElement(), elements);
        int elementIndex = 0;
        Deque<XmlFrame> stack = new ArrayDeque<>();
        List<Patch> patches = new ArrayList<>();
        for (int pos = 0; pos < original.length();) {
            int start = original.indexOf('<', pos);
            if (start < 0) {
                break;
            }
            if (original.startsWith("<!--", start)) {
                pos = terminator(original, start, "-->");
                continue;
            }
            if (original.startsWith("<![CDATA[", start)) {
                pos = terminator(original, start, "]]>");
                continue;
            }
            if (original.startsWith("<?", start)) {
                pos = terminator(original, start, "?>");
                continue;
            }
            int end = tagEnd(original, start);
            String tag = original.substring(start, end);
            if (tag.startsWith("</")) {
                XmlFrame frame = stack.pop();
                boolean leaf = true;
                for (Node n = frame.element().getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element) {
                        leaf = false;
                    }
                }
                if (leaf) {
                    leafPatches(original, frame.start(), start, frame.element().getTextContent(), patches);
                }
            } else {
                if (tag.startsWith("<!")) {
                    throw new IllegalArgumentException("Declaracao XML sem politica");
                }
                if (elementIndex >= elements.size()) {
                    throw new IllegalArgumentException("Estrutura XML divergente");
                }
                Element node = elements.get(elementIndex++);
                if (!tag.matches("(?s).*?/\\s*>")) {
                    stack.push(new XmlFrame(node, end));
                } else if (!node.getTextContent().isEmpty()) {
                    throw new IllegalArgumentException("Elemento vazio alterado sem intervalo");
                }
            }
            pos = end;
        }
        if (!stack.isEmpty() || elementIndex != elements.size()) {
            throw new IllegalArgumentException("Estrutura XML divergente");
        }
        return patches;
    }

    public static String xml(String original, Document resolved) throws Exception {
        return apply(original, xmlPatches(original, resolved));
    }

    private static void flatten(Element node, List<Element> out) {
        out.add(node);
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                flatten(e, out);
            }
        }
    }

    private static int terminator(String text, int start, String ending) {
        int end = text.indexOf(ending, start + 2);
        if (end < 0) {
            throw new IllegalArgumentException("XML incompleto");
        }
        return end + ending.length();
    }

    private static int tagEnd(String text, int start) {
        char quote = 0;
        for (int i = start + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            }
        }
        throw new IllegalArgumentException("Tag XML incompleta");
    }

    private record Decoded(String text, int[] offsets, int base, boolean cdata) {
    }

    private static Decoded decodeLeaf(String original, int start, int end) throws Exception {
        String raw = original.substring(start, end);
        boolean cdata = raw.startsWith("<![CDATA[") && raw.endsWith("]]>")
                && !raw.substring(9, raw.length() - 3).contains("]]>");
        if (cdata) {
            String value = raw.substring(9, raw.length() - 3);
            StringBuilder normalized = new StringBuilder();
            List<Integer> positions = new ArrayList<>();
            for (int i = 0; i < value.length(); i++) {
                positions.add(i);
                char c = value.charAt(i);
                if (c == '\r') {
                    normalized.append('\n');
                    if (i + 1 < value.length() && value.charAt(i + 1) == '\n') {
                        i++;
                    }
                } else {
                    normalized.append(c);
                }
            }
            positions.add(value.length());
            return new Decoded(normalized.toString(), positions.stream().mapToInt(Integer::intValue).toArray(),
                    start + 9, true);
        }
        if (raw.contains("<")) {
            throw new IllegalArgumentException("Folha XML mista exige politica de intervalos");
        }
        StringBuilder value = new StringBuilder();
        List<Integer> offsets = new ArrayList<>();
        int i = 0;
        while (i < raw.length()) {
            offsets.add(i);
            char c = raw.charAt(i);
            if (c == '&') {
                int close = raw.indexOf(';', i);
                if (close < 0) {
                    throw new IllegalArgumentException("Entidade XML incompleta");
                }
                String entity = raw.substring(i + 1, close);
                String decoded = switch (entity) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    default -> {
                        if (!entity.startsWith("#")) {
                            throw new IllegalArgumentException("Entidade XML desconhecida");
                        }
                        int cp = entity.startsWith("#x") ? Integer.parseInt(entity.substring(2), 16)
                                : Integer.parseInt(entity.substring(1));
                        yield new String(Character.toChars(cp));
                    }
                };
                value.append(decoded);
                if (decoded.length() == 2) {
                    offsets.add(i);
                }
                i = close + 1;
            } else if (c == '\r') {
                value.append('\n');
                i += i + 1 < raw.length() && raw.charAt(i + 1) == '\n' ? 2 : 1;
            } else {
                value.append(c);
                i++;
            }
        }
        offsets.add(raw.length());
        return new Decoded(value.toString(), offsets.stream().mapToInt(Integer::intValue).toArray(), start, false);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#13;");
    }

    private static void leafPatches(String original, int start, int end, String replacement, List<Patch> patches)
            throws Exception {
        // Do not inspect unchanged mixed leaves: comments and PI stay literal.
        String raw = original.substring(start, end);
        if (raw.contains("<") && !(raw.startsWith("<![CDATA[") && raw.endsWith("]]>")
                && !raw.substring(9, raw.length() - 3).contains("]]>"))) {
            var doc = ExportContracts.parse("<leaf>" + raw + "</leaf>");
            if (doc.getDocumentElement().getTextContent().equals(replacement)) {
                return;
            }
            throw new IllegalArgumentException("Folha XML com comentario/PI exige revisao");
        }
        Decoded decoded = decodeLeaf(original, start, end);
        if (decoded.text().equals(replacement)) {
            return;
        }
        if (decoded.text().stripLeading().startsWith("<")) {
            Document resolved = ExportContracts.parse(replacement);
            for (Patch p : xmlPatches(decoded.text(), resolved)) {
                patches.add(new Patch(decoded.base() + decoded.offsets()[p.start()],
                        decoded.base() + decoded.offsets()[p.end()],
                        decoded.cdata() ? p.replacement() : escape(p.replacement())));
            }
            return;
        }
        for (Patch p : diff(decoded.text(), replacement)) {
            String changed = p.replacement();
            if (decoded.cdata() && changed.contains("]]>")) {
                throw new IllegalArgumentException("Substituicao nao cabe no CDATA original");
            }
            patches.add(new Patch(decoded.base() + decoded.offsets()[p.start()],
                    decoded.base() + decoded.offsets()[p.end()], decoded.cdata() ? changed : escape(changed)));
        }
    }
}
