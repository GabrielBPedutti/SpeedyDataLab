package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PositionalVariantsTest {

    final String layout = "SA-TProcessamentoTipado1589Apolice";
    final JsonNode base = obterRegistro();

    private JsonNode obterRegistro() {
        for (JsonNode registro : new Catalog().layout(layout).path("registros")) {
            if (registro.path("codigo").asText().equals("IT")) {
                return registro;
            }
        }
        throw new AssertionError("IT absent");
    }

    String line(int largura) {
        return "IT" + " ".repeat(largura - 2);
    }

    @Test
    void missingOptionalFipeChangesOnlyFieldView() {
        var variante = PositionalVariants.record(layout, base, line(888));
        assertFalse(variante.path("campos").findValuesAsText("nome").contains("fipe"));
        assertTrue(base.path("campos").findValuesAsText("nome").contains("fipe"));
        assertEquals(base.path("campos").size() - 1, variante.path("campos").size());
    }

    @Test
    void extraWhitespaceGetsExplicitPreservedPolicy() {
        var variante = PositionalVariants.record(layout, base, line(898));
        var preenchimento = variante.path("campos").get(variante.path("campos").size() - 1);
        assertEquals(897, preenchimento.path("inicio").asInt());
        assertEquals(898, preenchimento.path("fim").asInt());
        assertEquals("PRESERVE", preenchimento.path("action").asText());
        assertEquals(base.path("campos").size() + 1, variante.path("campos").size());
    }

    @Test
    void arbitraryWidthsAndNonblankTailReject() {
        for (int largura : new int[] { 887, 889, 895, 897, 899 }) {
            assertFalse(PositionalVariants.matchesWidth(layout, base, line(largura)));
        }
        assertFalse(PositionalVariants.matchesWidth(layout, base, line(896) + " X"));
        assertFalse(PositionalVariants.matchesWidth("ACHDI-TProcessamentoTipado6572Apolice", base, line(888)));
        assertFalse(PositionalVariants.matchesWidth(layout, base, "CT" + " ".repeat(894)));
    }

    @Test
    void standardWidthReturnsIndependentCopy() {
        var variante = PositionalVariants.record(layout, base, line(896));
        assertEquals(base, variante);
        assertNotSame(base, variante);
    }

    @Test
    void hdiEmissionAcceptsOnlyObservedExtensions() {
        String identificador = "ACHDI-TProcessamentoTipado6572Apolice";
        var registros = new Catalog().layout(identificador).path("registros");
        boolean registroCt = false, temRegistroIt = false;

        for (var registro : registros) {
            if ("CT".equals(registro.path("codigo").asText())) {
                registroCt = true;
                String prefixo = "CT" + "0".repeat(885);
                String trechoFinal = "0".repeat(12) + "123456789012";
                var campos = PositionalVariants.record(identificador, registro, prefixo + trechoFinal).path("campos");
                var ultimo = campos.get(campos.size() - 1);
                assertEquals(888, ultimo.path("inicio").asInt());
                assertEquals(911, ultimo.path("fim").asInt());
                assertEquals("PRESERVE", ultimo.path("action").asText());
                assertTrue(PositionalVariants.matchesWidth(identificador, registro, prefixo + trechoFinal.substring(2)));
                assertFalse(PositionalVariants.matchesWidth(identificador, registro, prefixo + "1"
                        + trechoFinal.substring(1)));
                assertFalse(PositionalVariants.matchesWidth(identificador, registro, prefixo
                        + trechoFinal.substring(1) + "X"));
                assertFalse(PositionalVariants.matchesWidth(identificador, registro, prefixo + trechoFinal.substring(1)));
            }
            if ("IT".equals(registro.path("codigo").asText())) {
                temRegistroIt = true;
                assertTrue(PositionalVariants.matchesWidth(identificador, registro, line(896)));
                assertTrue(PositionalVariants.matchesWidth(identificador, registro, line(898)));
                assertFalse(PositionalVariants.matchesWidth(identificador, registro, line(896) + " X"));
                assertFalse(PositionalVariants.matchesWidth(identificador, registro, line(896) + " \t"));
            }
        }
        assertTrue(registroCt && temRegistroIt);
    }
}
