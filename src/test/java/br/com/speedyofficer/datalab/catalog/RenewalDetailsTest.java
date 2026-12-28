package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RenewalDetailsTest {

    final Catalog catalog = new Catalog();

    static String detail(String insurer) {
        return "012345678901" + "04.001.904.000001" + " ".repeat(13) + "01" + "12345678909" + " ".repeat(9) + "00010002"
                + insurer + "0000000001";
    }

    @Test
    void activeHeaderlessRenewalIsDetectedAndSanitizedInPlace() {
        for (String product : List.of("SA", "ACSA", "ACHDI", "ACAllianz")) {
            String insurer = product.equals("ACAllianz") ? "5177" : product.equals("ACHDI") ? "6572" : "1589",
                    id = product + "-TProcessoRenovacao", source = detail(insurer) + "\r\n";
            assertEquals(86, detail(insurer).length());
            assertTrue(RenewalDetails.matches(id, detail(insurer)));
            var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(
                    List.of(new Sanitizer.Input("BATCH", null, id, "UTF-8", base64(source))), null));
            String actual = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                    StandardCharsets.UTF_8);
            assertEquals(source.length(), actual.length());
            assertEquals(source.substring(0, 44), actual.substring(0, 44));
            assertEquals(source.substring(64), actual.substring(64));
            assertNotEquals(source.substring(44, 64), actual.substring(44, 64));
        }
    }

    @Test
    void automaticRenewalUsesActualTwelveCharacterSentinels() {
        for (String product : List.of("ACHDI", "ACAllianz")) {
            String id = product + "-TProcessamentoTipado" + (product.equals("ACHDI") ? "6572" : "5177")
                    + "RenovacaoAutomatica",
                    source = "000000000000" + " ".repeat(74) + "\r\n"
                            + detail(product.equals("ACHDI") ? "6572" : "5177") + "\r\n9999999999990000003"
                            + " ".repeat(67) + "\r\n";
            assertTrue(RenewalDetails.envelopeMatches(id, source.lines().toList()));
            var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(
                    List.of(new Sanitizer.Input("BATCH", null, id, "UTF-8", base64(source))), null));
            String actual = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                    StandardCharsets.UTF_8);
            assertEquals(source.lines().toList().get(0), actual.lines().toList().get(0));
            assertEquals(source.lines().toList().get(2), actual.lines().toList().get(2));
            assertFalse(actual.contains("12345678909"));
        }
    }

    static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
