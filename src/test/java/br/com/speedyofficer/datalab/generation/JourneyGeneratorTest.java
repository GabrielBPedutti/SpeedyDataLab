package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.execution.ExecutionEngine;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.model.Model.*;

class JourneyGeneratorTest {

    final Catalog catalog = new Catalog();
    final Generator generator = new Generator(catalog);
    final Validator validator = new Validator(catalog);

    MovementSpec item(String id, String movement, String channel, Map<String, Object> options,
            Map<String, Object> overrides, List<Mutation> mutations) {
        return new MovementSpec(id, movement, channel, "RCF", null, options, overrides, mutations);
    }

    MovementSpec item(String id, String movement) {
        return item(id, movement, movement.equals("EMISSAO") ? "XML" : "BATCH", Map.of(), Map.of(), List.of());
    }

    ScenarioSpec spec(List<MovementSpec> items) {
        return new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 9, 30), false,
                Map.of(), Map.of(), List.of(), items);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> identity(ScenarioBundle b, String id) {
        return (Map<String, Object>) b.resolved().get(id + ".identity");
    }

    @Test
    void repeatedMovementsProduceIndependentStepsAndRenewalChain() {
        var journey = spec(List.of(item("emission", "EMISSAO"), item("end1", "ENDOSSO"), item("end2", "ENDOSSO"),
                item("ren1", "RENOVACAO"), item("end3", "ENDOSSO"), item("ren2", "RENOVACAO"),
                item("cancel", "CANCELAMENTO")));
        var b = generator.generate(journey);
        assertEquals(b, generator.generate(journey));
        assertEquals(8, b.steps().size());
        assertEquals(8, b.artifacts().size());
        assertTrue(validator.validate(b, true).valid());
        String base = identity(b, "emission").get("policyFull").toString(),
                renewed = identity(b, "ren1").get("policyFull").toString(),
                renewedAgain = identity(b, "ren2").get("policyFull").toString();
        assertEquals(base, identity(b, "end1").get("policyFull"));
        assertEquals(base, identity(b, "end2").get("policyFull"));
        assertEquals(base, identity(b, "ren1").get("previousPolicy"));
        assertEquals(renewed, identity(b, "end3").get("policyFull"));
        assertEquals(renewed, identity(b, "ren2").get("previousPolicy"));
        assertEquals(renewedAgain, identity(b, "cancel").get("policyFull"));
        assertEquals("2027-09-30", identity(b, "ren1").get("startDate"));
        assertEquals("2028-09-30", identity(b, "ren2").get("startDate"));
        for (String id : List.of("end1", "end2", "ren1", "end3", "ren2", "cancel")) {
            assertEquals(identity(b, "emission").get("cpf"), identity(b, id).get("cpf"));
        }
        assertEquals("4", identity(b, "end1").get("contractType"));
        assertEquals("15", identity(b, "ren1").get("contractType"));
        assertEquals("12", identity(b, "cancel").get("contractType"));
    }

    @Test
    void scopesBatchFieldsAndMutationsToOneOccurrence() {
        String field = "batch.VOLTA.CT.numeroDeEndossoEmCasoDeEndosso";
        var b = generator.generate(spec(List.of(item("emission", "EMISSAO"),
                item("end1", "ENDOSSO", "BATCH", Map.of(), Map.of(field, "18"),
                        List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"))),
                item("end2", "ENDOSSO", "BATCH", Map.of("endorsementNumber", "22"), Map.of(), List.of()))));
        assertTrue(validator.validate(b, true).valid());
        assertFalse(validator.validate(b, false).valid());
        assertEquals(1, b.artifacts().stream().filter(a -> !a.mutations().isEmpty()).count());
        Artifact first = b.artifacts().stream().filter(a -> a.name().contains("end1-")).findFirst().orElseThrow(),
                second = b.artifacts().stream().filter(a -> a.name().contains("end2-")).findFirst().orElseThrow();
        assertEquals("0000000018", ct(first).substring(474, 484));
        assertEquals("0000000022", ct(second).substring(474, 484));
    }

    String ct(Artifact a) {
        return Arrays
                .stream(new String(Base64.getDecoder().decode(a.baseContentBase64()), StandardCharsets.UTF_8)
                        .split("\r\n"))
                .filter(l -> l.startsWith("CT"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void fieldOverridesActuallyReachSoapAndCollections() {
        var b = generator.generate(spec(List.of(item("emission", "EMISSAO", "XML", Map.of("installments", 2),
                Map.of("request.PropostaRequest.TipoUsoVeiculo21", "2",
                        "request.PropostaCoberturaRequest.1.ValorSeguradoCobertura50", "12000000",
                        "xml.CNPJCorretorDemais28", TaxDocument.cnpj("123456780001")),
                List.of()))));
        String xml = new String(Base64.getDecoder().decode(b.artifacts().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertTrue(xml.contains("&lt;tipoUsoVeiculo21&gt;2&lt;/tipoUsoVeiculo21&gt;"));
        assertTrue(xml.contains("12000000"));
        assertTrue(xml.contains("CNPJCorretorDemais28"));
        assertTrue(validator.validate(b, true).valid());
    }

    @Test
    void unknownOrInvalidOverridesFailBeforeMutation() {
        for (var overrides : List.of(Map.<String, Object>of("bogus", "x"),
                Map.<String, Object>of("request.PropostaRequest.TipoUsoVeiculo21", "999"),
                Map.<String, Object>of("request.PropostaRequest.CPFCNPJ10", "12345678901"))) {
            assertThrows(IllegalArgumentException.class, () -> generator
                    .generate(spec(List.of(item("emission", "EMISSAO", "XML", Map.of(), overrides, List.of())))));
        }
    }

    @Test
    void branchIsPartOfPolicyReferenceAndExplicitEarlierSourceIsRespected() {
        var a = item("a", "EMISSAO", "XML", Map.of("branch", "001", "policyNumber", "123456"), Map.of(), List.of());
        var b = item("b", "EMISSAO", "BATCH", Map.of("branch", "007", "policyNumber", "123456"), Map.of(), List.of());
        var renewal = new MovementSpec("renewal", "RENOVACAO", "BATCH", "RCF", "a", Map.of(), Map.of(), List.of());
        var result = generator.generate(spec(List.of(a, b, renewal)));
        assertEquals("04.001.904.123456", identity(result, "renewal").get("previousPolicy"));
        assertTrue(result.steps().get(4).dependsOn().contains("a-02"));
    }

    @Test
    void invalidOrderMissingReferencesAndDuplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec(List.of(item("end", "ENDOSSO")))));
        assertThrows(IllegalArgumentException.class,
                () -> generator.generate(spec(List.of(item("a", "EMISSAO"), item("a", "ENDOSSO")))));
        assertThrows(IllegalArgumentException.class, () -> generator
                .generate(spec(List.of(item("a", "EMISSAO"), item("cancel", "CANCELAMENTO"), item("end", "ENDOSSO")))));
        assertThrows(IllegalArgumentException.class,
                () -> generator.generate(spec(
                        List.of(new MovementSpec("end", "ENDOSSO", "BATCH", "RCF", "a", Map.of(), Map.of(), List.of()),
                                item("a", "EMISSAO")))));
    }

    @Test
    void existingCompletePolicySupportsIsolatedRenewal() {
        var result = generator.generate(spec(List.of(item("renewal", "RENOVACAO", "BATCH",
                Map.of("existingPolicy", "04.007.904.123456"), Map.of(), List.of()))));
        assertEquals("04.007.904.123456", identity(result, "renewal").get("previousPolicy"));
        assertTrue(validator.validate(result, true).valid());
    }

    @Test
    void autoPolicyIdentifiersAreStableUnderReordering() {
        var a = item("a", "EMISSAO");
        var b = item("b", "EMISSAO");
        var first = generator.generate(spec(List.of(a, b)));
        var second = generator.generate(spec(List.of(b, a)));
        assertEquals(identity(first, "a").get("policyFull"), identity(second, "a").get("policyFull"));
    }

    @Test
    void proposalOnlyHasNoDocAndCannotBeUsedAsPolicy() {
        var a = item("a", "EMISSAO", "XML", Map.of("includePolicyReturn", false), Map.of(), List.of());
        assertEquals(1, generator.generate(spec(List.of(a))).artifacts().size());
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec(List.of(a, item("b", "ENDOSSO")))));
    }

    @Test
    void javaEmissionHasDocOnlyForProductsWithContinuity() {
        for (String product : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            var item = new MovementSpec("emit", "EMISSAO", "JSON", "PADRAO", null, Map.of(), Map.of(), List.of());
            var result = generator.generate(
                    new ScenarioSpec(product, "JSON", "PADRAO", null, 1, null, false, null, null, null, List.of(item)));
            assertEquals(product.equals("ACZurich") ? 1 : 2, result.artifacts().size());
            assertTrue(validator.validate(result, true).valid(), product);
        }
    }

    @Test
    void corporateDocumentsAreValidAndRetainedAcrossMovements() {
        var result = generator
                .generate(spec(List.of(item("a", "EMISSAO", "XML", Map.of("personType", "2"), Map.of(), List.of()),
                        item("b", "ENDOSSO"))));
        String cnpj = identity(result, "a").get("cpf").toString();
        assertTrue(TaxDocument.validCnpj(cnpj));
        assertEquals(cnpj, identity(result, "b").get("cpf"));
    }

    @Test
    void missingPrerequisiteMutationChangesJourneyWithoutRepairingBytes() {
        var a = item("a", "EMISSAO", "XML", Map.of(), Map.of(),
                List.of(new Mutation("PREREQUISITE_MISSING", null, null, Map.of(), "REJECT")));
        var result = generator.generate(spec(List.of(a, item("b", "ENDOSSO"))));
        assertEquals(2, result.steps().size());
        assertTrue(result.steps().get(0).dependsOn().contains("a-01"));
        assertEquals(result.artifacts().get(0).sha256(), result.artifacts().get(0).baseSha256());
        assertFalse(validator.validate(result, false).valid());
        assertTrue(validator.validate(result, true).valid());
    }

    @Test
    void outOfRangeCollectionOverrideCannotBeSilentlyIgnored() {
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec(List.of(item("a", "EMISSAO", "XML",
                Map.of(), Map.of("request.PropostaCoberturaRequest.12.ValorSeguradoCobertura50", "10"), List.of())))));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec(List.of(item("a", "EMISSAO", "BATCH",
                Map.of(), Map.of("batch.VOLTA.CT.numeroDoCalculo[2]", "X"), List.of())))));
    }

    @Test
    void requestIdentifierOverridesArePropagatedToReturnAndLaterMovements() {
        String cpf = new Synthetic(99).cpf("other");
        var result = generator.generate(spec(List.of(
                item("a", "EMISSAO", "XML", Map.of(),
                        Map.of("request.PropostaRequest.NumeroCPFCGC10", cpf,
                                "request.PropostaRequest.NumeroProposta05", "812345678901"),
                        List.of()),
                item("b", "ENDOSSO"))));
        assertEquals(cpf, identity(result, "a").get("cpf"));
        assertEquals(cpf, identity(result, "b").get("cpf"));
        assertEquals("812345678901", identity(result, "b").get("proposal"));
    }

    @Test
    void journeyContractRoundTripsAndFinancialOverridesAreCheckedForSoap() throws Exception {
        var original = spec(List.of(item("a", "EMISSAO"), item("b", "ENDOSSO")));
        assertEquals(original, Catalog.JSON.readValue(Catalog.JSON.writeValueAsBytes(original), ScenarioSpec.class));
        var invalid = generator.generate(spec(List.of(item("a", "EMISSAO", "XML", Map.of(),
                Map.of("request.PropostaRequest.ValorTotalPremio06", "1"), List.of()))));
        assertFalse(validator.validate(invalid, true).valid());
    }

    @Test
    void reductionPreservesJourneyAndRemovesUnrelatedOccurrenceMutation(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var store = new BundleStore(dir);
        try (var campaign = new CampaignEngine(catalog, store,
                new ExecutionEngine(store, dir.resolve("absent.json")))) {
            var base = spec(List.of(item("a", "EMISSAO"),
                    item("b", "ENDOSSO", "BATCH", Map.of(), Map.of(),
                            List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"),
                                    new Mutation("NUL_BYTE", null, null, Map.of(), "REJECT")))));
            var reduced = campaign.reduce(base,
                    candidate -> validator.validate(candidate, false)
                            .checks()
                            .stream()
                            .anyMatch(c -> c.code().equals("EMPTY_LINE")));
            assertEquals(2, reduced.spec().journey().size());
            assertEquals(1, reduced.spec().journey().get(1).mutations().size());
            assertEquals("EMPTY_LINE", reduced.spec().journey().get(1).mutations().get(0).id());
        }
    }
}
