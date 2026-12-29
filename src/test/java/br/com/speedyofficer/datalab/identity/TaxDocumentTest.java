package br.com.speedyofficer.datalab.identity;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class TaxDocumentTest {

    String xml(String valor) {
        return "<xmlEntrada><registro28CoCorretorAssemelhado><CNPJCorretorDemais28>" + valor
                + "</CNPJCorretorDemais28></registro28CoCorretorAssemelhado></xmlEntrada>";
    }

    Sanitizer.Input input(String valor) {
        return new Sanitizer.Input("XML", null, null, "UTF-8",
                Base64.getEncoder().encodeToString(xml(valor).getBytes(StandardCharsets.UTF_8)));
    }

    String document(Sanitizer.Output valor) throws Exception {
        String texto = new String(Base64.getDecoder().decode(valor.contentBase64()), StandardCharsets.UTF_8);
        return texto.substring(texto.indexOf("<CNPJCorretorDemais28>") + "<CNPJCorretorDemais28>".length(),
                texto.indexOf("</CNPJCorretorDemais28>"));
    }

    @Test
    void publishedCheckDigitVectors() {
        assertEquals("52998224725", TaxDocument.gerarCpf("529982247"));
        assertEquals("12345678000195", TaxDocument.cnpj("123456780001"));
        assertEquals("12ABC34501DE35", TaxDocument.cnpj("12ABC34501DE"));
        assertFalse(TaxDocument.validCpf("11111111111"));
        assertFalse(TaxDocument.validCnpj("00000000000000"));
    }

    @Test
    void realNumericCnpjStartingWithZeroIsNeverMistakenForCpf() {
        var interpretado = TaxDocument.parse("CNPJCorretorDemais28", "00.000.000/0001-91");
        assertEquals("CNPJ", interpretado.kind());
        assertEquals("00.000.000/0001-91", interpretado.format("00000000000191"));
    }

    @Test
    void explicitPaddedCpfAndMixedDocumentHaveConsistentIdentity() {
        var documentoInterpretado = TaxDocument.parse("CodigoCPFCondutor26", "00052998224725");
        var documentoComMascara = TaxDocument.parse("NumeroCPFCGC10", "529.982.247-25");
        assertEquals(documentoInterpretado.value(), documentoComMascara.value());
        assertEquals("00052998224725", documentoInterpretado.format(documentoComMascara.value()));
    }

    @Test
    void unsupportedLengthsFailInsteadOfGeneratingRandomDigits() {
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("CPFCondutor", "123456"));
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("NumeroDocumento", "1234567890"));
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("CNPJCorretorDemais28", "52998224725"));
    }

    @Test
    void companyBranchesShareRootAndKeepMasksAndValidDigits() throws Exception {
        var resultado = new Sanitizer(new Catalog()).sanitize(
                new Sanitizer.Request(List.of(input("12.345.678/0001-95"), input("12.345.678/0002-76")), null));
        String primeiro = document(resultado.files().get(0)), segundo = document(resultado.files().get(1));
        assertTrue(primeiro.matches("[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}/0001-[0-9]{2}"));
        assertTrue(segundo.matches("[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}/0002-[0-9]{2}"));
        assertEquals(primeiro.substring(0, 10), segundo.substring(0, 10));
        assertTrue(TaxDocument.validCnpj(primeiro.replaceAll("\\D", "")));
        assertTrue(TaxDocument.validCnpj(segundo.replaceAll("\\D", "")));
    }

    @Test
    void alphanumericCnpjPreservesCharacterClassesAndBranch() throws Exception {
        var resultado = new Sanitizer(new Catalog())
                .sanitize(new Sanitizer.Request(List.of(input("12.ABC.345/01DE-35")), null));
        String proximo = document(resultado.files().get(0));
        assertTrue(proximo.matches("[0-9]{2}\\.[A-Z]{3}\\.[0-9]{3}/01DE-[0-9]{2}"));
        assertTrue(TaxDocument.validCnpj(proximo.replaceAll("[./-]", "")));
        assertNotEquals("12.ABC.345/01DE-35", proximo);
    }

    @Test
    void manyDocumentsRemainValidAndDistinct() throws Exception {
        List<Sanitizer.Input> arquivos = new ArrayList<>();
        for (int indice = 0; indice < 50; indice++) {
            arquivos.add(input(TaxDocument.cnpj(String.format("%08d0001", indice + 1))));
        }

        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(arquivos, null));
        Set<String> vistos = new HashSet<>();

        for (var arquivoSanitizado : resultado.files()) {
            String numeroDocumento = document(arquivoSanitizado);
            assertTrue(TaxDocument.validCnpj(numeroDocumento));
            assertTrue(vistos.add(numeroDocumento));
        }
    }

    @Test
    void ambiguousMixedFieldRequiresExplicitKind() throws Exception {
        String corpo = "{\"NumeroCPFCGC10\":\"00000000000191\"}";
        var arquivo = new Sanitizer.Input("JSON", "PropostaRequest", null, "UTF-8",
                Base64.getEncoder().encodeToString(corpo.getBytes(StandardCharsets.UTF_8)));
        var ferramenta = new Sanitizer(new Catalog());
        assertThrows(IllegalArgumentException.class, () -> ferramenta.sanitize(new Sanitizer.Request(List.of(arquivo),
                null)));
        var resultado = ferramenta.sanitize(new Sanitizer.Request(List.of(arquivo), null, Map.of("NumeroCPFCGC10",
                "CNPJ")));
        String documento = Catalog.JSON.readTree(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()))
                .path("NumeroCPFCGC10")
                .asText();
        assertTrue(TaxDocument.validCnpj(documento));
        assertEquals("0001", documento.substring(8, 12));
    }

    @Test
    void cannotForceCnpjIntoExplicitCpfField() {
        var arquivo = new Sanitizer.Input("JSON", "CotacaoRequest", null, "UTF-8", Base64.getEncoder()
                .encodeToString("{\"CPFCondutor\":\"52998224725\"}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> new Sanitizer(new Catalog())
                .sanitize(new Sanitizer.Request(List.of(arquivo), null, Map.of("CPFCondutor", "CNPJ"))));
    }

    @Test
    void mixedDocumentWithLongZeroPaddingRetainsIdentity() {
        var interpretado = TaxDocument.parse("NumeroCPFCGC10", "00000000052998224725");
        assertEquals("CPF", interpretado.kind());
        assertEquals("52998224725", interpretado.value());
        assertEquals("00000000052998224725", interpretado.format(interpretado.value()));
    }

    @Test
    void invalidDocumentsReportFieldsWithoutValues() {
        String json = "{\"NumeroDocumento\":\"123456\",\"CPFCondutor\":\"98765\"}";
        var arquivo = new Sanitizer.Input("JSON", "CotacaoRequest", null, "UTF-8",
                Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)));
        var erro = assertThrows(IllegalArgumentException.class,
                () -> new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(arquivo), null)));
        assertTrue(erro.getMessage().contains("NumeroDocumento"));
        assertTrue(erro.getMessage().contains("CPFCondutor"));
        assertTrue(erro.getMessage().contains("arquivo 1"));
        assertFalse(erro.getMessage().contains("123456"));
        assertFalse(erro.getMessage().contains("98765"));
    }
}
