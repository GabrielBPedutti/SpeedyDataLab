package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioArchive;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import static org.junit.jupiter.api.Assertions.*;

class MassaLoadParityTest {

    final Catalog catalog = new Catalog();

    ScenarioImport.Result load(String text, String format, String contract) {
        var file = new MassaImporter.FileInput(
                "massa." + (format.equals("XML") ? "xml" : format.equals("BATCH") ? "txt" : "json"),
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        return new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(file), null, "SA", 1589L,
                LocalDate.of(2026, 10, 8), null, false, true, List.of(new ZipSanitizer.Choice(1, format, "UTF-8",
                        format.equals("BATCH") ? null : contract, format.equals("BATCH") ? contract : null, false))));
    }

    @Test
    void everyBatchLayoutAcceptedBySanitizerCanLoadWithoutChangingTheFormat() {
        for (var layout : catalog.layouts()) {
            String id = layout.path("nome").asText();
            StringBuilder fixture = new StringBuilder();
            Map<String, JsonNode> records = new LinkedHashMap<>();
            for (var record : layout.path("registros")) {
                records.put(record.path("codigo").asText(), record);
            }
            for (var record : records.values()) {
                String code = record.path("codigo").asText();
                int width = 0;
                for (var field : record.path("campos")) {
                    width = Math.max(width, field.path("fim").asInt());
                }
                if (code.length() != 2 && !RenewalDetails.supports(id)) {
                    continue;
                }
                String row = code + " ".repeat(width - code.length());
                if (RenewalDetails.supports(id)) {
                    row = "012345678901" + " ".repeat(74);
                }
                if (Record13Layouts.supports(id) && code.equals("05")) {
                    char[] chars = row.toCharArray();
                    "012345678901".getChars(0, 12, chars, 2);
                    chars[251] = '1';
                    row = new String(chars);
                }
                if (Record13Layouts.supports(id) && code.equals("13")) {
                    row = "13" + "012345678901" + " ".repeat(286);
                }
                fixture.append(row).append("\r\n");
            }
            String source = RenewalDetails.automatic(id)
                    ? "000000000000" + " ".repeat(74) + "\r\n" + "012345678901" + " ".repeat(74) + "\r\n"
                            + "9999999999990000003" + " ".repeat(67) + "\r\n"
                    : fixture.toString();
            try {
                new Sanitizer(catalog)
                        .sanitize(
                                new Sanitizer.Request(
                                        List.of(new Sanitizer.Input("BATCH", null, id, "UTF-8",
                                                Base64.getEncoder()
                                                        .encodeToString(source.getBytes(StandardCharsets.UTF_8)))),
                                        null));
            } catch (IllegalArgumentException e) {
                throw new AssertionError(id, e);
            }
            var result = load(source, "BATCH", id);
            assertEquals(1, result.files().size(), id);
            assertEquals(id, result.files().get(0).layout(), id);
            assertEquals("BATCH", result.files().get(0).format(), id);
        }
    }

    @Test
    void everyExportContractAcceptedBySanitizerCanLoadAsSanitizedFiles() throws Exception {
        for (var profile : new ExportContracts().profiles()) {
            String format = profile.path("format").asText(), id = profile.path("id").asText();
            String fixture = format.equals("JSON") ? jsonFixture(profile) : xmlFixture(profile);
            var sanitized = new Sanitizer(catalog)
                    .sanitize(new Sanitizer.Request(
                            List.of(new Sanitizer.Input(format, id, null, "UTF-8",
                                    Base64.getEncoder().encodeToString(fixture.getBytes(StandardCharsets.UTF_8)))),
                            null));
            assertEquals(1, sanitized.files().size(), id);
            var result = load(fixture, format, id);
            assertEquals(1, result.files().size(), id);
            assertEquals(id, result.files().get(0).contract(), id);
            assertEquals("UTF-8", result.files().get(0).encoding(), id);
            if (fixture.contains("Célia")) {
                assertFalse(new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                        StandardCharsets.UTF_8).contains("Célia"), id);
            }
        }
    }

    String jsonFixture(JsonNode profile) {
        ObjectNode root = Catalog.JSON.createObjectNode();
        var fields = profile.path("fields").fields();
        while (fields.hasNext()) {
            var field = fields.next();
            String[] parts = field.getKey().split("\\.");
            ObjectNode current = root;
            for (int i = 0; i < parts.length - 1; i++) {
                String part = parts[i];
                if (part.endsWith("[]")) {
                    String key = part.substring(0, part.length() - 2);
                    ArrayNode array = current.withArray(key);
                    if (array.isEmpty()) {
                        array.addObject();
                    }
                    current = (ObjectNode) array.get(0);
                } else {
                    current = current.withObject(part);
                }
            }
            current.put(parts[parts.length - 1],
                    field.getValue().path("action").asText().equals("NAME") ? "Célia" : "");
        }
        return root.toString();
    }

    String xmlFixture(JsonNode profile) throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        var fields = profile.path("fields").fields();
        while (fields.hasNext()) {
            var field = fields.next();
            Element current = null;
            for (String part : field.getKey().split("\\.")) {
                Element found = null;
                if (current == null) {
                    found = document.getDocumentElement();
                    if (found == null) {
                        found = document.createElement(part);
                        document.appendChild(found);
                    }
                } else {
                    for (Node child = current.getFirstChild(); child != null; child = child.getNextSibling()) {
                        if (child instanceof Element element && element.getTagName().equals(part)) {
                            found = element;
                            break;
                        }
                    }
                    if (found == null) {
                        found = document.createElement(part);
                        current.appendChild(found);
                    }
                }
                current = found;
            }
            current.setTextContent(field.getValue().path("action").asText().equals("NAME") ? "Célia" : "");
        }
        var transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
        var out = new java.io.StringWriter();
        transformer.transform(new javax.xml.transform.dom.DOMSource(document),
                new javax.xml.transform.stream.StreamResult(out));
        return out.toString();
    }

    @Test
    void sanitizeFailureNeverFallsBackToLoadingOriginal() {
        assertThrows(IllegalArgumentException.class,
                () -> load("{\"Documento\":{\"NomeArquivo\":\"Pessoa Original.txt\"}}", "JSON",
                        "SA-HDI-PropostaRequest"));
    }

    @Test
    void loadedFilesKeepOriginalNameAndSanitizerBytesIncludingEncoding() {
        String content = "<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n<xmlEntrada><registro05><nomeSegurado>Célia</nomeSegurado></registro05></xmlEntrada>\r\n";
        byte[] bytes = content.getBytes(java.nio.charset.Charset.forName("windows-1252"));
        var input = new MassaImporter.FileInput("proposta original.xml", Base64.getEncoder().encodeToString(bytes));
        var expected = new MassaImporter(catalog).load(new MassaImporter.Request(List.of(input), null));
        var result = new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(input), null, "SA", 1589L,
                LocalDate.of(2026, 10, 8), null, false, true, null));
        assertEquals("proposta original.xml", result.files().get(0).name());
        assertEquals(expected.files().get(0).encoding(), result.files().get(0).encoding());
        // The sanitizer uses a per-request seed. Structural bytes still stay literal.
        String output = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                java.nio.charset.Charset.forName("windows-1252"));
        assertTrue(output.startsWith("<?xml version=\"1.0\" encoding=\"windows-1252\"?>\r\n"));
        assertTrue(output.endsWith("</xmlEntrada>\r\n"));
        assertFalse(output.contains("Célia"));
    }

    @Test
    void zipUnknownEntriesAreNotSuggestedAndExplicitExclusionLoadsKnownFiles() throws Exception {
        var buffer = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(buffer)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("unknown.json"));
            zip.write("{\"unknown\":true}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("observacao.txt"));
            zip.write("OK 200".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String encoded = Base64.getEncoder().encodeToString(buffer.toByteArray());
        var inventory = new ScenarioArchive(catalog).inspect(new ScenarioArchive.Request(encoded));
        assertFalse(inventory.entries().get(0).suggested());
        assertTrue(inventory.entries().get(1).suggested());
        var result = new ScenarioImport(catalog).load(new ScenarioImport.Request(null, encoded, "SA", 1589L,
                LocalDate.of(2026, 10, 8), List.of(2), true, true, null));
        assertNull(result.spec());
        assertTrue(result.partial());
        assertEquals(List.of(1), result.excludedEntries());
        assertEquals("observacao.txt", result.files().get(0).name());
    }

    @Test
    void contractSelectionUsesOriginalZipIndexAfterExclusion() throws Exception {
        var buffer = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(buffer)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("unknown.json"));
            zip.write("{\"unknown\":true}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("pedido.json"));
            zip.write("{\"Autenticacao\":{\"Origem\":\"\"}}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String encoded = Base64.getEncoder().encodeToString(buffer.toByteArray());
        var choice = new ZipSanitizer.Choice(2, null, null, "SA-HDI-Request", null, false);
        var result = new ScenarioImport(catalog).load(new ScenarioImport.Request(null, encoded, "SA", 1589L,
                LocalDate.of(2026, 10, 8), List.of(2), true, true, List.of(choice)));
        assertEquals("SA-HDI-Request", result.files().get(0).contract());
        assertEquals("pedido.json", result.files().get(0).name());
        assertEquals(List.of(1), result.excludedEntries());
    }

    @Test
    void observationsAndEmptyFilesLoadWithoutInventingAnEmission() {
        for (String text : List.of("OK 200", "")) {
            var file = new MassaImporter.FileInput("observacao.txt",
                    Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
            var result = new ScenarioImport(catalog).load(new ScenarioImport.Request(List.of(file), null, "SA", 1589L,
                    LocalDate.of(2026, 10, 8), null, false, true, null));
            assertNull(result.spec());
            assertEquals(1, result.files().size());
        }
    }
}
