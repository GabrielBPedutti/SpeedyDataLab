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

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.error;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.pad;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.stripBom;

final class WorkspaceEditor {

    private WorkspaceEditor() {
    }

    static void validate(Slot slot, String value) {
        if (slot.field().width() > 0 && value.length() > slot.field().width()) {
            throw error("Valor excede o tamanho do campo " + slot.field().name());
        }
        if (slot.field().type().equals("number") && !value.isBlank()
                && !value.matches(slot.line() >= 0 ? "[0-9]+" : "-?[0-9]+")) {
            throw error("Valor inteiro invalido");
        }
        if (slot.line() >= 0 && slot.field().type().equals("decimal") && !value.isBlank() && !value.matches("[0-9]+")) {
            throw error("Valor posicional deve manter a escala inteira do arquivo");
        }
        if (slot.field().type().equals("decimal") && slot.line() < 0 && !value.isBlank()) {
            try {
                new BigDecimal(value);
            } catch (Exception e) {
                throw error("Valor numerico invalido");
            }
        }
        if (slot.field().type().equals("boolean") && !Set.of("true", "false").contains(value)) {
            throw error("Valor booleano invalido");
        }
    }

    static String patch(File file, String original, List<Edit> edits, Map<String, Slot> slots) {
        if (edits.isEmpty()) {
            return original;
        }
        try {
            if (file.format().equals("TEXT")) {
                return edits.get(0).value();
            }
            if (file.format().equals("JSON")) {
                JsonNode tree = Catalog.JSON.readTree(stripBom(original));
                Map<String, String> scalars = new HashMap<>();
                for (Edit e : edits) {
                    Slot s = slots.get(e.fieldId());
                    JsonNode parent = tree.at(s.pointer().substring(0, s.pointer().lastIndexOf('/')));
                    String key = s.pointer()
                            .substring(s.pointer().lastIndexOf('/') + 1)
                            .replace("~1", "/")
                            .replace("~0", "~");
                    JsonNode value = s.definition().isNumber() ? Catalog.JSON.readTree(e.value())
                            : s.definition().isBoolean() ? BooleanNode.valueOf(Boolean.parseBoolean(e.value()))
                                    : TextNode.valueOf(e.value());
                    if (value == null) {
                        throw error("Valor JSON vazio");
                    }
                    if (parent.isObject()) {
                        ((ObjectNode) parent).set(key, value);
                    } else {
                        ((ArrayNode) parent).set(Integer.parseInt(key), value);
                    }
                    if (s.definition().isNumber() || s.definition().isBoolean()) {
                        scalars.put(s.pointer(), e.value());
                    }
                }
                var patches = new ArrayList<>(LiteralPatcher.jsonPatches(original, tree));
                var numeric = jsonScalarPatches(original, scalars);
                patches.removeIf(p -> numeric.stream().anyMatch(n -> n.start() == p.start()));
                patches.addAll(numeric);
                return LiteralPatcher.apply(original, patches);
            }
            if (file.format().equals("XML")) {
                String source = original;
                Map<Integer, List<Edit>> innerEdits = new LinkedHashMap<>();
                var direct = new ArrayList<Edit>();
                for (Edit e : edits) {
                    Slot s = slots.get(e.fieldId());
                    if (s.pointer() != null && s.pointer().startsWith("xml:")) {
                        innerEdits.computeIfAbsent(s.xmlIndex(), k -> new ArrayList<>()).add(e);
                    } else {
                        direct.add(e);
                    }
                }
                Document doc = ExportContracts.parse(stripBom(source));
                var elements = new ArrayList<Element>();
                flatten(doc.getDocumentElement(), elements);
                for (var entry : innerEdits.entrySet()) {
                    Element outer = elements.get(entry.getKey());
                    String inner = outer.getTextContent();
                    Map<Integer, String> changes = new LinkedHashMap<>();
                    for (Edit e : entry.getValue()) {
                        changes.put(Integer.parseInt(slots.get(e.fieldId()).pointer().substring(4)), e.value());
                    }
                    outer.setTextContent(editXml(inner, changes));
                }
                source = LiteralPatcher.xml(source, doc);
                Map<Integer, String> changes = new LinkedHashMap<>();
                for (Edit e : direct) {
                    changes.put(slots.get(e.fieldId()).xmlIndex(), e.value());
                }
                return editXml(source, changes);
            }
            if (file.format().equals("BATCH")) {
                var patches = new ArrayList<LiteralPatcher.Patch>();
                List<String> ls = lines(original);
                List<Integer> offsets = offsets(original);
                for (Edit e : edits) {
                    Slot s = slots.get(e.fieldId());
                    int start = s.definition().path("inicio").asInt() - 1, end = s.definition().path("fim").asInt(),
                            bom = ls.get(s.line()).startsWith("\uFEFF") ? 1 : 0;
                    String old = stripBom(ls.get(s.line())).substring(start, end), value = e.value();
                    String padded = value.equals(old.strip()) ? old
                            : s.field().type().equals("number") || s.field().type().equals("decimal")
                                    || s.field().type().equals("date") ? pad(value, end - start)
                                            : value + " ".repeat(end - start - value.length());
                    patches.add(new LiteralPatcher.Patch(offsets.get(s.line()) + bom + start,
                            offsets.get(s.line()) + bom + end, padded));
                }
                return LiteralPatcher.apply(original, patches);
            }
            throw error("Arquivo sem edicao literal");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw error("Nao foi possivel aplicar a edicao literal");
        }
    }

