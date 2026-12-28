package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import static br.com.speedyofficer.datalab.model.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class SaBatchCompatibilityTest {

    final Catalog catalog = new Catalog();
    final Generator generator = new Generator(catalog);
    final Validator validator = new Validator(catalog);

    @Test
    void docInstallmentsPreserveCentsAcrossIssuanceAndRenewal() {
        for (boolean journey : List.of(false, true)) {
            for (int count : List.of(1, 3, 12)) {
                Map<String, Object> options = Map.of("proposal", "99300007", "installments", count, "premiumCents",
                        100003);
                var movements = List.of("EMISSAO", "RENOVACAO");
                var occurrences = journey
                        ? List.of(new MovementSpec("e", "EMISSAO", "BATCH", "RCF", null, options, Map.of(), List.of()),
                                new MovementSpec("r", "RENOVACAO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()))
                        : List.<MovementSpec>of();
                var spec = new ScenarioSpec("SA", "BATCH", "RCF", movements, 26100104, LocalDate.of(2026, 10, 1), false,
                        journey ? Map.of() : options, Map.of(), List.of(), occurrences);
                var bundle = generator.generate(spec);
                assertTrue(validator.validate(bundle, false).valid());
                for (var a : bundle.artifacts()) {
                    if (a.direction().equals("VOLTA")) {
                        var rows = new String(Base64.getDecoder().decode(a.contentBase64()), StandardCharsets.UTF_8)
                                .lines()
                                .toList();
                        var cr = rows.stream().filter(l -> l.startsWith("CR")).toList();
                        assertEquals(count, cr.size());
                        long total = 0, premium = 0, iof = 0;
                        LocalDate start = a.movement().equals("RENOVACAO") ? spec.referenceDate().plusYears(1)
                                : spec.referenceDate();
                        for (int i = 0; i < cr.size(); i++) {
                            String row = cr.get(i);
                            long t = Long.parseLong(row.substring(56, 68)), p = Long.parseLong(row.substring(125, 137)),
                                    tax = Long.parseLong(row.substring(101, 113));
                            assertTrue(t > 0);
                            assertEquals(p + tax, t);
                            assertEquals(i + 1, Integer.parseInt(row.substring(78, 81)));
                            assertEquals(
                                    start.plusMonths(i)
                                            .format(java.time.format.DateTimeFormatter.ofPattern("ddMMyyyy")),
                                    row.substring(48, 56));
                            total += t;
                            premium += p;
                            iof += tax;
                        }
                        assertEquals(100003, premium);
                        assertEquals(7380, iof);
                        assertEquals(107383, total);
                    }
                }
            }
        }
    }

    @Test
    void missingZeroOrInconsistentDocInstallmentsFailValidation() {
        for (var override : List.of(Map.<String, Object>of("batch.VOLTA.CR.valorDoVencimento[1]", "0"),
                Map.<String, Object>of("batch.VOLTA.CR.valorLiquido[1]", "1"),
                Map.<String, Object>of("batch.VOLTA.CR.numeroParcela[2]", "1"))) {
            var spec = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104, LocalDate.of(2026, 10, 1),
                    false, Map.of("installments", 3), override, List.of());
            assertFalse(validator.validate(generator.generate(spec), false).valid());
        }
        var base = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104, LocalDate.of(2026, 10, 1),
                false, Map.of("installments", 3), Map.of(), List.of());
        String name = generator.generate(base)
                .artifacts()
                .stream()
                .filter(a -> a.direction().equals("VOLTA"))
                .findFirst()
                .orElseThrow()
                .name();
        var spec = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104, LocalDate.of(2026, 10, 1),
                false, Map.of("installments", 3), Map.of(),
                List.of(new Mutation("RECORD_MISSING", name, "CR", Map.of(), "REJECT")));
        var bundle = generator.generate(spec);
        assertTrue(validator.validate(bundle, true).valid());
        assertFalse(validator.validate(bundle, false).valid());
    }

    @Test
    void docHeaderAndTrailerMatchV4ParserInBothInterfaces() {
        for (boolean journey : List.of(false, true)) {
            var bundle = generator.generate(spec("99300007", journey, List.of()));
            var doc = bundle.artifacts().stream().filter(a -> a.direction().equals("VOLTA")).findFirst().orElseThrow();
            var rows = new String(Base64.getDecoder().decode(doc.contentBase64()), StandardCharsets.UTF_8).lines()
                    .toList();
            String header = rows.get(0);
            assertEquals("HE0110202600000015890000000001HDICORRET    ENDOSS000000", header.substring(0, 55));
            String ct = rows.stream().filter(l -> l.startsWith("CT")).findFirst().orElseThrow();
            assertEquals("0000099300007", ct.substring(35, 48));
            assertEquals("01", ct.substring(48, 50));
            assertEquals("05", ct.substring(99, 101));
            assertEquals("001", ct.substring(231, 234));
            for (String row : rows) {
                if (List.of("CR", "IT", "CC").contains(row.substring(0, 2))) {
                    assertEquals(ct.substring(2, 48), row.substring(2, 48));
                }
            }
            String trailer = rows.get(rows.size() - 1);
            assertEquals("TR", trailer.substring(0, 2));
            assertEquals(rows.size(), Integer.parseInt(trailer.substring(2, 12)));
            assertTrue(validator.validate(bundle, false).valid());
        }
    }

    @Test
    void invalidDocEnvelopeFieldsAreDetected() {
        var s = spec("99300007", false, List.of());
        for (var entry : Map.of("batch.VOLTA.HE.codigoSUSEPDaSeguradoraResponsavelPeloEnvioDoArquivo", "ABC",
                "batch.VOLTA.HE.tipoDeArquivoENDOSSOuCOMISSOuSINISTOuCOBRANEtc", "",
                "batch.VOLTA.TR.quantidadeDeRegistrosDeMovimento", "1",
                "batch.VOLTA.CT.codigoDoTipoDeContratoEnviarTabelaComOCodigoEDescricaoEsteCampoPoderaSerUtilizadoParaIdentificarOTipoDeEndosso",
                "15").entrySet()) {
            var bad = new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                    s.referenceDate(), s.isolated(), s.options(), Map.of(entry.getKey(), entry.getValue()), List.of(),
                    List.of());
            assertFalse(validator.validate(generator.generate(bad), false).valid(), entry.getKey());
        }
    }

    @Test
    void docContractDefaultsUseReturnDomainAcrossJourney() {
        var s = spec("99300007", false, List.of());
        var journey = List.of(
                new MovementSpec("e", "EMISSAO", "BATCH", "RCF", null, Map.of("proposal", "99300007"), Map.of(),
                        List.of()),
                new MovementSpec("a", "ENDOSSO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()),
                new MovementSpec("r", "RENOVACAO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()),
                new MovementSpec("c", "CANCELAMENTO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()));
        var b = generator.generate(new ScenarioSpec(s.product(), s.channel(), s.profile(), List.of(), s.seed(),
                s.referenceDate(), false, Map.of(), Map.of(), List.of(), journey));
        var expected = Map.of("EMISSAO", "01", "ENDOSSO", "03", "RENOVACAO", "02", "CANCELAMENTO", "05");
        for (var artifact : b.artifacts()) {
            if (artifact.direction().equals("VOLTA")) {
                var ct = new String(Base64.getDecoder().decode(artifact.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .filter(l -> l.startsWith("CT"))
                        .findFirst()
                        .orElseThrow();
                assertEquals(expected.get(artifact.movement()), ct.substring(48, 50));
                assertEquals(artifact.movement().equals("RENOVACAO") ? "S" : "N", ct.substring(886, 887));
            }
        }
        assertTrue(validator.validate(b, false).valid());
    }

    ScenarioSpec spec(String proposal, boolean journey, List<Mutation> mutations) {
        Map<String, Object> options = proposal == null ? Map.of() : Map.of("proposal", proposal);
        return new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100101, LocalDate.of(2026, 10, 1), false,
                journey ? Map.of() : options, Map.of(), mutations,
                journey ? List
                        .of(new MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, options, Map.of(), List.of()))
                        : List.of());
    }

    String record05(ScenarioBundle bundle) {
        Artifact ida = bundle.artifacts().stream().filter(a -> a.direction().equals("IDA")).findFirst().orElseThrow();
        return new String(Base64.getDecoder().decode(ida.contentBase64()), StandardCharsets.UTF_8).lines()
                .filter(l -> l.startsWith("05"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shortAndPaddedProposalPassV4GatesInBothInterfaces() {
        for (boolean journey : List.of(false, true)) {
            for (String proposal : List.of("2610010101", "002610010101")) {
                ScenarioBundle bundle = generator.generate(spec(proposal, journey, List.of()));
                String line = record05(bundle);
                assertEquals("050", line.substring(0, 3));
                assertEquals("002610010101", line.substring(2, 14));
                assertEquals("1863", line.substring(53, 57));
                assertEquals("936", line.substring(18, 21));
                assertEquals(new Synthetic(26100101).digits("ac-proposal", 9), line.substring(214, 223));
                assertTrue(line.substring(213, 223).matches("7\\d{9}"));
                assertTrue(validator.validate(bundle, true).valid());
                Artifact ida = bundle.artifacts()
                        .stream()
                        .filter(a -> a.direction().equals("IDA"))
                        .findFirst()
                        .orElseThrow();
                for (String row : new String(Base64.getDecoder().decode(ida.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .toList()) {
                    var layout = catalog.layout(catalog.layoutFor("SA", "EMISSAO", "IDA"));
                    for (var record : layout.path("registros")) {
                        if (row.startsWith(record.path("codigo").asText())) {
                            for (var field : record.path("campos")) {
                                if (field.path("nome").asText().equals("numeroProposta")) {
                                    assertEquals("002610010101",
                                            row.substring(field.path("inicio").asInt() - 1, field.path("fim").asInt()));
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void automaticProposalAlsoPassesV4Gate() {
        for (boolean journey : List.of(false, true)) {
            var bundle = generator.generate(spec(null, journey, List.of()));
            assertTrue(record05(bundle).startsWith("050"));
            assertTrue(validator.validate(bundle, true).valid());
        }
    }

    @Test
    void financedRcfIncludesMessageAndRealCoverageCodes() {
        for (boolean journey : List.of(false, true)) {
            var bundle = generator.generate(spec("2610010101", journey, List.of()));
            var ida = bundle.artifacts().stream().filter(a -> a.direction().equals("IDA")).findFirst().orElseThrow();
            var rows = new String(Base64.getDecoder().decode(ida.contentBase64()), StandardCharsets.UTF_8).lines()
                    .toList();
            String message = rows.stream().filter(l -> l.startsWith("90")).findFirst().orElseThrow();
            assertEquals("002610010101", message.substring(2, 14));
            assertEquals("00001", message.substring(14, 19));
            assertEquals("01", message.substring(19, 21));
            assertEquals("6;0;", message.substring(21, 245).trim());
            assertEquals(record05(bundle).substring(213, 223), message.substring(245, 255));
            assertEquals(List.of("203", "204"),
                    rows.stream().filter(l -> l.startsWith("50")).map(l -> l.substring(29, 32)).toList());
            assertTrue(validator.validate(bundle, true).valid());
        }
    }

    @Test
    void missingMessageAndInvalidPackageOrCoverageAreDetected() {
        var original = generator.generate(spec("2610010101", true, List.of()));
        String name = original.artifacts()
                .stream()
                .filter(a -> a.direction().equals("IDA"))
                .findFirst()
                .orElseThrow()
                .name();
        var missing = generator.generate(
                spec("2610010101", true, List.of(new Mutation("RECORD_MISSING", name, "90", Map.of(), "REJECT"))));
        assertTrue(validator.validate(missing, true).valid());
        assertFalse(validator.validate(missing, false).valid());
        var s = spec("2610010101", true, List.of());
        var m = s.journey().get(0);
        var bad = new MovementSpec(m.id(), m.movement(), m.channel(), m.profile(), null, m.options(),
                Map.of("batch.IDA.90.textoMensagem", "", "batch.IDA.50.codigoCoberturaSeguro[1]", "002"), List.of());
        var bundle = generator.generate(new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                s.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(bad)));
        var result = validator.validate(bundle, true);
        assertFalse(result.valid());
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_PACKAGE")));
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_COVERAGE")));
    }

    @Test
    void incompatibleExplicitProposalIsRejected() {
        for (String proposal : List.of("826100101001", "ABC", "1234567890123")) {
            for (boolean journey : List.of(false, true)) {
                assertThrows(IllegalArgumentException.class,
                        () -> generator.generate(spec(proposal, journey, List.of())));
            }
        }
    }

    @Test
    void validatorDetectsPreviouslyAcceptedPaddingAndProduct() {
        ScenarioBundle base = generator.generate(spec("2610010101", true, List.of()));
        String name = base.artifacts()
                .stream()
                .filter(a -> a.direction().equals("IDA"))
                .findFirst()
                .orElseThrow()
                .name();
        Artifact artifact = base.artifacts().stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
        byte[] bytes = Base64.getDecoder().decode(artifact.contentBase64());
        String text = new String(bytes, StandardCharsets.UTF_8);
        int start = text.indexOf("\r\n05") + 2;
        System.arraycopy("2610010101  ".getBytes(StandardCharsets.UTF_8), 0, bytes, start + 2, 12);
        System.arraycopy("0904".getBytes(StandardCharsets.UTF_8), 0, bytes, start + 53, 4);
        System.arraycopy("          ".getBytes(StandardCharsets.UTF_8), 0, bytes, start + 213, 10);
        System.arraycopy("0  ".getBytes(StandardCharsets.UTF_8), 0, bytes, start + 18, 3);
        Artifact broken = new Artifact(artifact.name(), artifact.movement(), artifact.direction(), artifact.format(),
                artifact.encoding(), Synthetic.hash(bytes), artifact.baseSha256(),
                Base64.getEncoder().encodeToString(bytes), artifact.baseContentBase64(), artifact.mutations());
        var artifacts = base.artifacts().stream().map(a -> a.name().equals(name) ? broken : a).toList();
        var bundle = new ScenarioBundle(base.id(), base.spec(), base.resolved(), base.steps(), artifacts,
                base.warnings(), base.catalogHash());
        assertTrue(validator.validate(bundle, true).valid());
        var result = validator.validate(bundle, false);
        assertFalse(result.valid());
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_PROPOSAL")));
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_PRODUCT")));
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_QUOTATION")));
        assertTrue(result.checks().stream().anyMatch(c -> c.code().equals("SA_SALES_CHANNEL")));
    }

    @Test
    void quotationOverrideIsValidatedWithoutChangingOtherChannels() {
        var s = spec("2610010101", true, List.of());
        var m = s.journey().get(0);
        var valid = new MovementSpec(m.id(), m.movement(), m.channel(), m.profile(), m.referenceStep(), m.options(),
                Map.of("batch.IDA.05.numeroCotacao", "0000000042"), m.mutations());
        var input = new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(), s.referenceDate(),
                s.isolated(), s.options(), s.overrides(), s.mutations(), List.of(valid));
        var bundle = generator.generate(input);
        assertEquals("0000000042", record05(bundle).substring(213, 223));
        assertTrue(validator.validate(bundle, true).valid());
        var empty = new MovementSpec(m.id(), m.movement(), m.channel(), m.profile(), m.referenceStep(), m.options(),
                Map.of("batch.IDA.05.numeroCotacao", ""), m.mutations());
        var bad = generator.generate(new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                s.referenceDate(), s.isolated(), s.options(), s.overrides(), s.mutations(), List.of(empty)));
        assertFalse(validator.validate(bad, true).valid());
    }

    @Test
    void salesChannelCatalogAndOverridesRespectDomainAndLength() {
        var fields = catalog.generationFields("SA", "EMISSAO", "BATCH");
        var field = java.util.stream.StreamSupport.stream(fields.spliterator(), false)
                .filter(f -> f.path("key").asText().equals("batch.IDA.05.codigoCanalVenda"))
                .findFirst()
                .orElseThrow();
        assertTrue(field.path("required").asBoolean());
        assertEquals(3, field.path("maxLength").asInt());
        assertTrue(field.path("allowedValues").toString().contains("940"));
        var s = spec("2610010101", true, List.of());
        var m = s.journey().get(0);
        for (String value : List.of("940", "0", "000", "94", "0940", "")) {
            var occurrence = new MovementSpec(m.id(), m.movement(), m.channel(), m.profile(), null, m.options(),
                    Map.of("batch.IDA.05.codigoCanalVenda", value), List.of());
            var input = new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                    s.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(occurrence));
            if (value.equals("940")) {
                var b = generator.generate(input);
                assertEquals("940", record05(b).substring(18, 21));
                assertTrue(validator.validate(b, true).valid());
            } else {
                assertThrows(IllegalArgumentException.class, () -> generator.generate(input));
            }
        }
    }

    @Test
    void datesOccupyTheOffsetsConsumedBySqlProcedure() {
        for (boolean journey : List.of(false, true)) {
            var bundle = generator.generate(spec("2610010101", journey, List.of()));
            var ida = bundle.artifacts().stream().filter(a -> a.direction().equals("IDA")).findFirst().orElseThrow();
            var rows = new String(Base64.getDecoder().decode(ida.contentBase64()), StandardCharsets.UTF_8).lines()
                    .toList();
            Map<String, int[]> offsets = Map.of("05", new int[] { 92, 122 }, "06", new int[] { 27 }, "10",
                    new int[] { 272 }, "11", new int[] { 50 }, "15", new int[] { 19, 29 });
            for (String row : rows) {
                for (int offset : offsets.getOrDefault(row.substring(0, 2), new int[0])) {
                    assertDoesNotThrow(() -> LocalDate.parse(row.substring(offset - 1, offset + 9)));
                }
            }
            String insured = rows.stream().filter(l -> l.startsWith("10")).findFirst().orElseThrow();
            assertEquals(300, insured.length());
            assertEquals("1991-10-01", insured.substring(271, 281));
            assertEquals("01310100", insured.substring(157, 165));
            assertEquals("01310100", insured.substring(252, 260));
            assertEquals("SP", insured.substring(250, 252));
            var record = java.util.stream.StreamSupport
                    .stream(catalog.layout("SA-TProcesso").path("registros").spliterator(), false)
                    .filter(r -> r.path("codigo").asText().equals("10"))
                    .findFirst()
                    .orElseThrow();
            var cep = java.util.stream.StreamSupport.stream(record.path("campos").spliterator(), false)
                    .filter(f -> f.path("nome").asText().equals("cEPCorrespondencia"))
                    .count();
            assertEquals(1, cep);
            assertTrue(validator.validate(bundle, true).valid());
        }
    }

    @Test
    void paymentDefaultAndSupportedCodesMatchEveryInstallment() {
        for (boolean journey : List.of(false, true)) {
            for (String payment : List.of("DEFAULT", "02", "05", "06")) {
                var s = spec("2610010101", journey, List.of());
                Map<String, Object> options = new HashMap<>();
                options.put("proposal", "2610010101");
                options.put("installments", 3);
                if (!payment.equals("DEFAULT")) {
                    options.put("paymentCode", payment);
                }
                var input = new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                        s.referenceDate(), false, journey ? Map.of() : options, Map.of(), List.of(), journey
                                ? List.of(new MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, options,
                                        Map.of(), List.of()))
                                : List.of());
                var bundle = generator.generate(input);
                var artifact = bundle.artifacts()
                        .stream()
                        .filter(a -> a.direction().equals("IDA"))
                        .findFirst()
                        .orElseThrow();
                var rows = new String(Base64.getDecoder().decode(artifact.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .toList();
                String expected = payment.equals("DEFAULT") ? "05" : payment;
                assertEquals(expected,
                        rows.stream().filter(l -> l.startsWith("06")).findFirst().orElseThrow().substring(283, 285));
                assertEquals(3, rows.stream().filter(l -> l.startsWith("15")).count());
                rows.stream()
                        .filter(l -> l.startsWith("15"))
                        .forEach(l -> assertEquals(expected, l.substring(132, 134)));
                assertTrue(validator.validate(bundle, true).valid());
            }
        }
    }

    @Test
    void unsupportedAndMixedPaymentsAreDetectedAndOverridePropagates() {
        var s = spec("2610010101", true, List.of());
        var m = s.journey().get(0);
        var override = new MovementSpec(m.id(), m.movement(), m.channel(), m.profile(), null, m.options(),
                Map.of("batch.IDA.06.codigoFormaPagamento", "02"), List.of());
        var valid = generator.generate(new ScenarioSpec(s.product(), s.channel(), s.profile(), s.movements(), s.seed(),
                s.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(override)));
        assertTrue(validator.validate(valid, true).valid());
        var unknown = generator.generate(new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false,
                Map.of("paymentCode", "01"), Map.of(), List.of()));
        assertTrue(validator.validate(unknown, true).checks().stream().anyMatch(c -> c.code().equals("SA_PAYMENT")));
        var mixed = generator.generate(new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false,
                Map.of("installments", 2), Map.of("batch.IDA.15.codigoFormaPagamento[1]", "02"), List.of()));
        assertTrue(validator.validate(mixed, true)
                .checks()
                .stream()
                .anyMatch(c -> c.code().equals("SA_PAYMENT_MISMATCH")));
        var fields = catalog.generationFields("SA", "EMISSAO", "BATCH");
        for (var f : fields) {
            if (f.path("key").asText().matches("batch.IDA.(06|15).codigoFormaPagamento")) {
                assertEquals("[\"02\",\"05\",\"06\"]", f.path("allowedValues").toString());
            }
        }
    }
}
