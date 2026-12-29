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

    MovementSpec item(String identificador, String movimento, String canal, Map<String, Object> opcoes,
            Map<String, Object> personalizacoes, List<Mutation> mutacoes) {
        return new MovementSpec(identificador, movimento, canal, "RCF", null, opcoes, personalizacoes, mutacoes);
    }

    MovementSpec item(String identificador, String movimento) {
        return item(identificador, movimento, movimento.equals("EMISSAO") ? "XML" : "BATCH", Map.of(), Map.of(),
                List.of());
    }

    ScenarioSpec spec(List<MovementSpec> itens) {
        return new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 9, 30), false,
                Map.of(), Map.of(), List.of(), itens);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> identity(ScenarioBundle pacote, String id) {
        return (Map<String, Object>) pacote.resolved().get(id + ".identity");
    }

    @Test
    void repeatedMovementsProduceIndependentStepsAndRenewalChain() {
        var jornada = spec(List.of(item("emission", "EMISSAO"), item("end1", "ENDOSSO"), item("end2", "ENDOSSO"),
                item("ren1", "RENOVACAO"), item("end3", "ENDOSSO"), item("ren2", "RENOVACAO"),
                item("cancel", "CANCELAMENTO")));
        var pacote = generator.generate(jornada);
        assertEquals(pacote, generator.generate(jornada));
        assertEquals(8, pacote.steps().size());
        assertEquals(8, pacote.artifacts().size());
        assertTrue(validator.validate(pacote, true).valid());
        String base = identity(pacote, "emission").get("policyFull").toString(),
                renovado = identity(pacote, "ren1").get("policyFull").toString(),
                renovadoNovamente = identity(pacote, "ren2").get("policyFull").toString();
        assertEquals(base, identity(pacote, "end1").get("policyFull"));
        assertEquals(base, identity(pacote, "end2").get("policyFull"));
        assertEquals(base, identity(pacote, "ren1").get("previousPolicy"));
        assertEquals(renovado, identity(pacote, "end3").get("policyFull"));
        assertEquals(renovado, identity(pacote, "ren2").get("previousPolicy"));
        assertEquals(renovadoNovamente, identity(pacote, "cancel").get("policyFull"));
        assertEquals("2027-09-30", identity(pacote, "ren1").get("startDate"));
        assertEquals("2028-09-30", identity(pacote, "ren2").get("startDate"));

        for (String identificador : List.of("end1", "end2", "ren1", "end3", "ren2", "cancel")) {
            assertEquals(identity(pacote, "emission").get("cpf"), identity(pacote, identificador).get("cpf"));
        }
        assertEquals("4", identity(pacote, "end1").get("contractType"));
        assertEquals("15", identity(pacote, "ren1").get("contractType"));
        assertEquals("12", identity(pacote, "cancel").get("contractType"));
    }

    @Test
    void scopesBatchFieldsAndMutationsToOneOccurrence() {
        String campo = "batch.VOLTA.CT.numeroDeEndossoEmCasoDeEndosso";
        var pacote = generator.generate(spec(List.of(item("emission", "EMISSAO"),
                item("end1", "ENDOSSO", "BATCH", Map.of(), Map.of(campo, "18"),
                        List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"))),
                item("end2", "ENDOSSO", "BATCH", Map.of("endorsementNumber", "22"), Map.of(), List.of()))));
        assertTrue(validator.validate(pacote, true).valid());
        assertFalse(validator.validate(pacote, false).valid());
        assertEquals(1, pacote.artifacts().stream().filter(artefato -> !artefato.mutations().isEmpty()).count());
        Artifact primeiro = pacote.artifacts().stream().filter(artefato -> artefato.name().contains("end1-"))
                .findFirst().orElseThrow(),
                segundo = pacote.artifacts().stream().filter(artefato -> artefato.name().contains("end2-"))
                        .findFirst().orElseThrow();
        assertEquals("0000000018", ct(primeiro).substring(474, 484));
        assertEquals("0000000022", ct(segundo).substring(474, 484));
    }

    String ct(Artifact artefato) {
        return Arrays
                .stream(new String(Base64.getDecoder().decode(artefato.baseContentBase64()), StandardCharsets.UTF_8)
                        .split("\r\n"))
                .filter(linhaRegistro -> linhaRegistro.startsWith("CT"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void fieldOverridesActuallyReachSoapAndCollections() {
        var pacote = generator.generate(spec(List.of(item("emission", "EMISSAO", "XML", Map.of("installments", 2),
                Map.of("request.PropostaRequest.TipoUsoVeiculo21", "2",
                        "request.PropostaCoberturaRequest.1.ValorSeguradoCobertura50", "12000000",
                        "xml.CNPJCorretorDemais28", TaxDocument.cnpj("123456780001")),
                List.of()))));
        String xml = new String(Base64.getDecoder().decode(pacote.artifacts().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertTrue(xml.contains("&lt;tipoUsoVeiculo21&gt;2&lt;/tipoUsoVeiculo21&gt;"));
        assertTrue(xml.contains("12000000"));
        assertTrue(xml.contains("CNPJCorretorDemais28"));
        assertTrue(validator.validate(pacote, true).valid());
    }

    @Test
    void unknownOrInvalidOverridesFailBeforeMutation() {
        for (var personalizacoes : List.of(Map.<String, Object>of("bogus", "x"),
                Map.<String, Object>of("request.PropostaRequest.TipoUsoVeiculo21", "999"),
                Map.<String, Object>of("request.PropostaRequest.CPFCNPJ10", "12345678901"))) {
            assertThrows(IllegalArgumentException.class, () -> generator
                    .generate(spec(List.of(item("emission", "EMISSAO", "XML", Map.of(), personalizacoes, List.of())))));
        }
    }

    @Test
    void branchIsPartOfPolicyReferenceAndExplicitEarlierSourceIsRespected() {
        var passo = item("a", "EMISSAO", "XML", Map.of("branch", "001", "policyNumber", "123456"), Map.of(), List.of());
        var segundaEmissao = item("b", "EMISSAO", "BATCH", Map.of("branch", "007", "policyNumber", "123456"),
                Map.of(), List.of());
        var renovacao = new MovementSpec("renewal", "RENOVACAO", "BATCH", "RCF", "a", Map.of(), Map.of(), List.of());
        var resultado = generator.generate(spec(List.of(passo, segundaEmissao, renovacao)));
        assertEquals("04.001.904.123456", identity(resultado, "renewal").get("previousPolicy"));
        assertTrue(resultado.steps().get(4).dependsOn().contains("a-02"));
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
        var resultado = generator.generate(spec(List.of(item("renewal", "RENOVACAO", "BATCH",
                Map.of("existingPolicy", "04.007.904.123456"), Map.of(), List.of()))));
        assertEquals("04.007.904.123456", identity(resultado, "renewal").get("previousPolicy"));
        assertTrue(validator.validate(resultado, true).valid());
    }

    @Test
    void autoPolicyIdentifiersAreStableUnderReordering() {
        var passo = item("a", "EMISSAO");
        var segundaEmissao = item("b", "EMISSAO");
        var primeiro = generator.generate(spec(List.of(passo, segundaEmissao)));
        var segundo = generator.generate(spec(List.of(segundaEmissao, passo)));
        assertEquals(identity(primeiro, "a").get("policyFull"), identity(segundo, "a").get("policyFull"));
    }

    @Test
    void proposalOnlyHasNoDocAndCannotBeUsedAsPolicy() {
        var passo = item("a", "EMISSAO", "XML", Map.of("includePolicyReturn", false), Map.of(), List.of());
        assertEquals(1, generator.generate(spec(List.of(passo))).artifacts().size());
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec(List.of(passo, item("b", "ENDOSSO")))));
    }

    @Test
    void javaEmissionHasDocOnlyForProductsWithContinuity() {
        for (String produto : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            var item = new MovementSpec("emit", "EMISSAO", "JSON", "PADRAO", null, Map.of(), Map.of(), List.of());
            var resultado = generator.generate(
                    new ScenarioSpec(produto, "JSON", "PADRAO", null, 1, null, false, null, null, null, List.of(item)));
            assertEquals(produto.equals("ACZurich") ? 1 : 2, resultado.artifacts().size());
            assertTrue(validator.validate(resultado, true).valid(), produto);
        }
    }

    @Test
    void corporateDocumentsAreValidAndRetainedAcrossMovements() {
        var resultado = generator
                .generate(spec(List.of(item("a", "EMISSAO", "XML", Map.of("personType", "2"), Map.of(), List.of()),
                        item("b", "ENDOSSO"))));
        String cnpj = identity(resultado, "a").get("cpf").toString();
        assertTrue(TaxDocument.validCnpj(cnpj));
        assertEquals(cnpj, identity(resultado, "b").get("cpf"));
    }

    @Test
    void missingPrerequisiteMutationChangesJourneyWithoutRepairingBytes() {
        var passo = item("a", "EMISSAO", "XML", Map.of(), Map.of(),
                List.of(new Mutation("PREREQUISITE_MISSING", null, null, Map.of(), "REJECT")));
        var resultado = generator.generate(spec(List.of(passo, item("b", "ENDOSSO"))));
        assertEquals(2, resultado.steps().size());
        assertTrue(resultado.steps().get(0).dependsOn().contains("a-01"));
        assertEquals(resultado.artifacts().get(0).sha256(), resultado.artifacts().get(0).baseSha256());
        assertFalse(validator.validate(resultado, false).valid());
        assertTrue(validator.validate(resultado, true).valid());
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
        var resultado = generator.generate(spec(List.of(
                item("a", "EMISSAO", "XML", Map.of(),
                        Map.of("request.PropostaRequest.NumeroCPFCGC10", cpf,
                                "request.PropostaRequest.NumeroProposta05", "812345678901"),
                        List.of()),
                item("b", "ENDOSSO"))));
        assertEquals(cpf, identity(resultado, "a").get("cpf"));
        assertEquals(cpf, identity(resultado, "b").get("cpf"));
        assertEquals("812345678901", identity(resultado, "b").get("proposal"));
    }

    @Test
    void journeyContractRoundTripsAndFinancialOverridesAreCheckedForSoap() throws Exception {
        var original = spec(List.of(item("a", "EMISSAO"), item("b", "ENDOSSO")));
        assertEquals(original, Catalog.JSON.readValue(Catalog.JSON.writeValueAsBytes(original), ScenarioSpec.class));
        var invalido = generator.generate(spec(List.of(item("a", "EMISSAO", "XML", Map.of(),
                Map.of("request.PropostaRequest.ValorTotalPremio06", "1"), List.of()))));
        assertFalse(validator.validate(invalido, true).valid());
    }

    @Test
    void reductionPreservesJourneyAndRemovesUnrelatedOccurrenceMutation(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path diretorio) {
        var armazenamento = new BundleStore(diretorio);
        try (var campanha = new CampaignEngine(catalog, armazenamento,
                new ExecutionEngine(armazenamento, diretorio.resolve("absent.json")))) {
            var base = spec(List.of(item("a", "EMISSAO"),
                    item("b", "ENDOSSO", "BATCH", Map.of(), Map.of(),
                            List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"),
                                    new Mutation("NUL_BYTE", null, null, Map.of(), "REJECT")))));
            var reduzido = campanha.reduce(base,
                    candidato -> validator.validate(candidato, false)
                            .checks()
                            .stream()
                            .anyMatch(verificacao -> verificacao.code().equals("EMPTY_LINE")));
            assertEquals(2, reduzido.spec().journey().size());
            assertEquals(1, reduzido.spec().journey().get(1).mutations().size());
            assertEquals("EMPTY_LINE", reduzido.spec().journey().get(1).mutations().get(0).id());
        }
    }
}