    static String selectLines(File file, String source, List<Part> parts, Set<String> selected) {
        Set<Integer> keep = new HashSet<>(), owned = new HashSet<>();
        for (Part p : parts) {
            owned.addAll(p.lines);
            if (selected.contains(p.id)) {
                keep.addAll(p.lines);
            }
        }
        List<String> ls = lines(source);
        List<Integer> starts = offsets(source);
        // Associate transport wrappers with their own envelope; do not retain headers from other proposals.
        var envelopes = new ArrayList<Integer>();
        for (int i = 0; i < ls.size(); i++) {
            String code = stripBom(ls.get(i));
            if (code.startsWith("HE") || code.startsWith("01") && !RenewalDetails.supports(file.layout())) {
                envelopes.add(i);
            }
        }
        if (envelopes.isEmpty()) {
            envelopes.add(0);
        }
        Set<Integer> retained = new HashSet<>();
        for (int e = 0; e < envelopes.size(); e++) {
            int start = envelopes.get(e), end = e + 1 < envelopes.size() ? envelopes.get(e + 1) : ls.size();
            boolean selectedEnvelope = false;
            for (int i = start; i < end; i++) {
                if (keep.contains(i)) {
                    selectedEnvelope = true;
                    break;
                }
            }
            if (selectedEnvelope) {
                for (int i = start; i < end; i++) {
                    if (!owned.contains(i) || keep.contains(i)) {
                        retained.add(i);
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ls.size(); i++) {
            if (retained.contains(i)) {
                int end = i + 1 < starts.size() ? starts.get(i + 1) : source.length();
                out.append(source, starts.get(i), end);
            }
        }
        String result = out.toString();
        if (source.startsWith("\uFEFF") && !result.startsWith("\uFEFF")) {
            result = "\uFEFF" + result;
        }
        return recount(file, result);
    }

    private static String recount(File file, String source) {
        if (RenewalDetails.supports(file.layout())) {
            return source;
        }
        List<String> ls = lines(source);
        List<Integer> starts = offsets(source);
        var patches = new ArrayList<LiteralPatcher.Patch>();
        int envelopeStart = 0;
        if (RenewalDetails.automatic(file.layout())) {
            for (int i = 0; i < ls.size(); i++) {
                if (stripBom(ls.get(i)).startsWith("999999999999")) {
                    patches.add(new LiteralPatcher.Patch(starts.get(i) + 12, starts.get(i) + 19,
                            pad(String.valueOf(ls.size()), 7)));
                }
            }
            return LiteralPatcher.apply(source, patches);
        }
        for (int i = 0; i < ls.size(); i++) {
            String line = stripBom(ls.get(i));
            if (line.startsWith("HE") || line.startsWith("01")) {
                envelopeStart = i;
            }
            if (line.startsWith("TR") && line.length() >= 12) {
                long count = ls.subList(envelopeStart, i + 1).stream().filter(l -> !l.isBlank()).count();
                patches.add(new LiteralPatcher.Patch(starts.get(i) + 2, starts.get(i) + 12,
                        pad(String.valueOf(count), 10)));
            }
        }
        if (file.layout().endsWith("-TProcesso") || file.layout().endsWith("ParcelaComissao")
                || file.layout().equals("santander-emissao-propostas")) {
            for (int i = 0; i < ls.size(); i++) {
                if (stripBom(ls.get(i)).startsWith("01") && stripBom(ls.get(i)).length() >= 100) {
                    int end = i + 1;
                    while (end < ls.size() && !stripBom(ls.get(end)).startsWith("01")) {
                        end++;
                    }
                    long count = ls.subList(i, end).stream().filter(l -> !l.isBlank()).count();
                    int bom = ls.get(i).startsWith("\uFEFF") ? 1 : 0;
                    patches.add(new LiteralPatcher.Patch(starts.get(i) + bom + 93, starts.get(i) + bom + 100,
                            pad(String.valueOf(count), 7)));
                }
            }
        }
        return LiteralPatcher.apply(source, patches);
    }

    static String selectXmlParts(String source, List<Part> parts, Set<String> selected) {
        Set<Integer> remove = new HashSet<>();
        for (Part p : parts) {
            if (!selected.contains(p.id) && p.id.contains("-produto-")) {
                remove.add(Integer.parseInt(p.id.substring(p.id.lastIndexOf('-') + 1)));
            }
        }
        var matcher = Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>|<\\?.*?\\?>|<[^>]+>").matcher(source);
        var patches = new ArrayList<LiteralPatcher.Patch>();
        Deque<int[]> stack = new ArrayDeque<>();
        int index = 0;
        while (matcher.find()) {
            String tag = matcher.group();
            if (tag.startsWith("<!") || tag.startsWith("<?")) {
                continue;
            }
            if (tag.startsWith("</")) {
                int[] start = stack.pop();
                if (remove.contains(start[0])) {
                    patches.add(new LiteralPatcher.Patch(start[1], matcher.end(), ""));
                }
            } else {
                int current = index++;
                if (tag.matches("(?s).*?/\\s*>")) {
                    if (remove.contains(current)) {
                        patches.add(new LiteralPatcher.Patch(matcher.start(), matcher.end(), ""));
                    }
                } else {
                    stack.push(new int[] { current, matcher.start() });
                }
            }
        }
        return LiteralPatcher.apply(source, patches);
    }

    private static List<String> lines(String text) {
        var out = new ArrayList<String>();
        var m = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(text);
        while (m.find()) {
            if (m.start() < text.length()) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    private static List<Integer> offsets(String text) {
        var out = new ArrayList<Integer>();
        var m = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(text);
        while (m.find()) {
            if (m.start() < text.length()) {
                out.add(m.start());
            }
        }
        return out;
    }

    private static void flatten(Element node, List<Element> out) {
        out.add(node);
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                flatten(e, out);
            }
        }
    }

    private static String editXml(String source, Map<Integer, String> changes) throws Exception {
        if (changes.isEmpty()) {
            return source;
        }
        // Expand only the self-closing leaves that are actually edited, retaining their original attributes.
        var matcher = Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?\\]\\]>|<\\?.*?\\?>|<[^>]+>").matcher(source);
        var expansions = new ArrayList<LiteralPatcher.Patch>();
        int index = 0;
        while (matcher.find()) {
            String tag = matcher.group();
            if (tag.startsWith("</") || tag.startsWith("<!") || tag.startsWith("<?")) {
                continue;
            }
            String value = changes.get(index++);
            if (value != null && !value.isEmpty()) {
                String changed = tag.replaceAll("(\\s[\\w.-]+:nil\\s*=\\s*(['\"]))(?:true|1)(\\2)", "$1false$3");
                if (changed.matches("(?s).*?/\\s*>")) {
                    var name = Pattern.compile("<([^\\s/>]+)").matcher(changed);
                    if (!name.find()) {
                        throw error("Elemento XML invalido");
                    }
                    int slash = changed.lastIndexOf('/');
                    changed = changed.substring(0, slash) + ">" + "</" + name.group(1) + ">";
                }
                if (!changed.equals(tag)) {
                    expansions.add(new LiteralPatcher.Patch(matcher.start(), matcher.end(), changed));
                }
            }
        }
        source = LiteralPatcher.apply(source, expansions);
        Document doc = ExportContracts.parse(stripBom(source));
        var elements = new ArrayList<Element>();
        flatten(doc.getDocumentElement(), elements);
        for (var change : changes.entrySet()) {
            elements.get(change.getKey()).setTextContent(change.getValue());
        }
        return LiteralPatcher.xml(source, doc);
    }

    private static List<LiteralPatcher.Patch> jsonScalarPatches(String source, Map<String, String> changes)
            throws Exception {
        var patches = new ArrayList<LiteralPatcher.Patch>();
        int bom = source.startsWith("\uFEFF") ? 1 : 0;
        Deque<LiteralPatcher.Frame> stack = new ArrayDeque<>();
        try (JsonParser parser = Catalog.JSON.getFactory().createParser(source.substring(bom))) {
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
                    stack.push(new LiteralPatcher.Frame(path, token == JsonToken.START_OBJECT));
                    continue;
                }
                String value = changes.get(path);
                if (value != null && !value.equals(parser.getText())) {
                    int start = bom + (int) parser.currentTokenLocation().getCharOffset();
                    patches.add(new LiteralPatcher.Patch(start, start + parser.getText().length(), value));
                }
            }
        }
        return patches;
    }
}
