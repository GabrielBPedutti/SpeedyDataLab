package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.support.ScenarioFixture;
import br.com.speedyofficer.datalab.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.model.Model.*;

class ScenarioImportTest extends ScenarioFixture {

    @ParameterizedTest
    @ValueSource(strings = { "windows-1252", "ISO-8859-1", "UTF-8" })
    void sanitizingLoadingAndRegeneratingXmlKeepOriginalEncodingBomAndLineEndings(String encoding) throws Exception {
        var original = bundle("SA",
                List.of(move("emit", "EMISSAO", "XML", "SA", Map.of("includePolicyReturn", false), null))).artifacts()
                .get(0);
        var externo = ExportContracts.parse(new String(Base64.getDecoder().decode(original.contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8));
        String interno = externo.getElementsByTagName("xmlEntrada").item(0).getTextContent();
        interno = interno.replaceFirst("<nomeRazaoSocial10>[^<]*</nomeRazaoSocial10>",
                "<nomeRazaoSocial10>José Teste</nomeRazaoSocial10>");
        interno = interno.replace("</registro28CoCorretorAssemelhado>",
                "<codCorretorSusepDemais28>000123</codCorretorSusepDemais28><percentualComissaoDemais28>2000000000</percentualComissaoDemais28></registro28CoCorretorAssemelhado>");
        String xml = (encoding.equals("UTF-8") ? "\uFEFF" : "") + "<?xml version=\"1.0\" encoding=\"" + encoding
                + "\"?>\r\n" + interno.replace("</xmlEntrada>", "\r\n</xmlEntrada>\r\n");
        var codificacao = java.nio.charset.Charset.forName(encoding);
        String conteudo = Base64.getEncoder().encodeToString(xml.getBytes(codificacao));
        var sanitizado = new MassaImporter(catalog)
                .load(new MassaImporter.Request(List.of(new MassaImporter.FileInput("proposta.xml", conteudo)), null))
                .files()
                .get(0);
        assertEquals(codificacao.name(), sanitizado.encoding());
        String texto = new String(Base64.getDecoder().decode(sanitizado.contentBase64()), codificacao);
        assertTrue(texto.contains("encoding=\"" + encoding + "\""));
        assertTrue(texto.endsWith("\r\n</xmlEntrada>\r\n"));
        assertEquals(encoding.equals("UTF-8"), texto.startsWith("\uFEFF"));
        assertFalse(texto.contains("José Teste"));
        var carregado = importer.load(
                new ScenarioImport.Request(List.of(new MassaImporter.FileInput("proposta.xml", conteudo)), null, "SA"));
        assertEquals("000123", carregado.spec().journey().get(0).overrides().get("xml.codCorretorSusepDemais28"));
        assertEquals("2000000000", carregado.spec().journey().get(0).overrides().get("xml.percentualComissaoDemais28"));
        var modelo = (Map<?, ?>) ((List<?>) carregado.spec().journey().get(0).options().get("__sourceArtifacts")).get(0);
        var gerado = generator.generate(carregado.spec()).artifacts().get(0);
        assertEquals(codificacao.name(), gerado.encoding());
        assertEquals(modelo.get("contentBase64"), gerado.contentBase64());
    }

    @Test
    void conflictingStepNamesAreRejectedBeforeAssembly() {
        assertEquals(3, ScenarioImport.ordinal("passo03/arquivo_passo03.txt"));
        assertThrows(IllegalArgumentException.class, () -> ScenarioImport.ordinal("passo03/arquivo_passo04.txt"));
    }

    @Test
    void orderComesFromKnownStepNamesRatherThanArbitraryNumericReferences() {
        assertEquals(5, ScenarioImport.ordinal("Envio_Emissao_Proposta_Std_Auto_012345678901_05.txt"));
        assertEquals(3, ScenarioImport.ordinal("hdi2std_DOC_123456_03.txt"));
        assertNull(ScenarioImport.ordinal("massa_12345678901.txt"));
        assertNull(ScenarioImport.ordinal("hdi2std_DOC_123456_movement-1-01.txt"));
    }

    @TempDir
    Path root;
    final ScenarioImport importer = new ScenarioImport(catalog);

    @Test
    void uniqueCompatibleProposalAndDocAliasesPairWithoutRewritingSanitizedTemplates() {
        var requisicao = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 120000), null)));
        var resposta = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "898765432109", "premiumCents", 120000), null)));
        var xml = requisicao.artifacts().stream().filter(artefato -> artefato.format().equals("XML")).findFirst()
                .orElseThrow();
        var documento = resposta.artifacts().stream().filter(artefato -> artefato.format().equals("BATCH"))
                .findFirst().orElseThrow();
        var resultado = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("Passo 1/proposta.xml", xml.contentBase64()),
                                new MassaImporter.FileInput("Passo 2/HDI2STD_DOC.txt", documento.contentBase64())),
                        null, "SA"));
        assertEquals(1, resultado.spec().journey().size());
        var item = resultado.spec().journey().get(0);
        var modelos = (List<?>) item.options().get("__sourceArtifacts");
        assertEquals(2, modelos.size());
        var regenerado = generator.generate(resultado.spec());

        for (int indice = 0; indice < 2; indice++) {
            assertEquals(((Map<?, ?>) modelos.get(indice)).get("contentBase64"),
                    regenerado.artifacts().get(indice).contentBase64());
        }
    }

    ScenarioImport.Result importBundle(ScenarioBundle pacote) throws Exception {
        var armazenamento = new BundleStore(root);
        armazenamento.export(pacote);
        return importer.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(armazenamento.zip(pacote.id())),
                        null));
    }

    @Test
    void manifestOrderPreservesArbitraryStableIdsAndGroupsXmlProposalWithDoc() throws Exception {
        var original = bundle(
                "SA", List.of(
                        move("z-last", "EMISSAO", "XML", "SA",
                                Map.of("premiumCents", 123457, "installments", 3, "personType", "2", "plate",
                                        "ABC1D23"),
                                null),
                        move("a-first", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 150000), "z-last")));
        var importado = importBundle(original);
        var jornada = importado.spec().journey();
        assertEquals(List.of("EMISSAO", "ENDOSSO"), jornada.stream().map(MovementSpec::movement).toList());
        assertEquals(2, jornada.size());
        assertEquals(List.of("z-last", "a-first"), jornada.stream().map(MovementSpec::id).toList());
        assertEquals("XML", jornada.get(0).channel());
        assertEquals(123457L, ((Number) jornada.get(0).options().get("premiumCents")).longValue());
        assertEquals(3, ((Number) jornada.get(0).options().get("installments")).intValue());
        assertEquals("2", jornada.get(0).options().get("personType").toString());
        assertEquals(jornada.get(0).id(), jornada.get(1).referenceStep());
        String restaurado = Catalog.JSON.writeValueAsString(importado.spec());
        assertFalse(restaurado.contains("ABC1D23"));
        var identidade = (Map<?, ?>) original.resolved().get("z-last.identity");
        assertNotNull(identidade);
        assertFalse(restaurado.contains(identidade.get("cpf").toString()),
                jornada.stream()
                        .flatMap(item -> item.overrides().entrySet().stream())
                        .filter(entrada -> entrada.getValue().toString().equals(identidade.get("cpf").toString()))
                        .map(Map.Entry::getKey)
                        .toList()
                        .toString());
        assertTrue(new Validator(catalog).validate(generator.generate(importado.spec()), true).valid());
    }

    @Test
    void repeatedEndossosAndRenewalReferenceRemainIndependent() throws Exception {
        var importado = importBundle(bundle("SA",
                List.of(move("emission", "EMISSAO", "XML", "SA", Map.of(), null),
                        move("end-b", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 140000), "emission"),
                        move("end-a", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 160000), "end-b"),
                        move("renew", "RENOVACAO", "BATCH", "SA", Map.of(), "end-a"))));
        var itens = importado.spec().journey();
        assertEquals(List.of("EMISSAO", "ENDOSSO", "ENDOSSO", "RENOVACAO"),
                itens.stream().map(MovementSpec::movement).toList());
        assertEquals(4, itens.stream().map(MovementSpec::id).distinct().count());
        assertEquals(140000L, ((Number) itens.get(1).options().get("premiumCents")).longValue());
        assertEquals(160000L, ((Number) itens.get(2).options().get("premiumCents")).longValue());
        assertEquals(itens.get(2).id(), itens.get(3).referenceStep());
    }

    @ParameterizedTest
    @ValueSource(strings = { "ACSA", "ACAllianz", "ACHDI", "ACZurich" })
    void allAcJsonProductsReconstructTheirSupportedEmissions(String product) throws Exception {
        var resultado = importBundle(bundle(product, List.of(
                move("emit", "EMISSAO", "JSON", product, Map.of("premiumCents", 234567, "installments", 2), null))));
        assertEquals(product, resultado.spec().product());
        assertEquals(1, resultado.spec().journey().size());
        assertEquals("JSON", resultado.spec().journey().get(0).channel());
        assertEquals(234567L, ((Number) resultado.spec().journey().get(0).options().get("premiumCents")).longValue());
    }

    @Test
    void shuffledPassoFilesRestoreDeclaredOrderAndEmissionDocPair() {
        var original = bundle("SA", List.of(move("e", "EMISSAO", "XML", "SA", Map.of(), null),
                move("d", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 150000), "e")));
        var arquivos = new ArrayList<MassaImporter.FileInput>();

        for (var passo : original.steps()) {
            for (String nome : passo.artifacts()) {
                var artefatoOriginal = original.artifacts()
                        .stream()
                        .filter(artefato -> artefato.name().equals(nome))
                        .findFirst()
                        .orElseThrow();
                int ordinal = passo.movement().equals("EMISSAO") ? 1 : 2;
                arquivos.add(new MassaImporter.FileInput("Passo " + ordinal + "/" + nome,
                        artefatoOriginal.contentBase64()));
            }
        }
        Collections.reverse(arquivos);
        var resultado = importer.load(new ScenarioImport.Request(arquivos, null, "SA"));
        assertEquals(List.of("EMISSAO", "ENDOSSO"),
                resultado.spec().journey().stream().map(MovementSpec::movement).toList());
    }

    @Test
    void multipleFilesWithoutOrderMarkersRejectRatherThanGuessOccurrenceIds() {
        var original = bundle("SA", List.of(move("z", "EMISSAO", "XML", "SA", Map.of(), null),
                move("a", "ENDOSSO", "BATCH", "SA", Map.of(), "z")));
        var arquivos = original.artifacts()
                .stream()
                .map(artefato -> new MassaImporter.FileInput(artefato.name(), artefato.contentBase64()))
                .toList();
        var erro = assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(arquivos, null, "SA")));
        assertTrue(erro.getMessage().contains("ordem"));
    }

    @Test
    void numericPhoneSanitizationPreservesBomCrlfAndUnchangedNumericLiteral() {
        String entrada = "\uFEFF{\r\n  \"CodigoSeguradora\":\"0107\",\r\n  \"ListaParcelas\":[],\r\n  \"TelefoneContato22\":11999999999,\r\n  \"ValorPremioLiquido06\":0.0\r\n}\r\n";
        var requisicao = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput("request.json",
                        Base64.getEncoder().encodeToString(entrada.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                null);
        var resultado = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(
                new Sanitizer.Input("JSON", "PropostaRequest", null, "UTF-8", requisicao.files().get(0).contentBase64())),
                List.of()));
        String saida = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(saida.contains("11999999999"));
        assertEquals(entrada.replaceFirst("11999999999", "PHONE"),
                saida.replaceFirst("(?<=TelefoneContato22\":)[0-9]+", "PHONE"));
        assertTrue(saida.startsWith("\uFEFF"));
        assertTrue(saida.contains(":0.0\r\n"));
    }

    @Test
    void importedScenarioAcceptsEditedPremiumInstallmentsAndDistinctCoverageLimits() throws Exception {
        var importado = importBundle(bundle("SA", List.of(move("edit", "EMISSAO", "XML", "SA", Map.of("premiumCents",
                123457, "installments", 3, "materialLimitCents", 7654321, "bodilyLimitCents", 8765432), null)))).spec();
        var anterior = importado.journey().get(0);
        assertEquals(7654321L, ((Number) anterior.options().get("materialLimitCents")).longValue());
        assertEquals(8765432L, ((Number) anterior.options().get("bodilyLimitCents")).longValue());
        var opcoes = new LinkedHashMap<>(anterior.options());
        opcoes.put("premiumCents", 234568);
        opcoes.put("installments", 2);
        var editado = new MovementSpec(anterior.id(), anterior.movement(), anterior.channel(), anterior.profile(),
                anterior.referenceStep(), opcoes, anterior.overrides(), anterior.mutations());
        var especificacao = new ScenarioSpec(importado.product(), importado.channel(), importado.profile(),
                importado.movements(),
                importado.seed(), importado.referenceDate(), importado.isolated(), importado.options(),
                importado.overrides(), importado.mutations(), List.of(editado));
        var regenerado = generator.generate(especificacao);
        var verificado = new Validator(catalog).validate(regenerado, true);
        assertTrue(verificado.valid(), verificado.checks().toString());
        var repetido = importBundle(regenerado).spec().journey().get(0);
        assertEquals(234568L, ((Number) repetido.options().get("premiumCents")).longValue());
        assertEquals(2L, ((Number) repetido.options().get("installments")).longValue());
        assertEquals(7654321L, ((Number) repetido.options().get("materialLimitCents")).longValue());
        assertEquals(8765432L, ((Number) repetido.options().get("bodilyLimitCents")).longValue());
    }

    @Test
    void manifestProductContradictionRejectsPayloadInsteadOfChangingProduct() throws Exception {
        var original = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA", Map.of(), null)));
        var armazenamento = new BundleStore(root);
        armazenamento.export(original);
        var saida = new java.io.ByteArrayOutputStream();

        try (var entrada = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(armazenamento.zip(original.id())));
                var zip = new java.util.zip.ZipOutputStream(saida)) {
            java.util.zip.ZipEntry entradaZip;
            while ((entradaZip = entrada.getNextEntry()) != null) {
                byte[] bytes = entrada.readAllBytes();
                if (entradaZip.getName().equals("manifest.json")) {
                    var manifesto = (com.fasterxml.jackson.databind.node.ObjectNode) Catalog.JSON.readTree(bytes);
                    ((com.fasterxml.jackson.databind.node.ObjectNode) manifesto.path("spec")).put("product", "ACZurich");
                    bytes = Catalog.JSON.writeValueAsBytes(manifesto);
                }
                zip.putNextEntry(new java.util.zip.ZipEntry(entradaZip.getName()));
                zip.write(bytes);
                zip.closeEntry();
            }
        }
        assertThrows(IllegalArgumentException.class, () -> importer.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(saida.toByteArray()), null)));
    }

    @Test
    void conflictingProposalAndPolicyReturnPremiumRejectsInsteadOfReplacingSelection() {
        var proposta = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 120000), null)));
        var politica = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 180000), null)));
        var requisicao = proposta.artifacts().stream().filter(artefato -> artefato.format().equals("XML")).findFirst()
                .orElseThrow();
        var retornado = politica.artifacts().stream().filter(artefato -> artefato.format().equals("BATCH"))
                .findFirst().orElseThrow();
        var arquivos = List.of(new MassaImporter.FileInput("Passo 1/proposta.xml", requisicao.contentBase64()),
                new MassaImporter.FileInput("Passo 1/HDI2STD_DOC.txt", retornado.contentBase64()));
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(arquivos, null, "SA")));
    }

    @Test
    void singlePositionalFileWithTwoPoliciesPreservesRecordOrder() {
        var original = bundle("SA", List.of(move("first", "EMISSAO", "XML", "SA", Map.of("premiumCents", 120000), null),
                move("second", "EMISSAO", "XML", "SA", Map.of("premiumCents", 180000), null)));
        String combinado = original.artifacts()
                .stream()
                .filter(artefato -> artefato.format().equals("BATCH"))
                .map(artefato -> new String(Base64.getDecoder().decode(artefato.contentBase64()),
                        java.nio.charset.Charset.forName(artefato.encoding())))
                .reduce("", String::concat);
        combinado = "\uFEFF" + combinado.replace("\r\n", "\n");
        var resultado = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("HDI2STD_DOC.txt",
                                Base64.getEncoder()
                                        .encodeToString(combinado.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                        null, "SA"));
        var itens = resultado.spec().journey();
        assertEquals(2, itens.size());
        assertEquals(List.of("EMISSAO", "EMISSAO"), itens.stream().map(MovementSpec::movement).toList());
        assertEquals(120000L, ((Number) itens.get(0).options().get("premiumCents")).longValue());
        assertEquals(180000L, ((Number) itens.get(1).options().get("premiumCents")).longValue());
        assertNotEquals(itens.get(0).id(), itens.get(1).id());

        for (var artefatoSelecionado : generator.generate(resultado.spec()).artifacts()) {
            String payload = new String(Base64.getDecoder().decode(artefatoSelecionado.contentBase64()),
                    java.nio.charset.StandardCharsets.UTF_8);
            assertEquals("UTF-8", artefatoSelecionado.encoding());
            assertTrue(payload.startsWith("\uFEFF"));
            assertFalse(payload.contains("\r"));
        }
    }

    @Test
    void singleEnvelopeMultiplePoliciesKeepsMixedLineEndingsAndBom() {
        var original = bundle("SA", List.of(move("first", "EMISSAO", "XML", "SA", Map.of("premiumCents", 120000), null),
                move("second", "EMISSAO", "XML", "SA", Map.of("premiumCents", 180000), null)));
        var documentos = original.artifacts()
                .stream()
                .filter(artefato -> artefato.format().equals("BATCH"))
                .map(artefato -> new String(Base64.getDecoder().decode(artefato.contentBase64()),
                        java.nio.charset.Charset.forName(artefato.encoding())))
                .toList();
        String cabecalho = documentos.get(0).substring(0, documentos.get(0).indexOf("\r\n") + 2),
                primeiro = documentos.get(0).substring(cabecalho.length(), documentos.get(0).lastIndexOf("TR")),
                segundo = documentos.get(1).substring(documentos.get(1).indexOf("\r\n") + 2);
        String combinado = "\uFEFF" + cabecalho + primeiro.replace("\r\n", "\n") + segundo.replace("\r\n", "\n");
        var resultado = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("HDI2STD_DOC.txt",
                                Base64.getEncoder()
                                        .encodeToString(combinado.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                        null, "SA"));
        assertEquals(2, resultado.spec().journey().size());

        for (var artefatoSelecionado : generator.generate(resultado.spec()).artifacts()) {
            String payload = new String(Base64.getDecoder().decode(artefatoSelecionado.contentBase64()),
                    java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(payload.startsWith("\uFEFF" + cabecalho));
            assertFalse(payload.substring(cabecalho.length() + 1).contains("\r"));
        }
    }

    @Test
    void contradictoryPassoMarkersRejectRatherThanChoosingFirst() {
        var original = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA", Map.of(), null)));
        var xml = original.artifacts().stream().filter(artefato -> artefato.format().equals("XML")).findFirst()
                .orElseThrow();
        var arquivo = new MassaImporter.FileInput("Passo 1/Passo 2/proposta.xml", xml.contentBase64());
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(List.of(arquivo), null, "SA")));
    }

    @Test
    void missingInsurerCannotBeInventedFromChosenProduct() throws Exception {
        var original = bundle("ACZurich", List.of(move("emit", "EMISSAO", "JSON", "ACZurich", Map.of(), null)));
        var json = original.artifacts().stream().filter(artefato -> artefato.format().equals("JSON")).findFirst()
                .orElseThrow();
        var corpo = (com.fasterxml.jackson.databind.node.ObjectNode) Catalog.JSON
                .readTree(Base64.getDecoder().decode(json.contentBase64()));
        corpo.remove("CodigoSeguradora");
        var arquivo = new MassaImporter.FileInput("proposal.json",
                Base64.getEncoder().encodeToString(Catalog.JSON.writeValueAsBytes(corpo)));
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(List.of(arquivo), null, "ACZurich")));
    }
}
