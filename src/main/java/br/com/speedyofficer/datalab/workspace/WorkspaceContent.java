package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

final class WorkspaceContent {

    private WorkspaceContent() {
    }

    static String stripBom(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    static String decode(File file) {
        if (file.format().equals("EMPTY")) {
            return "";
        }
        try {
            return Charset.forName(file.encoding())
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Base64.getDecoder().decode(file.contentBase64())))
                    .toString();
        } catch (Exception e) {
            throw error("Encoding invalido no arquivo " + file.id());
        }
    }

    static byte[] encode(File file, String text) {
        if (file.format().equals("EMPTY")) {
            return new byte[0];
        }
        try {
            ByteBuffer buffer = Charset.forName(file.encoding())
                    .newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text));
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        } catch (Exception e) {
            throw error("Caracteres nao representaveis no encoding original");
        }
    }

    static String archive(Map<String, byte[]> files) {
        try {
            var out = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(out)) {
                for (var entry : files.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            String base64 = Base64.getEncoder().encodeToString(out.toByteArray());
            ZipSanitizer.readEntries(base64);
            return base64;
        } catch (IOException e) {
            throw error("Falha ao montar ZIP");
        }
    }

    static LinkedHashMap<String, byte[]> manifestPayloads(Map<String, byte[]> raw, JsonNode manifest) {
        if (!manifest.path("steps").isArray() || !manifest.path("artifacts").isArray()) {
            throw error("Manifesto invalido");
        }
        var artifacts = new HashMap<String, JsonNode>();
        for (JsonNode a : manifest.path("artifacts")) {
            if (artifacts.put(a.path("name").asText(), a) != null) {
                throw error("Artefato repetido no manifesto");
            }
        }
        var output = new LinkedHashMap<String, byte[]>();
        Set<String> steps = new HashSet<>(), used = new HashSet<>();
        for (JsonNode step : manifest.path("steps")) {
            String id = step.path("id").asText();
            if (!steps.add(id)) {
                throw error("Passo repetido");
            }
            for (JsonNode dep : step.path("dependsOn")) {
                if (dep.asText().equals(id) || !steps.contains(dep.asText())) {
                    throw error("Dependencia invalida no manifesto");
                }
            }
            for (JsonNode name : step.path("artifacts")) {
                String key = name.asText();
                JsonNode meta = artifacts.get(key);
                byte[] bytes = raw.get("payloads/" + key), base = raw.get("base/" + key);
                if (meta == null || bytes == null || base == null || !used.add(key)
                        || !Synthetic.hash(bytes).equals(meta.path("sha256").asText())
                        || !Synthetic.hash(base).equals(meta.path("baseSha256").asText())) {
                    throw error("Artefato divergente do manifesto");
                }
                output.put("payloads/" + key, bytes);
            }
        }
        if (used.size() != artifacts.size() || raw.keySet()
                .stream()
                .anyMatch(path -> !Set.of("manifest.json", "validation.json").contains(path) && !used.stream()
                        .anyMatch(name -> path.equals("payloads/" + name) || path.equals("base/" + name)))) {
            throw error("ZIP contem arquivos fora do manifesto");
        }
        return output;
    }

    static List<String> lines(String text) {
        var out = new ArrayList<String>();
        var m = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(text);
        while (m.find()) {
            if (m.start() < text.length()) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    static List<Integer> offsets(String text) {
        var out = new ArrayList<Integer>();
        var m = Pattern.compile("([^\\r\\n]*)(?:\\r\\n|\\r|\\n|$)").matcher(text);
        while (m.find()) {
            if (m.start() < text.length()) {
                out.add(m.start());
            }
        }
        return out;
    }

    static void flatten(Element node, List<Element> out) {
        out.add(node);
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                flatten(e, out);
            }
        }
    }

    static String pad(String value, int width) {
        return "0".repeat(Math.max(0, width - value.length())) + value;
    }

    static IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message);
    }
}
