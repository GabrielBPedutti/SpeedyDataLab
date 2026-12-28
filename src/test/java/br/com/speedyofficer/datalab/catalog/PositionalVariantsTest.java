package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PositionalVariantsTest {

    final String layout = "SA-TProcessamentoTipado1589Apolice";
    final JsonNode base = record();

    private JsonNode record() {
        for (JsonNode record : new Catalog().layout(layout).path("registros")) {
            if (record.path("codigo").asText().equals("IT")) {
                return record;
            }
        }
        throw new AssertionError("IT absent");
    }

    String line(int width) {
        return "IT" + " ".repeat(width - 2);
    }

    @Test
    void missingOptionalFipeChangesOnlyFieldView() {
        var variant = PositionalVariants.record(layout, base, line(888));
        assertFalse(variant.path("campos").findValuesAsText("nome").contains("fipe"));
        assertTrue(base.path("campos").findValuesAsText("nome").contains("fipe"));
        assertEquals(base.path("campos").size() - 1, variant.path("campos").size());
    }

    @Test
    void extraWhitespaceGetsExplicitPreservedPolicy() {
        var variant = PositionalVariants.record(layout, base, line(898));
        var filler = variant.path("campos").get(variant.path("campos").size() - 1);
        assertEquals(897, filler.path("inicio").asInt());
        assertEquals(898, filler.path("fim").asInt());
        assertEquals("PRESERVE", filler.path("action").asText());
        assertEquals(base.path("campos").size() + 1, variant.path("campos").size());
    }

    @Test
    void arbitraryWidthsAndNonblankTailReject() {
        for (int width : new int[] { 887, 889, 895, 897, 899 }) {
            assertFalse(PositionalVariants.matchesWidth(layout, base, line(width)));
        }
        assertFalse(PositionalVariants.matchesWidth(layout, base, line(896) + " X"));
        assertFalse(PositionalVariants.matchesWidth("ACHDI-TProcessamentoTipado6572Apolice", base, line(888)));
        assertFalse(PositionalVariants.matchesWidth(layout, base, "CT" + " ".repeat(894)));
    }

    @Test
    void standardWidthReturnsIndependentCopy() {
        var variant = PositionalVariants.record(layout, base, line(896));
        assertEquals(base, variant);
        assertNotSame(base, variant);
    }

    @Test
    void hdiEmissionAcceptsOnlyObservedExtensions() {
        String id = "ACHDI-TProcessamentoTipado6572Apolice";
        var records = new Catalog().layout(id).path("registros");
        boolean ct = false, it = false;
        for (var record : records) {
            if ("CT".equals(record.path("codigo").asText())) {
                ct = true;
                String prefix = "CT" + "0".repeat(885);
                String tail = "0".repeat(12) + "123456789012";
                var fields = PositionalVariants.record(id, record, prefix + tail).path("campos");
                var last = fields.get(fields.size() - 1);
                assertEquals(888, last.path("inicio").asInt());
                assertEquals(911, last.path("fim").asInt());
                assertEquals("PRESERVE", last.path("action").asText());
                assertTrue(PositionalVariants.matchesWidth(id, record, prefix + tail.substring(2)));
                assertFalse(PositionalVariants.matchesWidth(id, record, prefix + "1" + tail.substring(1)));
                assertFalse(PositionalVariants.matchesWidth(id, record, prefix + tail.substring(1) + "X"));
                assertFalse(PositionalVariants.matchesWidth(id, record, prefix + tail.substring(1)));
            }
            if ("IT".equals(record.path("codigo").asText())) {
                it = true;
                assertTrue(PositionalVariants.matchesWidth(id, record, line(896)));
                assertTrue(PositionalVariants.matchesWidth(id, record, line(898)));
                assertFalse(PositionalVariants.matchesWidth(id, record, line(896) + " X"));
                assertFalse(PositionalVariants.matchesWidth(id, record, line(896) + " \t"));
            }
        }
        assertTrue(ct && it);
    }
}
