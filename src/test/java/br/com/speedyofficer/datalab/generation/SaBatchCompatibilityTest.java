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
        for (boolean jornada : List.of(false, true)) {
            for (int quantidade : List.of(1, 3, 12)) {
                Map<String, Object> opcoes = Map.of("proposal", "99300007", "installments", quantidade, "premiumCents",
                        100003);
                var movimentos = List.of("EMISSAO", "RENOVACAO");
                var ocorrencias = jornada
                        ? List.of(new MovementSpec("e", "EMISSAO", "BATCH", "RCF", null, opcoes, Map.of(), List.of()),
                                new MovementSpec("r", "RENOVACAO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()))
                        : List.<MovementSpec>of();
                var especificacao = new ScenarioSpec("SA", "BATCH", "RCF", movimentos, 26100104, LocalDate.of(2026,
                        10, 1), false,
                        jornada ? Map.of() : opcoes, Map.of(), List.of(), ocorrencias);
                var pacote = generator.generate(especificacao);
                assertTrue(validator.validate(pacote, false).valid());

                for (var artefato : pacote.artifacts()) {
                    if (artefato.direction().equals("VOLTA")) {
                        var linhas = new String(Base64.getDecoder().decode(artefato.contentBase64()),
                                StandardCharsets.UTF_8)
                                .lines()
                                .toList();
                        var registrosCr = linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("CR")).toList();
                        assertEquals(quantidade, registrosCr.size());
                        long total = 0, premio = 0, iof = 0;
                        LocalDate inicio = artefato.movement().equals("RENOVACAO")
                                ? especificacao.referenceDate().plusYears(1)
                                : especificacao.referenceDate();
                        for (int indice = 0; indice < registrosCr.size(); indice++) {
                            String linha = registrosCr.get(indice);
                            long totalParcela = Long.parseLong(linha.substring(56, 68)), premioParcela =
                                    Long.parseLong(linha.substring(125, 137)),
                                    imposto = Long.parseLong(linha.substring(101, 113));
                            assertTrue(totalParcela > 0);
                            assertEquals(premioParcela + imposto, totalParcela);
                            assertEquals(indice + 1, Integer.parseInt(linha.substring(78, 81)));
                            assertEquals(
                                    inicio.plusMonths(indice)
                                            .format(java.time.format.DateTimeFormatter.ofPattern("ddMMyyyy")),
                                    linha.substring(48, 56));
                            total += totalParcela;
                            premio += premioParcela;
                            iof += imposto;
                        }
                        assertEquals(100003, premio);
                        assertEquals(7380, iof);
                        assertEquals(107383, total);
                    }
                }
            }
        }
    }

    @Test
    void missingZeroOrInconsistentDocInstallmentsFailValidation() {
        for (var personalizacao : List.of(Map.<String, Object>of("batch.VOLTA.CR.valorDoVencimento[1]", "0"),
                Map.<String, Object>of("batch.VOLTA.CR.valorLiquido[1]", "1"),
                Map.<String, Object>of("batch.VOLTA.CR.numeroParcela[2]", "1"))) {
            var especificacao = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104,
                    LocalDate.of(2026, 10, 1),
                    false, Map.of("installments", 3), personalizacao, List.of());
            assertFalse(validator.validate(generator.generate(especificacao), false).valid());
        }

        var base = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104, LocalDate.of(2026, 10, 1),
                false, Map.of("installments", 3), Map.of(), List.of());
        String nome = generator.generate(base)
                .artifacts()
                .stream()
                .filter(artefato -> artefato.direction().equals("VOLTA"))
                .findFirst()
                .orElseThrow()
                .name();
        var especificacao = new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100104, LocalDate.of(2026, 10, 1),
                false, Map.of("installments", 3), Map.of(),
                List.of(new Mutation("RECORD_MISSING", nome, "CR", Map.of(), "REJECT")));
        var pacote = generator.generate(especificacao);
        assertTrue(validator.validate(pacote, true).valid());
        assertFalse(validator.validate(pacote, false).valid());
    }

    @Test
    void docHeaderAndTrailerMatchV4ParserInBothInterfaces() {
        for (boolean jornada : List.of(false, true)) {
            var pacote = generator.generate(spec("99300007", jornada, List.of()));
            var documento = pacote.artifacts().stream().filter(artefato -> artefato.direction().equals("VOLTA"))
                    .findFirst().orElseThrow();
            var linhas = new String(Base64.getDecoder().decode(documento.contentBase64()), StandardCharsets.UTF_8).lines()
                    .toList();
            String cabecalho = linhas.get(0);
            assertEquals("HE0110202600000015890000000001HDICORRET    ENDOSS000000", cabecalho.substring(0, 55));
            String registroCt = linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("CT")).findFirst()
                    .orElseThrow();
            assertEquals("0000099300007", registroCt.substring(35, 48));
            assertEquals("01", registroCt.substring(48, 50));
            assertEquals("05", registroCt.substring(99, 101));
            assertEquals("001", registroCt.substring(231, 234));

            for (String linha : linhas) {
                if (List.of("CR", "IT", "CC").contains(linha.substring(0, 2))) {
                    assertEquals(registroCt.substring(2, 48), linha.substring(2, 48));
                }
            }

            String trailer = linhas.get(linhas.size() - 1);
            assertEquals("TR", trailer.substring(0, 2));
            assertEquals(linhas.size(), Integer.parseInt(trailer.substring(2, 12)));
            assertTrue(validator.validate(pacote, false).valid());
        }
    }

    @Test
    void invalidDocEnvelopeFieldsAreDetected() {
        var especificacao = spec("99300007", false, List.of());
        for (var entrada : Map.of("batch.VOLTA.HE.codigoSUSEPDaSeguradoraResponsavelPeloEnvioDoArquivo", "ABC",
                "batch.VOLTA.HE.tipoDeArquivoENDOSSOuCOMISSOuSINISTOuCOBRANEtc", "",
                "batch.VOLTA.TR.quantidadeDeRegistrosDeMovimento", "1",
                "batch.VOLTA.CT.codigoDoTipoDeContratoEnviarTabelaComOCodigoEDescricaoEsteCampoPoderaSerUtilizadoParaIdentificarOTipoDeEndosso",
                "15").entrySet()) {
            var invalido = new ScenarioSpec(especificacao.product(), especificacao.channel(), especificacao.profile(),
                    especificacao.movements(), especificacao.seed(),
                    especificacao.referenceDate(), especificacao.isolated(), especificacao.options(),
                            Map.of(entrada.getKey(), entrada.getValue()), List.of(),
                    List.of());
            assertFalse(validator.validate(generator.generate(invalido), false).valid(), entrada.getKey());
        }
    }

    @Test
    void docContractDefaultsUseReturnDomainAcrossJourney() {
        var especificacao = spec("99300007", false, List.of());
        var jornada = List.of(
                new MovementSpec("e", "EMISSAO", "BATCH", "RCF", null, Map.of("proposal", "99300007"), Map.of(),
                        List.of()),
                new MovementSpec("a", "ENDOSSO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()),
                new MovementSpec("r", "RENOVACAO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()),
                new MovementSpec("c", "CANCELAMENTO", "BATCH", "RCF", null, Map.of(), Map.of(), List.of()));
        var pacote = generator.generate(new ScenarioSpec(especificacao.product(), especificacao.channel(),
                especificacao.profile(), List.of(), especificacao.seed(),
                especificacao.referenceDate(), false, Map.of(), Map.of(), List.of(), jornada));
        var esperado = Map.of("EMISSAO", "01", "ENDOSSO", "03", "RENOVACAO", "02", "CANCELAMENTO", "05");

        for (var artefato : pacote.artifacts()) {
            if (artefato.direction().equals("VOLTA")) {
                var registroCt = new String(Base64.getDecoder().decode(artefato.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .filter(linhaRegistro -> linhaRegistro.startsWith("CT"))
                        .findFirst()
                        .orElseThrow();
                assertEquals(esperado.get(artefato.movement()), registroCt.substring(48, 50));
                assertEquals(artefato.movement().equals("RENOVACAO") ? "S" : "N", registroCt.substring(886, 887));
            }
        }
        assertTrue(validator.validate(pacote, false).valid());
    }

    ScenarioSpec spec(String proposta, boolean jornada, List<Mutation> mutacoes) {
        Map<String, Object> opcoes = proposta == null ? Map.of() : Map.of("proposal", proposta);
        return new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 26100101, LocalDate.of(2026, 10, 1), false,
                jornada ? Map.of() : opcoes, Map.of(), mutacoes,
                jornada ? List
                        .of(new MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, opcoes, Map.of(), List.of()))
                        : List.of());
    }

    String record05(ScenarioBundle pacote) {
        Artifact artefatoIda = pacote.artifacts().stream().filter(artefato -> artefato.direction().equals("IDA"))
                .findFirst().orElseThrow();
        return new String(Base64.getDecoder().decode(artefatoIda.contentBase64()), StandardCharsets.UTF_8).lines()
                .filter(linhaRegistro -> linhaRegistro.startsWith("05"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shortAndPaddedProposalPassV4GatesInBothInterfaces() {
        for (boolean jornada : List.of(false, true)) {
            for (String proposta : List.of("2610010101", "002610010101")) {
                ScenarioBundle pacote = generator.generate(spec(proposta, jornada, List.of()));
                String linha = record05(pacote);
                assertEquals("050", linha.substring(0, 3));
                assertEquals("002610010101", linha.substring(2, 14));
                assertEquals("1863", linha.substring(53, 57));
                assertEquals("936", linha.substring(18, 21));
                assertEquals(new Synthetic(26100101).digits("ac-proposal", 9), linha.substring(214, 223));
                assertTrue(linha.substring(213, 223).matches("7\\d{9}"));
                assertTrue(validator.validate(pacote, true).valid());
                Artifact artefatoIda = pacote.artifacts()
                        .stream()
                        .filter(artefato -> artefato.direction().equals("IDA"))
                        .findFirst()
                        .orElseThrow();
                for (String linhaDoRegistro : new String(Base64.getDecoder().decode(artefatoIda.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .toList()) {
                    var layout = catalog.layout(catalog.layoutFor("SA", "EMISSAO", "IDA"));
                    for (var registro : layout.path("registros")) {
                        if (linhaDoRegistro.startsWith(registro.path("codigo").asText())) {
                            for (var campo : registro.path("campos")) {
                                if (campo.path("nome").asText().equals("numeroProposta")) {
                                    assertEquals("002610010101",
                                            linhaDoRegistro.substring(campo.path("inicio").asInt() - 1,
                                                    campo.path("fim").asInt()));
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
        for (boolean jornada : List.of(false, true)) {
            var pacote = generator.generate(spec(null, jornada, List.of()));
            assertTrue(record05(pacote).startsWith("050"));
            assertTrue(validator.validate(pacote, true).valid());
        }
    }

    @Test
    void financedRcfIncludesMessageAndRealCoverageCodes() {
        for (boolean jornada : List.of(false, true)) {
            var pacote = generator.generate(spec("2610010101", jornada, List.of()));
            var artefatoIda = pacote.artifacts().stream().filter(artefato -> artefato.direction().equals("IDA"))
                    .findFirst().orElseThrow();
            var linhas = new String(Base64.getDecoder().decode(artefatoIda.contentBase64()),
                    StandardCharsets.UTF_8).lines()
                    .toList();
            String mensagem = linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("90")).findFirst()
                    .orElseThrow();
            assertEquals("002610010101", mensagem.substring(2, 14));
            assertEquals("00001", mensagem.substring(14, 19));
            assertEquals("01", mensagem.substring(19, 21));
            assertEquals("6;0;", mensagem.substring(21, 245).trim());
            assertEquals(record05(pacote).substring(213, 223), mensagem.substring(245, 255));
            assertEquals(List.of("203", "204"),
                    linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("50")).map(linhaRegistro ->
                            linhaRegistro.substring(29, 32)).toList());
            assertTrue(validator.validate(pacote, true).valid());
        }
    }

    @Test
    void missingMessageAndInvalidPackageOrCoverageAreDetected() {
        var original = generator.generate(spec("2610010101", true, List.of()));
        String nome = original.artifacts()
                .stream()
                .filter(artefato -> artefato.direction().equals("IDA"))
                .findFirst()
                .orElseThrow()
                .name();
        var ausente = generator.generate(
                spec("2610010101", true, List.of(new Mutation("RECORD_MISSING", nome, "90", Map.of(), "REJECT"))));
        assertTrue(validator.validate(ausente, true).valid());
        assertFalse(validator.validate(ausente, false).valid());
        var especificacao = spec("2610010101", true, List.of());
        var passo = especificacao.journey().get(0);
        var invalido = new MovementSpec(passo.id(), passo.movement(), passo.channel(), passo.profile(), null,
                passo.options(),
                Map.of("batch.IDA.90.textoMensagem", "", "batch.IDA.50.codigoCoberturaSeguro[1]", "002"), List.of());
        var pacote = generator.generate(new ScenarioSpec(especificacao.product(), especificacao.channel(),
                especificacao.profile(), especificacao.movements(), especificacao.seed(),
                especificacao.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(invalido)));
        var resultado = validator.validate(pacote, true);
        assertFalse(resultado.valid());
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_PACKAGE")));
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_COVERAGE")));
    }

    @Test
    void incompatibleExplicitProposalIsRejected() {
        for (String proposta : List.of("826100101001", "ABC", "1234567890123")) {
            for (boolean jornada : List.of(false, true)) {
                assertThrows(IllegalArgumentException.class,
                        () -> generator.generate(spec(proposta, jornada, List.of())));
            }
        }
    }

    @Test
    void validatorDetectsPreviouslyAcceptedPaddingAndProduct() {
        ScenarioBundle base = generator.generate(spec("2610010101", true, List.of()));
        String nome = base.artifacts()
                .stream()
                .filter(artefato -> artefato.direction().equals("IDA"))
                .findFirst()
                .orElseThrow()
                .name();
        Artifact artefatoEsperado = base.artifacts().stream().filter(artefato -> artefato.name().equals(nome))
                .findFirst().orElseThrow();
        byte[] bytes = Base64.getDecoder().decode(artefatoEsperado.contentBase64());
        String texto = new String(bytes, StandardCharsets.UTF_8);
        int inicio = texto.indexOf("\r\n05") + 2;
        System.arraycopy("2610010101  ".getBytes(StandardCharsets.UTF_8), 0, bytes, inicio + 2, 12);
        System.arraycopy("0904".getBytes(StandardCharsets.UTF_8), 0, bytes, inicio + 53, 4);
        System.arraycopy("          ".getBytes(StandardCharsets.UTF_8), 0, bytes, inicio + 213, 10);
        System.arraycopy("0  ".getBytes(StandardCharsets.UTF_8), 0, bytes, inicio + 18, 3);
        Artifact invalido = new Artifact(artefatoEsperado.name(), artefatoEsperado.movement(),
                artefatoEsperado.direction(), artefatoEsperado.format(),
                artefatoEsperado.encoding(), Synthetic.hash(bytes), artefatoEsperado.baseSha256(),
                Base64.getEncoder().encodeToString(bytes), artefatoEsperado.baseContentBase64(),
                        artefatoEsperado.mutations());
        var artefatos = base.artifacts().stream().map(artefato -> artefato.name().equals(nome) ? invalido : artefato)
                .toList();
        var pacote = new ScenarioBundle(base.id(), base.spec(), base.resolved(), base.steps(), artefatos,
                base.warnings(), base.catalogHash());
        assertTrue(validator.validate(pacote, true).valid());
        var resultado = validator.validate(pacote, false);
        assertFalse(resultado.valid());
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_PROPOSAL")));
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_PRODUCT")));
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_QUOTATION")));
        assertTrue(resultado.checks().stream().anyMatch(verificacao -> verificacao.code().equals("SA_SALES_CHANNEL")));
    }

    @Test
    void quotationOverrideIsValidatedWithoutChangingOtherChannels() {
        var especificacao = spec("2610010101", true, List.of());
        var passo = especificacao.journey().get(0);
        var valido = new MovementSpec(passo.id(), passo.movement(), passo.channel(), passo.profile(),
                passo.referenceStep(), passo.options(),
                Map.of("batch.IDA.05.numeroCotacao", "0000000042"), passo.mutations());
        var entrada = new ScenarioSpec(especificacao.product(), especificacao.channel(), especificacao.profile(),
                especificacao.movements(), especificacao.seed(), especificacao.referenceDate(),
                especificacao.isolated(), especificacao.options(), especificacao.overrides(),
                        especificacao.mutations(), List.of(valido));
        var pacote = generator.generate(entrada);
        assertEquals("0000000042", record05(pacote).substring(213, 223));
        assertTrue(validator.validate(pacote, true).valid());
        var vazio = new MovementSpec(passo.id(), passo.movement(), passo.channel(), passo.profile(),
                passo.referenceStep(), passo.options(),
                Map.of("batch.IDA.05.numeroCotacao", ""), passo.mutations());
        var invalido = generator.generate(new ScenarioSpec(especificacao.product(), especificacao.channel(),
                especificacao.profile(), especificacao.movements(), especificacao.seed(),
                especificacao.referenceDate(), especificacao.isolated(), especificacao.options(),
                        especificacao.overrides(), especificacao.mutations(), List.of(vazio)));
        assertFalse(validator.validate(invalido, true).valid());
    }

    @Test
    void salesChannelCatalogAndOverridesRespectDomainAndLength() {
        var campos = catalog.generationFields("SA", "EMISSAO", "BATCH");
        var campo = java.util.stream.StreamSupport.stream(campos.spliterator(), false)
                .filter(campoCatalogo -> campoCatalogo.path("key").asText().equals("batch.IDA.05.codigoCanalVenda"))
                .findFirst()
                .orElseThrow();
        assertTrue(campo.path("required").asBoolean());
        assertEquals(3, campo.path("maxLength").asInt());
        assertTrue(campo.path("allowedValues").toString().contains("940"));
        var especificacao = spec("2610010101", true, List.of());
        var passo = especificacao.journey().get(0);

        for (String valor : List.of("940", "0", "000", "94", "0940", "")) {
            var ocorrencia = new MovementSpec(passo.id(), passo.movement(), passo.channel(), passo.profile(), null,
                    passo.options(),
                    Map.of("batch.IDA.05.codigoCanalVenda", valor), List.of());
            var entrada = new ScenarioSpec(especificacao.product(), especificacao.channel(), especificacao.profile(),
                    especificacao.movements(), especificacao.seed(),
                    especificacao.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(ocorrencia));
            if (valor.equals("940")) {
                var pacote = generator.generate(entrada);
                assertEquals("940", record05(pacote).substring(18, 21));
                assertTrue(validator.validate(pacote, true).valid());
            } else {
                assertThrows(IllegalArgumentException.class, () -> generator.generate(entrada));
            }
        }
    }

    @Test
    void datesOccupyTheOffsetsConsumedBySqlProcedure() {
        for (boolean jornada : List.of(false, true)) {
            var pacote = generator.generate(spec("2610010101", jornada, List.of()));
            var artefatoIda = pacote.artifacts().stream().filter(artefato -> artefato.direction().equals("IDA"))
                    .findFirst().orElseThrow();
            var linhas = new String(Base64.getDecoder().decode(artefatoIda.contentBase64()),
                    StandardCharsets.UTF_8).lines()
                    .toList();
            Map<String, int[]> deslocamentos = Map.of("05", new int[] { 92, 122 }, "06", new int[] { 27 }, "10",
                    new int[] { 272 }, "11", new int[] { 50 }, "15", new int[] { 19, 29 });
            for (String linha : linhas) {
                for (int deslocamento : deslocamentos.getOrDefault(linha.substring(0, 2), new int[0])) {
                    assertDoesNotThrow(() -> LocalDate.parse(linha.substring(deslocamento - 1, deslocamento + 9)));
                }
            }

            String segurado = linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("10")).findFirst()
                    .orElseThrow();
            assertEquals(300, segurado.length());
            assertEquals("1991-10-01", segurado.substring(271, 281));
            assertEquals("01310100", segurado.substring(157, 165));
            assertEquals("01310100", segurado.substring(252, 260));
            assertEquals("SP", segurado.substring(250, 252));
            var registro = java.util.stream.StreamSupport
                    .stream(catalog.layout("SA-TProcesso").path("registros").spliterator(), false)
                    .filter(registroCatalogo -> registroCatalogo.path("codigo").asText().equals("10"))
                    .findFirst()
                    .orElseThrow();
            var cep = java.util.stream.StreamSupport.stream(registro.path("campos").spliterator(), false)
                    .filter(campoCatalogo -> campoCatalogo.path("nome").asText().equals("cEPCorrespondencia"))
                    .count();
            assertEquals(1, cep);
            assertTrue(validator.validate(pacote, true).valid());
        }
    }

    @Test
    void paymentDefaultAndSupportedCodesMatchEveryInstallment() {
        for (boolean jornada : List.of(false, true)) {
            for (String pagamento : List.of("DEFAULT", "02", "05", "06")) {
                var especificacao = spec("2610010101", jornada, List.of());
                Map<String, Object> opcoes = new HashMap<>();
                opcoes.put("proposal", "2610010101");
                opcoes.put("installments", 3);
                if (!pagamento.equals("DEFAULT")) {
                    opcoes.put("paymentCode", pagamento);
                }

                var entrada = new ScenarioSpec(especificacao.product(), especificacao.channel(),
                        especificacao.profile(), especificacao.movements(), especificacao.seed(),
                        especificacao.referenceDate(), false, jornada ? Map.of() : opcoes, Map.of(), List.of(), jornada
                                ? List.of(new MovementSpec("emissao", "EMISSAO", "BATCH", "RCF", null, opcoes,
                                        Map.of(), List.of()))
                                : List.of());
                var pacote = generator.generate(entrada);
                var artefatoDeIda = pacote.artifacts()
                        .stream()
                        .filter(artefato -> artefato.direction().equals("IDA"))
                        .findFirst()
                        .orElseThrow();
                var linhas = new String(Base64.getDecoder().decode(artefatoDeIda.contentBase64()), StandardCharsets.UTF_8)
                        .lines()
                        .toList();
                String esperado = pagamento.equals("DEFAULT") ? "05" : pagamento;
                assertEquals(esperado,
                        linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("06")).findFirst()
                                .orElseThrow().substring(283, 285));
                assertEquals(3, linhas.stream().filter(linhaRegistro -> linhaRegistro.startsWith("15")).count());
                linhas.stream()
                        .filter(linhaRegistro -> linhaRegistro.startsWith("15"))
                        .forEach(linhaRegistro -> assertEquals(esperado, linhaRegistro.substring(132, 134)));
                assertTrue(validator.validate(pacote, true).valid());
            }
        }
    }

    @Test
    void unsupportedAndMixedPaymentsAreDetectedAndOverridePropagates() {
        var especificacao = spec("2610010101", true, List.of());
        var passo = especificacao.journey().get(0);
        var personalizacao = new MovementSpec(passo.id(), passo.movement(), passo.channel(), passo.profile(), null,
                passo.options(),
                Map.of("batch.IDA.06.codigoFormaPagamento", "02"), List.of());
        var valido = generator.generate(new ScenarioSpec(especificacao.product(), especificacao.channel(),
                especificacao.profile(), especificacao.movements(), especificacao.seed(),
                especificacao.referenceDate(), false, Map.of(), Map.of(), List.of(), List.of(personalizacao)));
        assertTrue(validator.validate(valido, true).valid());
        var desconhecido = generator.generate(new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false,
                Map.of("paymentCode", "01"), Map.of(), List.of()));
        assertTrue(validator.validate(desconhecido, true).checks().stream().anyMatch(verificacao ->
                verificacao.code().equals("SA_PAYMENT")));
        var misto = generator.generate(new ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false,
                Map.of("installments", 2), Map.of("batch.IDA.15.codigoFormaPagamento[1]", "02"), List.of()));
        assertTrue(validator.validate(misto, true)
                .checks()
                .stream()
                .anyMatch(verificacao -> verificacao.code().equals("SA_PAYMENT_MISMATCH")));
        var campos = catalog.generationFields("SA", "EMISSAO", "BATCH");

        for (var campoCatalogo : campos) {
            if (campoCatalogo.path("key").asText().matches("batch.IDA.(06|15).codigoFormaPagamento")) {
                assertEquals("[\"02\",\"05\",\"06\"]", campoCatalogo.path("allowedValues").toString());
            }
        }
    }
}
