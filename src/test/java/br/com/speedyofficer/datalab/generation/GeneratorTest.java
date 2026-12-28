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

    ScenarioSpec spec(String product, String channel, List<Mutation> mutations) {
        return new ScenarioSpec(product, channel, product.equals("SA") ? "RCF" : "PADRAO", List.of("EMISSAO"), 1589,
                LocalDate.of(2026, 9, 30), false, Map.of("installments", 3), Map.of(), mutations);
    }

    @Test
    void saBatchIsDeterministicAndStructurallyValid() {
        ScenarioBundle a = generator.generate(spec("SA", "BATCH", List.of())),
                b = generator.generate(spec("SA", "BATCH", List.of()));
        assertEquals(a, b);
        var v = validator.validate(a, true);
        assertTrue(v.valid(), v.checks().toString());
        assertFalse(a.resolved().get("name").toString().isBlank());
    }

    @Test
    void automaticCpfHasValidDigits() {
        String n = new Synthetic(1).cpf("insured");
        assertEquals(11, n.length());
        for (int count = 9; count <= 10; count++) {
            int sum = 0;
            for (int i = 0; i < count; i++) {
                sum += (n.charAt(i) - '0') * (count + 1 - i);
            }
            int d = 11 - sum % 11;
            assertEquals(d >= 10 ? 0 : d, n.charAt(count) - '0');
        }
    }

    @Test
    void blankLineMutationPreservesBaseAndIsDetected() {
        ScenarioBundle b = generator
                .generate(spec("SA", "BATCH", List.of(new Mutation("EMPTY_LINE", null, null, Map.of(), "REJECT"))));
        assertTrue(validator.validate(b, true).valid());
        assertFalse(validator.validate(b, false).valid());
        assertNotEquals(b.artifacts().get(0).sha256(), b.artifacts().get(0).baseSha256());
    }

    @Test
    void rawMutationsDoNotReserialize() {
        byte[] base = "{}".getBytes(StandardCharsets.UTF_8);
        byte[] out = new MutationEngine().apply(base, "JSON", StandardCharsets.UTF_8,
                new Mutation("INVALID_UTF8", null, null, Map.of("offset", 1), "REJECT"));
        assertArrayEquals(new byte[] { '{', (byte) 195, '(', '}' }, out);
    }

    @Test
    void zurichNeverCreatesBatch() {
        ScenarioBundle b = generator.generate(spec("ACZurich", "JSON", List.of()));
        assertTrue(b.artifacts().stream().allMatch(a -> a.format().equals("JSON")));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(spec("ACZurich", "BATCH", List.of())));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(
                new ScenarioSpec("ACZurich", "JSON", "PADRAO", List.of("PARCELA"), 1, null, false, null, null, null)));
    }

    @Test
    void jsonFinancialTotalsAndFieldRules() {
        for (String product : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            ScenarioBundle b = generator.generate(spec(product, "JSON", List.of()));
            ValidationResult v = validator.validate(b, true);
            assertTrue(v.valid(), product + ": " + v.checks());
        }
    }

    @Test
    void soapIsWellFormed() {
        var b = generator.generate(spec("SA", "XML", List.of()));
        var v = validator.validate(b, true);
        assertTrue(v.valid(), v.checks().toString());
    }

    @Test
    void overrideIsValidatedBeforeMutation() {
        var b = generator.generate(new ScenarioSpec("ACZurich", "JSON", "PADRAO", List.of("EMISSAO"), 1, null, false,
                null, Map.of("NomeRazaoSocial10", "X".repeat(41)), null));
        assertFalse(validator.validate(b, true).valid());
    }

    @Test
    void seedFieldsDoNotDependOnGenerationOrder() {
        var r = new Synthetic(1);
        String a = r.name("a");
        r.name("b");
        assertEquals(a, r.name("a"));
        assertNotEquals(r.cpf("a"), r.cpf("b"));
    }

    @Test
    void allBatchProductsAndMovementsHaveTheirOwnMainLayouts() {
        for (String product : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movement : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                var b = generator.generate(new ScenarioSpec(product, "BATCH", product.equals("SA") ? "RCF" : "PADRAO",
                        List.of(movement), 1, null, false, null, null, null));
                var v = validator.validate(b, true);
                assertTrue(v.valid(), product + " " + movement + " " + v.checks());
            }
        }
    }

    @Test
    void missingRequiredRecordIsDetected() {
        var base = generator.generate(spec("SA", "BATCH", List.of()));
        var b = generator.generate(spec("SA", "BATCH",
                List.of(new Mutation("RECORD_MISSING", base.artifacts().get(0).name(), "05", Map.of(), "REJECT"))));
        assertTrue(validator.validate(b, false).checks().stream().anyMatch(c -> c.code().equals("RECORD_MISSING")));
    }

    @Test
    void corruptionRunsAfterFieldChanges() {
        var b = generator
                .generate(spec("ACZurich", "JSON", List.of(new Mutation("BOM_MIDDLE", null, null, Map.of(), "REJECT"),
                        new Mutation("FIELD_VALUE", null, "CodigoSeguradora", Map.of("value", "0000"), "REJECT"))));
        for (var a : b.artifacts()) {
            assertEquals("BOM_MIDDLE", a.mutations().get(a.mutations().size() - 1).id());
        }
    }
}
