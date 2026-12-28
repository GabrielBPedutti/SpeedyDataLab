package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.support.ZipFixture;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class HdiCtInsurerValidationTest {

    private static final String HDI = "ACHDI-TProcessamentoTipado6572Apolice";
    private static final String SA = "SA-TProcessamentoTipado1589Apolice";

    private static String header(String insurer) {
        return "HE" + " ".repeat(8) + insurer + " ".repeat(47);
    }

    private static String ct(String insurer) {
        return "CT" + insurer + " ".repeat(880);
    }

    private static JsonNode ctRecord() {
        for (JsonNode r : new Catalog().layout(HDI).path("registros")) {
            if ("CT".equals(r.path("codigo").asText())) {
                return r;
            }
        }
        throw new AssertionError("CT ausente");
    }

    @Test
    void hdi899RequiresTwelveZerosAndPreservesTail() {
        var record = ctRecord();
        String prefix = ct("06572");
        var fields = PositionalVariants.record(HDI, record, prefix + "0".repeat(12)).path("campos");
        var tail = fields.get(fields.size() - 1);
        assertEquals(888, tail.path("inicio").asInt());
        assertEquals(899, tail.path("fim").asInt());
        assertEquals("PRESERVE", tail.path("action").asText());
        assertFalse(PositionalVariants.matchesWidth(HDI, record, prefix + "0".repeat(11) + "1"));
        assertTrue(PositionalVariants.matchesWidth(HDI, record, prefix + "0".repeat(12) + "123456789012"));
        assertFalse(PositionalVariants.matchesWidth(HDI, record, prefix + "0".repeat(12) + "12345678901X"));
    }

    private static boolean matches(String id, String text) {
        return text.lines().allMatch(line -> PositionalVariants.insurerMatches(id, line));
    }

    @Test
    void headerAndCurrentInsurerMustAgree() {
        assertTrue(matches(HDI, header("0000006572") + "\n" + ct("06572") + "\nIT06572"));
        assertTrue(matches(SA, header("0000001589") + "\nCT01589"));
        assertFalse(matches(SA, header("0000006572")));
        assertFalse(matches(HDI, header("0000001589")));
        assertFalse(matches(HDI, header("0000006572") + "\nCT01589"));
        assertFalse(matches(SA, header("0000001589") + "\nIT06572"));
        assertTrue(matches("ACSA-TProcessamentoTipado6572Apolice", header("0000006572")));
    }

    @Test
    void hdiCommissionUsesActiveDelphiFieldsOnly() {
        var records = new Catalog().layout("ACHDI-TProcessamentoTipado6572Comissao").path("registros");
        for (var r : records) {
            if ("C4".equals(r.path("codigo").asText())) {
                var fields = r.path("campos");
                var extract = fields.get(fields.size() - 4);
                assertEquals("numeroDoExtrato", extract.path("nome").asText());
                assertEquals(117, extract.path("inicio").asInt());
                assertEquals(137, fields.get(fields.size() - 1).path("fim").asInt());
                return;
            }
        }
        fail("C4 ausente");
    }

    @Test
    void sameWidthCannotSwitchInsurer() throws Exception {
        var helper = new ZipFixture();
        for (String code : List.of("06572", "01589")) {
            String text = header("00000" + code) + "\r\n" + ct(code) + "0".repeat(12) + "\r\nIT" + code
                    + " ".repeat(891) + "\r\nTR" + " ".repeat(22);
            String zip = helper.zip(java.util.Map.of("test.txt", text.getBytes(StandardCharsets.UTF_8)));
            var entry = helper.tool.inspect(new ZipSanitizer.InspectRequest(zip)).entries().get(0);
            assertEquals(code.equals("06572") ? HDI : SA, entry.layout());
        }
        assertFalse(matches("hdi-comissao-1589", header("0000006572")));
        assertTrue(matches(HDI, header("6572      ")));
    }

    @Test
    void manualSelectionCannotOverrideHeader() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("test.txt"));
            zip.write((header("0000006572") + "\n" + ct("06572") + "0".repeat(12)).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        var request = new ZipSanitizer.Request(Base64.getEncoder().encodeToString(buffer.toByteArray()),
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, SA, false)), null, null, false);
        var error = assertThrows(IllegalArgumentException.class,
                () -> new ZipSanitizer(new Catalog()).sanitize(request));
        assertTrue(error.getMessage().contains("SUSEP"));
    }
}
