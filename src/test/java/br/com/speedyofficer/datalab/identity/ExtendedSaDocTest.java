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
        var resultado = new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("XML", null, null, "UTF-8",
                                        Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8)))),
                                null));
        assertEquals(xml,
                new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8));
        assertTrue(resultado.report().stream().anyMatch(alteracao -> alteracao.reason().equals("FULLY_MASKED_CARD")));
    }

    @Test
    void bancoDoBrasilUsesTheDelphiWeightsAndPreservesValidationStatus() {
        assertEquals("9", BankAccounts.calcularDigitoBancoDoBrasil("12345678"));
        assertEquals("X", BankAccounts.calcularDigitoBancoDoBrasil("6"));
        var contas = new BankAccounts();
        contas.registrarConta("001", "0123", "12345678", "9");
        String alterado = contas.replace("123456789");
        assertNotEquals("123456789", alterado);
        assertEquals(9, alterado.length());
        assertEquals("9", BankAccounts.calcularDigitoBancoDoBrasil(alterado.substring(0, 8)));
        assertEquals("BANK_ACCOUNT001_DV_STATUS_PRESERVED", contas.reason("123456789"));
    }

    @Test
    void recognizesAndPreservesProvenExtensionsAndLiteralMarker() throws Exception {
        String cabecalho = "HE" + "02092026" + "0000001589" + " ".repeat(47);
        String registroCt = "CT" + " ".repeat(885) + "123456789012";
        String registroIt = "IT" + " ".repeat(896);
        String origem = String.join("\r\n", cabecalho, registroCt, registroIt, "?", "TR" + " ".repeat(22)) + "\r\n";
        var bytes = origem.getBytes(StandardCharsets.UTF_8);
        var auxiliar = new ZipFixture();
        var entrada = auxiliar.tool.inspect(new ZipSanitizer.InspectRequest(auxiliar.zip(Map.of("entrada.txt", bytes))))
                .entries()
                .get(0);
        assertEquals("BATCH", entrada.format());
        assertEquals("SA-TProcessamentoTipado1589Apolice", entrada.layout());
        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(new Sanitizer.Input("BATCH",
                null, entrada.layout(), entrada.encoding(), Base64.getEncoder().encodeToString(bytes))), null));
        assertArrayEquals(bytes, Base64.getDecoder().decode(resultado.files().get(0).contentBase64()));
        assertTrue(resultado.warnings().stream().anyMatch(aviso -> aviso.contains("Linha isolada")));
        assertTrue(resultado.report().stream().anyMatch(alteracao ->
                alteracao.reason().equals("NONEMPTY_FILLER_PRESERVED")));
    }

    @Test
    void doesNotAcceptArbitraryExtraColumnsOrUnknownRecords() {
        Catalog catalogo = new Catalog();
        var layout = catalogo.layout("SA-TProcessamentoTipado1589Apolice");
        com.fasterxml.jackson.databind.JsonNode registroCt = null;

        for (var registroCatalogo : layout.path("registros")) {
            if (registroCatalogo.path("codigo").asText().equals("CT")) {
                registroCt = registroCatalogo;
            }
        }
        assertNotNull(registroCt);
        assertFalse(PositionalVariants.matchesWidth("SA-TProcessamentoTipado1589Apolice", registroCt,
                "CT" + " ".repeat(885) + "ABCDEFGHIJKL"));
        assertFalse(PositionalVariants.literalMarker("SA-TProcessamentoTipado1589Apolice", "? texto"));
        assertFalse(PositionalVariants.literalMarker("ACHDI-TProcessamentoTipado6572Apolice", "?"));
    }
}
