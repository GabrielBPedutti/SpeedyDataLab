package br.com.speedyofficer.datalab.identity;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class TaxDocumentTest {

    String xml(String value) {
        return "<xmlEntrada><registro28CoCorretorAssemelhado><CNPJCorretorDemais28>" + value
                + "</CNPJCorretorDemais28></registro28CoCorretorAssemelhado></xmlEntrada>";
    }

    Sanitizer.Input input(String value) {
        return new Sanitizer.Input("XML", null, null, "UTF-8",
                Base64.getEncoder().encodeToString(xml(value).getBytes(StandardCharsets.UTF_8)));
    }

    String document(Sanitizer.Output value) throws Exception {
        String text = new String(Base64.getDecoder().decode(value.contentBase64()), StandardCharsets.UTF_8);
        return text.substring(text.indexOf("<CNPJCorretorDemais28>") + "<CNPJCorretorDemais28>".length(),
                text.indexOf("</CNPJCorretorDemais28>"));
    }

    @Test
    void publishedCheckDigitVectors() {
        assertEquals("52998224725", TaxDocument.cpf("529982247"));
        assertEquals("12345678000195", TaxDocument.cnpj("123456780001"));
        assertEquals("12ABC34501DE35", TaxDocument.cnpj("12ABC34501DE"));
        assertFalse(TaxDocument.validCpf("11111111111"));
        assertFalse(TaxDocument.validCnpj("00000000000000"));
    }

    @Test
    void realNumericCnpjStartingWithZeroIsNeverMistakenForCpf() {
        var parsed = TaxDocument.parse("CNPJCorretorDemais28", "00.000.000/0001-91");
        assertEquals("CNPJ", parsed.kind());
        assertEquals("00.000.000/0001-91", parsed.format("00000000000191"));
    }

    @Test
    void explicitPaddedCpfAndMixedDocumentHaveConsistentIdentity() {
        var a = TaxDocument.parse("CodigoCPFCondutor26", "00052998224725");
        var b = TaxDocument.parse("NumeroCPFCGC10", "529.982.247-25");
        assertEquals(a.value(), b.value());
        assertEquals("00052998224725", a.format(b.value()));
    }

    @Test
    void unsupportedLengthsFailInsteadOfGeneratingRandomDigits() {
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("CPFCondutor", "123456"));
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("NumeroDocumento", "1234567890"));
        assertThrows(IllegalArgumentException.class, () -> TaxDocument.parse("CNPJCorretorDemais28", "52998224725"));
    }

    @Test
    void companyBranchesShareRootAndKeepMasksAndValidDigits() throws Exception {
        var result = new Sanitizer(new Catalog()).sanitize(
                new Sanitizer.Request(List.of(input("12.345.678/0001-95"), input("12.345.678/0002-76")), null));
        String first = document(result.files().get(0)), second = document(result.files().get(1));
        assertTrue(first.matches("[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}/0001-[0-9]{2}"));
        assertTrue(second.matches("[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}/0002-[0-9]{2}"));
        assertEquals(first.substring(0, 10), second.substring(0, 10));
        assertTrue(TaxDocument.validCnpj(first.replaceAll("\\D", "")));
        assertTrue(TaxDocument.validCnpj(second.replaceAll("\\D", "")));
    }

    @Test
    void alphanumericCnpjPreservesCharacterClassesAndBranch() throws Exception {
        var result = new Sanitizer(new Catalog())
                .sanitize(new Sanitizer.Request(List.of(input("12.ABC.345/01DE-35")), null));
        String next = document(result.files().get(0));
        assertTrue(next.matches("[0-9]{2}\\.[A-Z]{3}\\.[0-9]{3}/01DE-[0-9]{2}"));
        assertTrue(TaxDocument.validCnpj(next.replaceAll("[./-]", "")));
        assertNotEquals("12.ABC.345/01DE-35", next);
    }

    @Test
    void manyDocumentsRemainValidAndDistinct() throws Exception {
        List<Sanitizer.Input> files = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            files.add(input(TaxDocument.cnpj(String.format("%08d0001", i + 1))));
        }
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(files, null));
        Set<String> seen = new HashSet<>();
        for (var f : result.files()) {
            String n = document(f);
            assertTrue(TaxDocument.validCnpj(n));
            assertTrue(seen.add(n));
        }
    }

    @Test
    void ambiguousMixedFieldRequiresExplicitKind() throws Exception {
        String body = "{\"NumeroCPFCGC10\":\"00000000000191\"}";
        var file = new Sanitizer.Input("JSON", "PropostaRequest", null, "UTF-8",
                Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8)));
        var tool = new Sanitizer(new Catalog());
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(List.of(file), null)));
        var result = tool.sanitize(new Sanitizer.Request(List.of(file), null, Map.of("NumeroCPFCGC10", "CNPJ")));
        String doc = Catalog.JSON.readTree(Base64.getDecoder().decode(result.files().get(0).contentBase64()))
                .path("NumeroCPFCGC10")
                .asText();
        assertTrue(TaxDocument.validCnpj(doc));
        assertEquals("0001", doc.substring(8, 12));
    }

    @Test
    void cannotForceCnpjIntoExplicitCpfField() {
        var file = new Sanitizer.Input("JSON", "CotacaoRequest", null, "UTF-8", Base64.getEncoder()
                .encodeToString("{\"CPFCondutor\":\"52998224725\"}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> new Sanitizer(new Catalog())
                .sanitize(new Sanitizer.Request(List.of(file), null, Map.of("CPFCondutor", "CNPJ"))));
    }

    @Test
    void mixedDocumentWithLongZeroPaddingRetainsIdentity() {
        var parsed = TaxDocument.parse("NumeroCPFCGC10", "00000000052998224725");
        assertEquals("CPF", parsed.kind());
        assertEquals("52998224725", parsed.value());
        assertEquals("00000000052998224725", parsed.format(parsed.value()));
    }

    @Test
    void invalidDocumentsReportFieldsWithoutValues() {
        String json = "{\"NumeroDocumento\":\"123456\",\"CPFCondutor\":\"98765\"}";
        var file = new Sanitizer.Input("JSON", "CotacaoRequest", null, "UTF-8",
                Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)));
        var error = assertThrows(IllegalArgumentException.class,
                () -> new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(file), null)));
        assertTrue(error.getMessage().contains("NumeroDocumento"));
        assertTrue(error.getMessage().contains("CPFCondutor"));
        assertTrue(error.getMessage().contains("arquivo 1"));
        assertFalse(error.getMessage().contains("123456"));
        assertFalse(error.getMessage().contains("98765"));
    }
}
