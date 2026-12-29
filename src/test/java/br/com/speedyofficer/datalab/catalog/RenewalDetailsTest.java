package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RenewalDetailsTest {

    final Catalog catalog = new Catalog();

    static String detail(String seguradora) {
        return "012345678901" + "04.001.904.000001" + " ".repeat(13) + "01" + "12345678909" + " ".repeat(9) + "00010002"
                + seguradora + "0000000001";
    }

    @Test
    void activeHeaderlessRenewalIsDetectedAndSanitizedInPlace() {
        for (String produto : List.of("SA", "ACSA", "ACHDI", "ACAllianz")) {
            String seguradora = produto.equals("ACAllianz") ? "5177" : produto.equals("ACHDI") ? "6572" : "1589",
                    identificador = produto + "-TProcessoRenovacao", origem = detail(seguradora) + "\r\n";
            assertEquals(86, detail(seguradora).length());
            assertTrue(RenewalDetails.matches(identificador, detail(seguradora)));
            var resultado = new Sanitizer(catalog).sanitize(new Sanitizer.Request(
                    List.of(new Sanitizer.Input("BATCH", null, identificador, "UTF-8", base64(origem))), null));
            String obtido = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                    StandardCharsets.UTF_8);
            assertEquals(origem.length(), obtido.length());
            assertEquals(origem.substring(0, 44), obtido.substring(0, 44));
            assertEquals(origem.substring(64), obtido.substring(64));
            assertNotEquals(origem.substring(44, 64), obtido.substring(44, 64));
        }
    }

    @Test
    void automaticRenewalUsesActualTwelveCharacterSentinels() {
        for (String produto : List.of("ACHDI", "ACAllianz")) {
            String identificador = produto + "-TProcessamentoTipado" + (produto.equals("ACHDI") ? "6572" : "5177")
                    + "RenovacaoAutomatica",
                    origem = "000000000000" + " ".repeat(74) + "\r\n"
                            + detail(produto.equals("ACHDI") ? "6572" : "5177") + "\r\n9999999999990000003"
                            + " ".repeat(67) + "\r\n";
            assertTrue(RenewalDetails.envelopeMatches(identificador, origem.lines().toList()));
            var resultado = new Sanitizer(catalog).sanitize(new Sanitizer.Request(
                    List.of(new Sanitizer.Input("BATCH", null, identificador, "UTF-8", base64(origem))), null));
            String obtido = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                    StandardCharsets.UTF_8);
            assertEquals(origem.lines().toList().get(0), obtido.lines().toList().get(0));
            assertEquals(origem.lines().toList().get(2), obtido.lines().toList().get(2));
            assertFalse(obtido.contains("12345678909"));
        }
    }

    static String base64(String valor) {
        return Base64.getEncoder().encodeToString(valor.getBytes(StandardCharsets.UTF_8));
    }
}
