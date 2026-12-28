package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.FileSanitization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SensitiveRulesTest {

    @TempDir
    Path temp;
    private final Catalog catalog = new Catalog();
    private static final String LAYOUT = "ACHDI-TProcessamentoTipado6572Apolice";
    private static final String JSON_RULE = """
            {"project":"AC","format":"JSON","layout":"CotacaoRequest","field":"NumeroCotacaoAutocompara","action":"DIGITS"}
            """
            .trim();
    private static final String XML_RULE = """
            {"project":"SA","format":"XML","layout":"SOAP-SA","field":"nomeMarcaVeiculo21","action":"NAME"}
            """.trim();
    private static final String BATCH_RULE = """
            {"project":"ACHDI","format":"BATCH","layout":"ACHDI-TProcessamentoTipado6572Apolice","record":"CT","field":"nomeDoConjugeValidoParaVida","start":411,"action":"NAME"}
            """
            .trim();

    private Path write(String... rules) throws Exception {
        Path file = temp.resolve("rules.json");
        Files.writeString(file, "{\"version\":1,\"rules\":[" + String.join(",", rules) + "]}", StandardCharsets.UTF_8);
        return file;
    }

    private Sanitizer.Input input(String format, String contract, String layout, String text) {
        return new Sanitizer.Input(format, contract, layout, "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    private String sanitize(Sanitizer sanitizer, Sanitizer.Input input, List<String> preserve) {
        var result = sanitizer.sanitize(new Sanitizer.Request(List.of(input), preserve));
        return new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    private Sanitizer.Input quotation(String contract) {
        return input("JSON", contract, null, "{\"NumeroCotacaoAutocompara\":\"123456789\"}");
    }

    @Test
    void reloadsAndIsolatesJsonRulesByContract() throws Exception {
        Path file = write();
        var sanitizer = new Sanitizer(catalog, file);
        var quotation = quotation("CotacaoRequest");
        assertTrue(sanitize(sanitizer, quotation, null).contains("123456789"));
        write(JSON_RULE);
        assertFalse(sanitize(sanitizer, quotation, null).contains("123456789"));
        assertTrue(sanitize(sanitizer, quotation("CrivoRequest"), null).contains("123456789"));
        write();
        assertTrue(sanitize(sanitizer, quotation, null).contains("123456789"));
    }

    @Test
    void appliesXmlAndBatchRulesToPreviouslyPreservedFields() throws Exception {
        var sanitizer = new Sanitizer(catalog, write(XML_RULE, BATCH_RULE));
        String xml = "<xmlEntrada><nomeMarcaVeiculo21>MARCA ORIGINAL</nomeMarcaVeiculo21></xmlEntrada>";
        assertFalse(sanitize(sanitizer, input("XML", null, null, xml), null).contains("MARCA ORIGINAL"));

        var record = java.util.stream.StreamSupport
                .stream(catalog.layout(LAYOUT).path("registros").spliterator(), false)
                .filter(r -> r.path("codigo").asText().equals("CT"))
                .findFirst()
                .orElseThrow();
        int width = java.util.stream.StreamSupport.stream(record.path("campos").spliterator(), false)
                .mapToInt(f -> f.path("fim").asInt())
                .max()
                .orElseThrow();
        char[] chars = " ".repeat(width).toCharArray();
        chars[0] = 'C';
        chars[1] = 'T';
        "PESSOA ORIGINAL".getChars(0, 15, chars, 410);
        String batch = new String(chars);
        String result = sanitize(sanitizer, input("BATCH", null, LAYOUT, batch), null);
        assertEquals(batch.length(), result.length());
        assertFalse(result.contains("PESSOA ORIGINAL"));
        assertEquals(batch.substring(0, 410), result.substring(0, 410));
        assertEquals(batch.substring(440), result.substring(440));
    }

    @Test
    void rejectsConflictingManualPreservation() throws Exception {
        var sanitizer = new Sanitizer(catalog, write(JSON_RULE));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(sanitizer, quotation("CotacaoRequest"), List.of("NumeroCotacaoAutocompara")));
    }

    @Test
    void rejectsWrongProjectDuplicateAndInvalidCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, write(BATCH_RULE.replace("\"ACHDI\"", "\"SA\""))));
        assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog, write(JSON_RULE, JSON_RULE)));
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, write(BATCH_RULE.replace(",\"start\":411", ""))));
        assertThrows(IllegalArgumentException.class,
                () -> SensitiveRules.load(catalog, write(BATCH_RULE.replace("\"start\":411", "\"start\":412"))));
        assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog,
                write(JSON_RULE.replace("NumeroCotacaoAutocompara", "numeroCotacaoAutocompara"))));
    }

    @Test
    void rejectsInvalidOrMissingExternalJsonAndFailsClosedOnReload() throws Exception {
        Path file = temp.resolve("rules.json");
        assertThrows(RuntimeException.class, () -> SensitiveRules.load(catalog, file));
        write(JSON_RULE);
        var sanitizer = new Sanitizer(catalog, file);
        Files.writeString(file, "{invalid", StandardCharsets.UTF_8);
        assertThrows(RuntimeException.class, () -> sanitize(sanitizer, quotation("CotacaoRequest"), null));
    }

    @Test
    void newFieldIsExplicitAndProjectSpecific() throws Exception {
        String rule = """
                {"project":"ACAllianz","format":"JSON","layout":"CotacaoRequest","field":"ApelidoSegurado","newField":true,"action":"NAME"}
                """;
        var sanitizer = new Sanitizer(catalog, write(rule));
        var dto = input("JSON", "CotacaoRequest", null, "{\"ApelidoSegurado\":\"EXEMPLO TESTE\"}");
        assertThrows(IllegalArgumentException.class, () -> sanitize(sanitizer, dto, null));
        for (String project : List.of("ACHDI", "ACSA", "ACZurich", "erro")) {
            var other = new Sanitizer.Input("JSON", dto.contract(), null, "UTF-8", dto.contentBase64(), project);
            assertThrows(IllegalArgumentException.class, () -> sanitize(sanitizer, other, null));
        }
        var correct = new Sanitizer.Input("JSON", dto.contract(), null, "UTF-8", dto.contentBase64(), "ACAllianz");
        assertFalse(sanitize(sanitizer, correct, null).contains("EXEMPLO TESTE"));
        var previous = System.getProperty("speedy.sensitiveRules");
        try {
            System.setProperty("speedy.sensitiveRules", temp.resolve("rules.json").toString());
            var service = new FileSanitization(catalog);
            var file = new FileSanitization.Request("sample.json", dto.contentBase64(), null, null, "ACAllianz");
            assertEquals("CotacaoRequest", service.inspect(file).contract());
            var out = service.sanitize(file).files().get(0);
            assertFalse(new String(Base64.getDecoder().decode(out.contentBase64()), StandardCharsets.UTF_8)
                    .contains("EXEMPLO TESTE"));
        } finally {
            if (previous == null) {
                System.clearProperty("speedy.sensitiveRules");
            } else {
                System.setProperty("speedy.sensitiveRules", previous);
            }
        }
    }

    @Test
    void exportProfilesUseExactSchemaAndRefreshDescription() throws Exception {
        var sanitizer = new Sanitizer(catalog, write(
                """
                        {"project":"ACHDI","format":"JSON","layout":"ACHDI-CotacaoRequest","field":"CepPernoite","action":"DIGITS"}
                        """,
                """
                        {"project":"SA","format":"XML","layout":"SA-RetornoProposta","field":"Retorno.Voucher","action":"NAME"}
                        """));
        var json = input("JSON", "ACHDI-CotacaoRequest", null, "{\"CepPernoite\":\"12345678\"}");
        assertFalse(sanitize(sanitizer, json, null).contains("12345678"));
        var xml = input("XML", "SA-RetornoProposta", null, "<Retorno><Voucher>TESTE EXEMPLO</Voucher></Retorno>");
        assertFalse(sanitize(sanitizer, xml, null).contains("TESTE EXEMPLO"));
        var catalogView = (com.fasterxml.jackson.databind.JsonNode) sanitizer.description();
        assertEquals(2, catalogView.at("/sensitiveRules/rules").size());
        assertThrows(IllegalArgumentException.class, () -> sanitizer.sanitize(
                new Sanitizer.Request(List.of(json), null, null, List.of("ACHDI-CotacaoRequest:CepPernoite"))));
        write();
        assertTrue(sanitize(sanitizer, json, null).contains("12345678"));
    }

    @Test
    void cannotWeakenDefaultPoliciesOrSkipUnknownFields() throws Exception {
        for (String invalid : List.of(JSON_RULE.replace("DIGITS", "PRESERVE"), JSON_RULE.replace("DIGITS", "INVALID"),
                BATCH_RULE.replace("NAME", "DIGITS"),
                JSON_RULE.replace("\"action\":", "\"action\":\"NAME\",\"action\":"))) {
            assertThrows(IllegalArgumentException.class, () -> SensitiveRules.load(catalog, write(invalid)));
        }
        var sanitizer = new Sanitizer(catalog, write(JSON_RULE));
        assertThrows(IllegalArgumentException.class, () -> sanitize(sanitizer,
                input("JSON", "CotacaoRequest", null, "{\"CampoSemContrato\":\"teste\"}"), null));
        write(JSON_RULE.replace("DIGITS", "REVIEW"));
        assertThrows(IllegalArgumentException.class, () -> sanitize(sanitizer, quotation("CotacaoRequest"), null));
    }

    @Test
    void batchRuleTargetsOnlyOneExactRangeAndLayout() throws Exception {
        String rule = """
                {"project":"ACHDI","format":"BATCH","layout":"ACHDI-TProcessamentoTipado6572Apolice","record":"IT","field":"cepDoLocalDeTrafego","start":72,"action":"DIGITS"}
                """;
        var sanitizer = new Sanitizer(catalog, write(rule));
        String it = "IT06572" + " ".repeat(64) + "12345678" + " ".repeat(819) + "\r\n";
        String changed = sanitize(sanitizer, input("BATCH", null, LAYOUT, it), null);
        assertNotEquals(it.substring(71, 79), changed.substring(71, 79));
        assertEquals(it.substring(0, 71), changed.substring(0, 71));
        assertEquals(it.substring(79), changed.substring(79));
        String sa = it.replace("06572", "01589");
        assertEquals(sa, sanitize(sanitizer, input("BATCH", null, "SA-TProcessamentoTipado1589Apolice", sa), null));
    }

    @Test
    void knownJsonFieldIsIsolatedByProject() throws Exception {
        var sanitizer = new Sanitizer(catalog, write(JSON_RULE.replace("\"AC\"", "\"ACHDI\"")));
        var q = quotation("CotacaoRequest");
        assertThrows(IllegalArgumentException.class, () -> sanitize(sanitizer, q, null));
        var hdi = new Sanitizer.Input("JSON", q.contract(), null, q.encoding(), q.contentBase64(), "ACHDI");
        var acsa = new Sanitizer.Input("JSON", q.contract(), null, q.encoding(), q.contentBase64(), "ACSA");
        assertFalse(sanitize(sanitizer, hdi, null).contains("123456789"));
        assertTrue(sanitize(sanitizer, acsa, null).contains("123456789"));
    }
}
