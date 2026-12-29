package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.*;
import java.time.*;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.model.Model.*;

class GeneratorTest {

    Catalog catalog = new Catalog();
    Generator generator = new Generator(catalog);
    Validator validator = new Validator(catalog);

    ScenarioSpec spec(String produto, String canal, List<Mutation> mutacoes) {
        return new ScenarioSpec(produto, canal, produto.equals("SA") ? "RCF" : "PADRAO", List.of("EMISSAO"), 1589,
                LocalDate.of(2026, 9, 30), false, Map.of("installments", 3), Map.of(), mutacoes);
    }

    @Test
    void saBatchIsDeterministicAndStructurallyValid() {
        ScenarioBundle pacote = generator.generate(spec("SA", "BATCH", List.of())),
                segundaGeracao = generator.generate(spec("SA", "BATCH", List.of()));
        assertEquals(pacote, segundaGeracao);
        var validacao = validator.validate(pacote, true);
        assertTrue(validacao.valid(), validacao.checks().toString());
        assertFalse(pacote.resolved().get("name").toString().isBlank());
    }

    @Test
    void automaticCpfHasValidDigits() {
        String cpfGerado = new Synthetic(1).cpf("insured");
        assertEquals(11, cpfGerado.length());

        for (int quantidade = 9; quantidade <= 10; quantidade++) {
            int soma = 0;
            for (int indice = 0; indice < quantidade; indice++) {
                soma += (cpfGerado.charAt(indice) - '0') * (quantidade + 1 - indice);
            }

            int digitoEsperado = 11 - soma % 11;
            assertEquals(digitoEsperado >= 10 ? 0 : digitoEsperado, cpfGerado.charAt(quantidade) - '0');
        }
    }

    @Test
    void blankLineMutationPreservesBaseAndIsDetected() {
        ScenarioBundle pacote = generator
                .generate(spec("SA", "BATCH", List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"))));
        assertTrue(validator.validate(pacote, true).valid());
        assertFalse(validator.validate(pacote, false).valid());
        assertNotEquals(pacote.artifacts().get(0).sha256(), pacote.artifacts().get(0).baseSha256());
    }

    @Test
    void rawMutationsDoNotReserialize() {
        byte[] base = "{}".getBytes(StandardCharsets.UTF_8);
        byte[] bytesDeSaida = new MutationEngine().apply(base, "JSON", StandardCharsets.UTF_8,
                new Mutation("INVALID_UTF8", null, null, Map.of("offset", 1), "REJECT"));
        assertArrayEquals(new byte[] { '{', (byte) 195, '(', '}' }, bytesDeSaida);
    }

    @Test
    void zurichNeverCreatesBatch() {
        ScenarioBundle pacote = generator.generate(spec("ACZurich", "JSON", List.of()));
        assertTrue(pacote.artifacts().stream().allMatch(artefato -> artefato.format().equals("JSON")));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec("ACZurich", "BATCH", List.of())));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(
                new ScenarioSpec("ACZurich", "JSON", "PADRAO", List.of("PARCELA"), 1, null, false, null, null, null)));
    }

    @Test
    void jsonFinancialTotalsAndFieldRules() {
        for (String produto : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            ScenarioBundle pacote = generator.generate(spec(produto, "JSON", List.of()));
            ValidationResult validacao = validator.validate(pacote, true);
            assertTrue(validacao.valid(), produto + ": " + validacao.checks());
        }
    }

    @Test
    void soapIsWellFormed() {
        var pacote = generator.generate(spec("SA", "XML", List.of()));
        var validacao = validator.validate(pacote, true);
        assertTrue(validacao.valid(), validacao.checks().toString());
    }

    @Test
    void overrideIsValidatedBeforeMutation() {
        var pacote = generator.generate(new ScenarioSpec("ACZurich", "JSON", "PADRAO", List.of("EMISSAO"), 1, null, false,
                null, Map.of("NomeRazaoSocial10", "X".repeat(41)), null));
        assertFalse(validator.validate(pacote, true).valid());
    }

    @Test
    void seedFieldsDoNotDependOnGenerationOrder() {
        var dadosSinteticos = new Synthetic(1);
        String primeiroNomeGerado = dadosSinteticos.name("a");
        dadosSinteticos.name("b");
        assertEquals(primeiroNomeGerado, dadosSinteticos.name("a"));
        assertNotEquals(dadosSinteticos.cpf("a"), dadosSinteticos.cpf("b"));
    }

    @Test
    void allBatchProductsAndMovementsHaveTheirOwnMainLayouts() {
        for (String produto : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movimento : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                var pacote = generator.generate(new ScenarioSpec(produto, "BATCH", produto.equals("SA") ? "RCF" : "PADRAO",
                        List.of(movimento), 1, null, false, null, null, null));
                var validacao = validator.validate(pacote, true);
                assertTrue(validacao.valid(), produto + " " + movimento + " " + validacao.checks());
            }
        }
    }

    @Test
    void missingRequiredRecordIsDetected() {
        var base = generator.generate(spec("SA", "BATCH", List.of()));
        var pacote = generator.generate(spec("SA", "BATCH",
                List.of(new Mutation("RECORD_MISSING", base.artifacts().get(0).name(), "05", Map.of(), "REJECT"))));
        assertTrue(validator.validate(pacote, false).checks().stream().anyMatch(verificacao ->
                verificacao.code().equals("RECORD_MISSING")));
    }

    @Test
    void corruptionRunsAfterFieldChanges() {
        var pacote = generator
                .generate(spec("ACZurich", "JSON", List.of(new Mutation("BOM_MIDDLE", null, null, Map.of(), "REJECT"),
                        new Mutation("FIELD_VALUE", null, "CodigoSeguradora", Map.of("value", "0000"), "REJECT"))));
        for (var artefato : pacote.artifacts()) {
            assertEquals("BOM_MIDDLE", artefato.mutations().get(artefato.mutations().size() - 1).id());
        }
    }
}
