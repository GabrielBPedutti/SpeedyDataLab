package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExportContractsTest {

    Sanitizer.Result sanitize(String texto, String formato, String contrato) {
        return new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input(formato, contrato, null, "UTF-8",
                                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                                null));
    }

    String output(Sanitizer.Result resultado) {
        return new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void partnerDocumentsStayValidAndQuotationReferenceIsPreserved() throws Exception {
        var resultado = sanitize(
                "{\"Autenticacao\":{\"CpfCnpj\":\"52998224725\",\"Senha\":\"segredo-sintetico\"},\"Documento\":{\"NumeroDocumento\":\"123456\",\"Cliente\":{\"CPFCNPJ\":\"52998224725\",\"NomeCliente\":\"Pessoa Sintetica\"}},\"LogWebservice\":[{\"Observacao\":\"30;;;;;1:0,00:0,00\"}]}",
                "JSON", "SA-HDI-Request");
        var json = Catalog.JSON.readTree(output(resultado));
        String cpf = json.path("Documento").path("Cliente").path("CPFCNPJ").asText();
        assertTrue(TaxDocument.validCpf(cpf));
        assertNotEquals("52998224725", cpf);
        assertEquals("52998224725", json.path("Autenticacao").path("CpfCnpj").asText());
        assertEquals("123456", json.path("Documento").path("NumeroDocumento").asText());
        assertEquals("segredo-sintetico", json.path("Autenticacao").path("Senha").asText());
        assertTrue(output(resultado).contains("30;;;;;1:0,00:0,00"));
    }

    @Test
    void unknownFieldsAndDuplicateJsonFailClosed() {
        for (String texto : List.of("{\"Autenticacao\":{\"CampoNovo\":\"segredo\"}}",
                "{\"Autenticacao\":{},\"Autenticacao\":{}}")) {
            assertThrows(IllegalArgumentException.class, () -> sanitize(texto, "JSON", "SA-HDI-Request"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> sanitize("<MULTICALCULO><CampoNovo>segredo</CampoNovo></MULTICALCULO>", "XML",
                        "Speedy-Multicalculo"));
    }

    @Test
    void explicitFreeTextPolicyRemovesEntireContent() {
        assertFalse(output(sanitize("Pessoa Sintetica senha=segredo", "TEXT", null)).contains("segredo"));
    }

    @Test
    void proposalAndQuotationCollectionsHaveIndependentContracts() {
        var contratos = new ExportContracts();
        assertEquals(List.of("SA-HDI-PropostaRequest"),
                contratos.candidates("{\"Documento\":{\"Corretor\":[]}}", "JSON"));
        assertEquals(List.of("SA-HDI-Request"), contratos.candidates("{\"Documento\":{\"Corretor\":{}}}", "JSON"));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize("{\"Documento\":{\"Corretor\":[]}}", "JSON", "SA-HDI-Request"));
    }
}
