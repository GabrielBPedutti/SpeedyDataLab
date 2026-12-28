package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class Record13LayoutsTest {

    final String proposal = "000123456789";

    String line(String code, int width) {
        return code + proposal + " ".repeat(width - 14);
    }

    String person(String kind) {
        char[] line = line("05", 300).toCharArray();
        line[251] = kind.equals("F") ? '1' : '2';
        return new String(line);
    }

    String field(String source, int start, String value) {
        char[] chars = source.toCharArray();
        value.getChars(0, value.length(), chars, start - 1);
        return new String(chars);
    }

    @Test
    void realSaPfIncludesSocialNameAndPjDoesNotTreatItAsPersonalField() {
        String pf = field(line("13", 300), 176, "José Original");
        var view = Record13Layouts.view("santander-emissao-propostas", "F", pf);
        assertEquals(300, view.path("width").asInt());
        assertTrue(java.util.stream.StreamSupport.stream(view.path("campos").spliterator(), false)
                .anyMatch(f -> f.path("nome").asText().equals("NomeSocial") && f.path("inicio").asInt() == 176
                        && f.path("fim").asInt() == 295));
        assertThrows(IllegalArgumentException.class, () -> Record13Layouts.view("ACSA-TProcesso", "F", pf));
        assertThrows(IllegalArgumentException.class, () -> Record13Layouts.view("santander-emissao-propostas", "J",
                field(line("13", 300), 236, "fora do contrato")));
    }

    @Test
    void ansiSaDetectionAndSanitizationPreserveOriginal300ColumnsAndBytesOutsideEdits() throws Exception {
        var charset = Charset.forName("windows-1252");
        String social = field(line("13", 300), 176, "José Original");
        String source = person("F") + "\r\n" + social + "\r\n" + line("20", 300) + "\r\n";
        byte[] original = source.getBytes(charset);
        var helper = new ZipFixture();
        String archive = helper.zip(Map.of("entrada.txt", original));
        var entry = helper.tool.inspect(new ZipSanitizer.InspectRequest(archive)).entries().get(0);
        assertEquals("BATCH", entry.format());
        assertEquals("santander-emissao-propostas", entry.layout());
        assertEquals("windows-1252", entry.encoding());
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH",
                null, entry.layout(), entry.encoding(), Base64.getEncoder().encodeToString(original))), null));
        var output = result.files().get(0);
        byte[] changed = Base64.getDecoder().decode(output.contentBase64());
        String sanitized = new String(changed, charset);
        assertFalse(sanitized.contains("José Original"));
        assertEquals(3, sanitized.lines().count());
        sanitized.lines().forEach(row -> assertEquals(300, row.length()));
        assertTrue(sanitized.endsWith("\r\n"));
        assertEquals(charset.name(), output.encoding());
        int before = 0, after = 0;
        for (var edit : output.edits()) {
            int start = edit.startByte(), end = edit.endByte();
            assertArrayEquals(Arrays.copyOfRange(original, before, start),
                    Arrays.copyOfRange(changed, after, after + start - before));
            after += start - before + edit.replacementBytes();
            before = end;
        }
        assertArrayEquals(Arrays.copyOfRange(original, before, original.length),
                Arrays.copyOfRange(changed, after, changed.length));
    }

    @Test
    void missingOrConflictingOriginalPersonTypeBlocksInsteadOfGuessing() {
        var types = Record13Layouts.originalTypes(person("F") + "\n" + person("J"));
        assertEquals("UNKNOWN", types.get(proposal));
        assertThrows(IllegalArgumentException.class,
                () -> Record13Layouts.view("santander-emissao-propostas", types.get(proposal), line("13", 300)));
        assertFalse(Record13Layouts.matchesWidth("santander-emissao-propostas", 299));
    }

    @Test
    void catalogExposesRealFieldsAndNeverTheTemporaryResto() {
        var fields = new Catalog().generationFields("SA", "EMISSAO", "BATCH");
        var keys = new HashSet<String>();
        fields.forEach(f -> keys.add(f.path("key").asText()));
        assertFalse(keys.contains("batch.IDA.13.resto"));
        assertTrue(keys.contains("batch.IDA.13.NomeSocial"));
        assertTrue(keys.contains("batch.IDA.13.CPFCNPJSocioCotista"));
    }

    @Test
    void insuredDocumentKindComesFromOriginalProposalInsteadOfPaddedLength() {
        var catalog = new Catalog();
        var record = catalog.layout("santander-emissao-propostas").path("registros");
        int start = 0;
        for (var r : record) {
            if (r.path("codigo").asText().equals("10")) {
                for (var f : r.path("campos")) {
                    if (f.path("nome").asText().equals("numeroDoCPFOuCGC")) {
                        start = f.path("inicio").asInt();
                    }
                }
            }
        }
        assertTrue(start > 0);
        String row = field(line("10", 300), start, "00000000000191");
        var charset = Charset.forName("windows-1252");
        String source = person("J") + "\r\n" + row + "\r\n";
        var result = new Sanitizer(catalog)
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("BATCH", null, "santander-emissao-propostas",
                                        charset.name(), Base64.getEncoder().encodeToString(source.getBytes(charset)))),
                                null));
        String changed = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), charset).lines()
                .skip(1)
                .findFirst()
                .orElseThrow();
        assertFalse(changed.substring(start - 1, start + 13).equals("00000000000191"));
        assertTrue(TaxDocument.validCnpj(changed.substring(start - 1, start + 13)));
    }

    @Test
    void generatorUsesTheSelectedConcretePersonLayout() {
        Catalog catalog = new Catalog();
        Generator generator = new Generator(catalog);
        for (String kind : List.of("1", "2")) {
            String key = kind.equals("1") ? "batch.IDA.13.NomeSocial" : "batch.IDA.13.NomeDoSocioRazaoSocial";
            var item = new Model.MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, Map.of("personType", kind),
                    Map.of(key, "Pessoa Ficticia"), List.of());
            var spec = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1589,
                    java.time.LocalDate.of(2026, 10, 8), false, Map.of(), Map.of(), List.of(), List.of(item));
            var bundle = generator.generate(spec);
            var artifact = bundle.artifacts()
                    .stream()
                    .filter(a -> a.format().equals("BATCH") && a.direction().equals("IDA"))
                    .findFirst()
                    .orElseThrow();
            String text = new String(Base64.getDecoder().decode(artifact.contentBase64()),
                    Charset.forName(artifact.encoding()));
            String row = text.lines().filter(l -> l.startsWith("13")).findFirst().orElseThrow();
            assertEquals(300, row.length());
            assertTrue(row.contains("Pessoa Ficticia"));
            assertTrue(new Validator(catalog).validate(bundle, true).valid());
        }
        var wrongItem = new Model.MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, Map.of("personType", "2"),
                Map.of("batch.IDA.13.NomeSocial", "Pessoa Ficticia"), List.of());
        var wrong = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1589,
                java.time.LocalDate.of(2026, 10, 8), false, Map.of(), Map.of(), List.of(), List.of(wrongItem));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(wrong));
    }
}
