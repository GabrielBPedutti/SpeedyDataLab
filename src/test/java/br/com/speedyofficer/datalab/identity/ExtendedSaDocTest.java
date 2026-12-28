package br.com.speedyofficer.datalab.identity;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtendedSaDocTest {

    @Test
    void fullyMaskedCardIsNotTreatedAsMalformedPan() {
        String xml = "<xmlEntrada><numeroDoCartaoDeCredito>XXXXXXX</numeroDoCartaoDeCredito></xmlEntrada>";
        var result = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", null, null, "UTF-8",
                                        Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertEquals(xml,
                new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8));
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("FULLY_MASKED_CARD")));
    }

    @Test
    void bancoDoBrasilUsesTheDelphiWeightsAndPreservesValidationStatus() {
        assertEquals("9", BankAccounts.dv001("12345678"));
        assertEquals("X", BankAccounts.dv001("6"));
        var accounts = new BankAccounts();
        accounts.register("001", "0123", "12345678", "9");
        String changed = accounts.replace("123456789");
        assertNotEquals("123456789", changed);
        assertEquals(9, changed.length());
        assertEquals("9", BankAccounts.dv001(changed.substring(0, 8)));
        assertEquals("BANK_ACCOUNT001_DV_STATUS_PRESERVED", accounts.reason("123456789"));
    }

    @Test
    void recognizesAndPreservesProvenExtensionsAndLiteralMarker() throws Exception {
        String header = "HE" + "02092026" + "0000001589" + " ".repeat(47);
        String ct = "CT" + " ".repeat(885) + "123456789012";
        String it = "IT" + " ".repeat(896);
        String source = String.join("\r\n", header, ct, it, "?", "TR" + " ".repeat(22)) + "\r\n";
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var helper = new ZipFixture();
        var entry = helper.tool.inspect(new ZipSanitizer.InspectRequest(helper.zip(Map.of("entrada.txt", bytes))))
                .entries()
                .get(0);
        assertEquals("BATCH", entry.format());
        assertEquals("SA-TProcessamentoTipado1589Apolice", entry.layout());
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH",
                null, entry.layout(), entry.encoding(), Base64.getEncoder().encodeToString(bytes))), null));
        assertArrayEquals(bytes, Base64.getDecoder().decode(result.files().get(0).contentBase64()));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Linha isolada")));
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("NONEMPTY_FILLER_PRESERVED")));
    }

    @Test
    void doesNotAcceptArbitraryExtraColumnsOrUnknownRecords() {
        Catalog catalog = new Catalog();
        var layout = catalog.layout("SA-TProcessamentoTipado1589Apolice");
        com.fasterxml.jackson.databind.JsonNode ct = null;
        for (var r : layout.path("registros")) {
            if (r.path("codigo").asText().equals("CT")) {
                ct = r;
            }
        }
        assertNotNull(ct);
        assertFalse(PositionalVariants.matchesWidth("SA-TProcessamentoTipado1589Apolice", ct,
                "CT" + " ".repeat(885) + "ABCDEFGHIJKL"));
        assertFalse(PositionalVariants.literalMarker("SA-TProcessamentoTipado1589Apolice", "? texto"));
        assertFalse(PositionalVariants.literalMarker("ACHDI-TProcessamentoTipado6572Apolice", "?"));
    }
}
