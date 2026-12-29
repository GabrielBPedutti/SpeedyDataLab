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

    private static String montarCabecalho(String seguradora) {
        return "HE" + " ".repeat(8) + seguradora + " ".repeat(47);
    }

    private static String montarRegistroCt(String seguradora) {
        return "CT" + seguradora + " ".repeat(880);
    }

    private static JsonNode obterRegistroCt() {
        for (JsonNode registroCatalogo : new Catalog().layout(HDI).path("registros")) {
            if ("CT".equals(registroCatalogo.path("codigo").asText())) {
                return registroCatalogo;
            }
        }
        throw new AssertionError("CT ausente");
    }

    @Test
    void hdi899RequiresTwelveZerosAndPreservesTail() {
        var registro = obterRegistroCt();
        String prefixo = montarRegistroCt("06572");
        var campos = PositionalVariants.record(HDI, registro, prefixo + "0".repeat(12)).path("campos");
        var trechoFinal = campos.get(campos.size() - 1);
        assertEquals(888, trechoFinal.path("inicio").asInt());
        assertEquals(899, trechoFinal.path("fim").asInt());
        assertEquals("PRESERVE", trechoFinal.path("action").asText());
        assertFalse(PositionalVariants.matchesWidth(HDI, registro, prefixo + "0".repeat(11) + "1"));
        assertTrue(PositionalVariants.matchesWidth(HDI, registro, prefixo + "0".repeat(12) + "123456789012"));
        assertFalse(PositionalVariants.matchesWidth(HDI, registro, prefixo + "0".repeat(12) + "12345678901X"));
    }

    private static boolean correspondeAoLayout(String identificador, String texto) {
        return texto.lines().allMatch(linha -> PositionalVariants.insurerMatches(identificador, linha));
    }

    @Test
    void headerAndCurrentInsurerMustAgree() {
        assertTrue(correspondeAoLayout(HDI, montarCabecalho("0000006572") + "\n" + montarRegistroCt("06572")
                + "\nIT06572"));
        assertTrue(correspondeAoLayout(SA, montarCabecalho("0000001589") + "\nCT01589"));
        assertFalse(correspondeAoLayout(SA, montarCabecalho("0000006572")));
        assertFalse(correspondeAoLayout(HDI, montarCabecalho("0000001589")));
        assertFalse(correspondeAoLayout(HDI, montarCabecalho("0000006572") + "\nCT01589"));
        assertFalse(correspondeAoLayout(SA, montarCabecalho("0000001589") + "\nIT06572"));
        assertTrue(correspondeAoLayout("ACSA-TProcessamentoTipado6572Apolice", montarCabecalho("0000006572")));
    }

    @Test
    void hdiCommissionUsesActiveDelphiFieldsOnly() {
        var registros = new Catalog().layout("ACHDI-TProcessamentoTipado6572Comissao").path("registros");
        for (var registroCatalogo : registros) {
            if ("C4".equals(registroCatalogo.path("codigo").asText())) {
                var campos = registroCatalogo.path("campos");
                var extrato = campos.get(campos.size() - 4);
                assertEquals("numeroDoExtrato", extrato.path("nome").asText());
                assertEquals(117, extrato.path("inicio").asInt());
                assertEquals(137, campos.get(campos.size() - 1).path("fim").asInt());
                return;
            }
        }
        fail("C4 ausente");
    }

    @Test
    void sameWidthCannotSwitchInsurer() throws Exception {
        var auxiliar = new ZipFixture();
        for (String codigo : List.of("06572", "01589")) {
            String texto = montarCabecalho("00000" + codigo) + "\r\n" + montarRegistroCt(codigo) + "0".repeat(12)
                    + "\r\nIT" + codigo
                    + " ".repeat(891) + "\r\nTR" + " ".repeat(22);
            String zip = auxiliar.zip(java.util.Map.of("test.txt", texto.getBytes(StandardCharsets.UTF_8)));
            var entrada = auxiliar.tool.inspect(new ZipSanitizer.InspectRequest(zip)).entries().get(0);
            assertEquals(codigo.equals("06572") ? HDI : SA, entrada.layout());
        }
        assertFalse(correspondeAoLayout("hdi-comissao-1589", montarCabecalho("0000006572")));
        assertTrue(correspondeAoLayout(HDI, montarCabecalho("6572      ")));
    }

    @Test
    void manualSelectionCannotOverrideHeader() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("test.txt"));
            zip.write((montarCabecalho("0000006572") + "\n" + montarRegistroCt("06572")
                    + "0".repeat(12)).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        var requisicao = new ZipSanitizer.Request(Base64.getEncoder().encodeToString(buffer.toByteArray()),
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, SA, false)), null, null, false);
        var erro = assertThrows(IllegalArgumentException.class,
                () -> new ZipSanitizer(new Catalog()).sanitize(requisicao));
        assertTrue(erro.getMessage().contains("SUSEP"));
    }
}
