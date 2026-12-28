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
        var outer = ExportContracts.parse(new String(Base64.getDecoder().decode(original.contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8));
        String inner = outer.getElementsByTagName("xmlEntrada").item(0).getTextContent();
        inner = inner.replaceFirst("<nomeRazaoSocial10>[^<]*</nomeRazaoSocial10>",
                "<nomeRazaoSocial10>José Teste</nomeRazaoSocial10>");
        inner = inner.replace("</registro28CoCorretorAssemelhado>",
                "<codCorretorSusepDemais28>000123</codCorretorSusepDemais28><percentualComissaoDemais28>2000000000</percentualComissaoDemais28></registro28CoCorretorAssemelhado>");
        String xml = (encoding.equals("UTF-8") ? "\uFEFF" : "") + "<?xml version=\"1.0\" encoding=\"" + encoding
                + "\"?>\r\n" + inner.replace("</xmlEntrada>", "\r\n</xmlEntrada>\r\n");
        var charset = java.nio.charset.Charset.forName(encoding);
        String content = Base64.getEncoder().encodeToString(xml.getBytes(charset));
        var sanitized = new MassaImporter(catalog)
                .load(new MassaImporter.Request(List.of(new MassaImporter.FileInput("proposta.xml", content)), null))
                .files()
                .get(0);
        assertEquals(charset.name(), sanitized.encoding());
        String text = new String(Base64.getDecoder().decode(sanitized.contentBase64()), charset);
        assertTrue(text.contains("encoding=\"" + encoding + "\""));
        assertTrue(text.endsWith("\r\n</xmlEntrada>\r\n"));
        assertEquals(encoding.equals("UTF-8"), text.startsWith("\uFEFF"));
        assertFalse(text.contains("José Teste"));
        var loaded = importer.load(
                new ScenarioImport.Request(List.of(new MassaImporter.FileInput("proposta.xml", content)), null, "SA"));
        assertEquals("000123", loaded.spec().journey().get(0).overrides().get("xml.codCorretorSusepDemais28"));
        assertEquals("2000000000", loaded.spec().journey().get(0).overrides().get("xml.percentualComissaoDemais28"));
        var template = (Map<?, ?>) ((List<?>) loaded.spec().journey().get(0).options().get("__sourceArtifacts")).get(0);
        var generated = generator.generate(loaded.spec()).artifacts().get(0);
        assertEquals(charset.name(), generated.encoding());
        assertEquals(template.get("contentBase64"), generated.contentBase64());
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
        var request = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 120000), null)));
        var response = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "898765432109", "premiumCents", 120000), null)));
        var xml = request.artifacts().stream().filter(a -> a.format().equals("XML")).findFirst().orElseThrow();
        var doc = response.artifacts().stream().filter(a -> a.format().equals("BATCH")).findFirst().orElseThrow();
        var result = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("Passo 1/proposta.xml", xml.contentBase64()),
                                new MassaImporter.FileInput("Passo 2/HDI2STD_DOC.txt", doc.contentBase64())),
                        null, "SA"));
        assertEquals(1, result.spec().journey().size());
        var item = result.spec().journey().get(0);
        var templates = (List<?>) item.options().get("__sourceArtifacts");
        assertEquals(2, templates.size());
        var regenerated = generator.generate(result.spec());
        for (int i = 0; i < 2; i++) {
            assertEquals(((Map<?, ?>) templates.get(i)).get("contentBase64"),
                    regenerated.artifacts().get(i).contentBase64());
        }
    }

    ScenarioImport.Result importBundle(ScenarioBundle bundle) throws Exception {
        var store = new BundleStore(root);
        store.export(bundle);
        return importer.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(store.zip(bundle.id())), null));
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
        var imported = importBundle(original);
        var journey = imported.spec().journey();
        assertEquals(List.of("EMISSAO", "ENDOSSO"), journey.stream().map(MovementSpec::movement).toList());
        assertEquals(2, journey.size());
        assertEquals(List.of("z-last", "a-first"), journey.stream().map(MovementSpec::id).toList());
        assertEquals("XML", journey.get(0).channel());
        assertEquals(123457L, ((Number) journey.get(0).options().get("premiumCents")).longValue());
        assertEquals(3, ((Number) journey.get(0).options().get("installments")).intValue());
        assertEquals("2", journey.get(0).options().get("personType").toString());
        assertEquals(journey.get(0).id(), journey.get(1).referenceStep());
        String restored = Catalog.JSON.writeValueAsString(imported.spec());
        assertFalse(restored.contains("ABC1D23"));
        var identity = (Map<?, ?>) original.resolved().get("z-last.identity");
        assertNotNull(identity);
        assertFalse(restored.contains(identity.get("cpf").toString()),
                journey.stream()
                        .flatMap(item -> item.overrides().entrySet().stream())
                        .filter(entry -> entry.getValue().toString().equals(identity.get("cpf").toString()))
                        .map(Map.Entry::getKey)
                        .toList()
                        .toString());
        assertTrue(new Validator(catalog).validate(generator.generate(imported.spec()), true).valid());
    }

    @Test
    void repeatedEndossosAndRenewalReferenceRemainIndependent() throws Exception {
        var imported = importBundle(bundle("SA",
                List.of(move("emission", "EMISSAO", "XML", "SA", Map.of(), null),
                        move("end-b", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 140000), "emission"),
                        move("end-a", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 160000), "end-b"),
                        move("renew", "RENOVACAO", "BATCH", "SA", Map.of(), "end-a"))));
        var items = imported.spec().journey();
        assertEquals(List.of("EMISSAO", "ENDOSSO", "ENDOSSO", "RENOVACAO"),
                items.stream().map(MovementSpec::movement).toList());
        assertEquals(4, items.stream().map(MovementSpec::id).distinct().count());
        assertEquals(140000L, ((Number) items.get(1).options().get("premiumCents")).longValue());
        assertEquals(160000L, ((Number) items.get(2).options().get("premiumCents")).longValue());
        assertEquals(items.get(2).id(), items.get(3).referenceStep());
    }

    @ParameterizedTest
    @ValueSource(strings = { "ACSA", "ACAllianz", "ACHDI", "ACZurich" })
    void allAcJsonProductsReconstructTheirSupportedEmissions(String product) throws Exception {
        var result = importBundle(bundle(product, List.of(
                move("emit", "EMISSAO", "JSON", product, Map.of("premiumCents", 234567, "installments", 2), null))));
        assertEquals(product, result.spec().product());
        assertEquals(1, result.spec().journey().size());
        assertEquals("JSON", result.spec().journey().get(0).channel());
        assertEquals(234567L, ((Number) result.spec().journey().get(0).options().get("premiumCents")).longValue());
    }

    @Test
    void shuffledPassoFilesRestoreDeclaredOrderAndEmissionDocPair() {
        var original = bundle("SA", List.of(move("e", "EMISSAO", "XML", "SA", Map.of(), null),
                move("d", "ENDOSSO", "BATCH", "SA", Map.of("premiumCents", 150000), "e")));
        var files = new ArrayList<MassaImporter.FileInput>();
        for (var step : original.steps()) {
            for (String name : step.artifacts()) {
                var artifact = original.artifacts()
                        .stream()
                        .filter(a -> a.name().equals(name))
                        .findFirst()
                        .orElseThrow();
                int ordinal = step.movement().equals("EMISSAO") ? 1 : 2;
                files.add(new MassaImporter.FileInput("Passo " + ordinal + "/" + name, artifact.contentBase64()));
            }
        }
        Collections.reverse(files);
        var result = importer.load(new ScenarioImport.Request(files, null, "SA"));
        assertEquals(List.of("EMISSAO", "ENDOSSO"),
                result.spec().journey().stream().map(MovementSpec::movement).toList());
    }

    @Test
    void multipleFilesWithoutOrderMarkersRejectRatherThanGuessOccurrenceIds() {
        var original = bundle("SA", List.of(move("z", "EMISSAO", "XML", "SA", Map.of(), null),
                move("a", "ENDOSSO", "BATCH", "SA", Map.of(), "z")));
        var files = original.artifacts()
                .stream()
                .map(a -> new MassaImporter.FileInput(a.name(), a.contentBase64()))
                .toList();
        var error = assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(files, null, "SA")));
        assertTrue(error.getMessage().contains("ordem"));
    }

    @Test
    void numericPhoneSanitizationPreservesBomCrlfAndUnchangedNumericLiteral() {
        String input = "\uFEFF{\r\n  \"CodigoSeguradora\":\"0107\",\r\n  \"ListaParcelas\":[],\r\n  \"TelefoneContato22\":11999999999,\r\n  \"ValorPremioLiquido06\":0.0\r\n}\r\n";
        var request = new MassaImporter.Request(
                List.of(new MassaImporter.FileInput("request.json",
                        Base64.getEncoder().encodeToString(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                null);
        var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(
                new Sanitizer.Input("JSON", "PropostaRequest", null, "UTF-8", request.files().get(0).contentBase64())),
                List.of()));
        String output = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(output.contains("11999999999"));
        assertEquals(input.replaceFirst("11999999999", "PHONE"),
                output.replaceFirst("(?<=TelefoneContato22\":)[0-9]+", "PHONE"));
        assertTrue(output.startsWith("\uFEFF"));
        assertTrue(output.contains(":0.0\r\n"));
    }

    @Test
    void importedScenarioAcceptsEditedPremiumInstallmentsAndDistinctCoverageLimits() throws Exception {
        var imported = importBundle(bundle("SA", List.of(move("edit", "EMISSAO", "XML", "SA", Map.of("premiumCents",
                123457, "installments", 3, "materialLimitCents", 7654321, "bodilyLimitCents", 8765432), null)))).spec();
        var prior = imported.journey().get(0);
        assertEquals(7654321L, ((Number) prior.options().get("materialLimitCents")).longValue());
        assertEquals(8765432L, ((Number) prior.options().get("bodilyLimitCents")).longValue());
        var options = new LinkedHashMap<>(prior.options());
        options.put("premiumCents", 234568);
        options.put("installments", 2);
        var edited = new MovementSpec(prior.id(), prior.movement(), prior.channel(), prior.profile(),
                prior.referenceStep(), options, prior.overrides(), prior.mutations());
        var spec = new ScenarioSpec(imported.product(), imported.channel(), imported.profile(), imported.movements(),
                imported.seed(), imported.referenceDate(), imported.isolated(), imported.options(),
                imported.overrides(), imported.mutations(), List.of(edited));
        var regenerated = generator.generate(spec);
        var checked = new Validator(catalog).validate(regenerated, true);
        assertTrue(checked.valid(), checked.checks().toString());
        var again = importBundle(regenerated).spec().journey().get(0);
        assertEquals(234568L, ((Number) again.options().get("premiumCents")).longValue());
        assertEquals(2L, ((Number) again.options().get("installments")).longValue());
        assertEquals(7654321L, ((Number) again.options().get("materialLimitCents")).longValue());
        assertEquals(8765432L, ((Number) again.options().get("bodilyLimitCents")).longValue());
    }

    @Test
    void manifestProductContradictionRejectsPayloadInsteadOfChangingProduct() throws Exception {
        var original = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA", Map.of(), null)));
        var store = new BundleStore(root);
        store.export(original);
        var output = new java.io.ByteArrayOutputStream();
        try (var input = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(store.zip(original.id())));
                var zip = new java.util.zip.ZipOutputStream(output)) {
            java.util.zip.ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                byte[] bytes = input.readAllBytes();
                if (entry.getName().equals("manifest.json")) {
                    var manifest = (com.fasterxml.jackson.databind.node.ObjectNode) Catalog.JSON.readTree(bytes);
                    ((com.fasterxml.jackson.databind.node.ObjectNode) manifest.path("spec")).put("product", "ACZurich");
                    bytes = Catalog.JSON.writeValueAsBytes(manifest);
                }
                zip.putNextEntry(new java.util.zip.ZipEntry(entry.getName()));
                zip.write(bytes);
                zip.closeEntry();
            }
        }
        assertThrows(IllegalArgumentException.class, () -> importer.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(output.toByteArray()), null)));
    }

    @Test
    void conflictingProposalAndPolicyReturnPremiumRejectsInsteadOfReplacingSelection() {
        var proposal = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 120000), null)));
        var policy = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA",
                Map.of("proposal", "812345678901", "premiumCents", 180000), null)));
        var request = proposal.artifacts().stream().filter(a -> a.format().equals("XML")).findFirst().orElseThrow();
        var returned = policy.artifacts().stream().filter(a -> a.format().equals("BATCH")).findFirst().orElseThrow();
        var files = List.of(new MassaImporter.FileInput("Passo 1/proposta.xml", request.contentBase64()),
                new MassaImporter.FileInput("Passo 1/HDI2STD_DOC.txt", returned.contentBase64()));
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(files, null, "SA")));
    }

    @Test
    void singlePositionalFileWithTwoPoliciesPreservesRecordOrder() {
        var original = bundle("SA", List.of(move("first", "EMISSAO", "XML", "SA", Map.of("premiumCents", 120000), null),
                move("second", "EMISSAO", "XML", "SA", Map.of("premiumCents", 180000), null)));
        String joined = original.artifacts()
                .stream()
                .filter(a -> a.format().equals("BATCH"))
                .map(a -> new String(Base64.getDecoder().decode(a.contentBase64()),
                        java.nio.charset.Charset.forName(a.encoding())))
                .reduce("", String::concat);
        joined = "\uFEFF" + joined.replace("\r\n", "\n");
        var result = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("HDI2STD_DOC.txt",
                                Base64.getEncoder()
                                        .encodeToString(joined.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                        null, "SA"));
        var items = result.spec().journey();
        assertEquals(2, items.size());
        assertEquals(List.of("EMISSAO", "EMISSAO"), items.stream().map(MovementSpec::movement).toList());
        assertEquals(120000L, ((Number) items.get(0).options().get("premiumCents")).longValue());
        assertEquals(180000L, ((Number) items.get(1).options().get("premiumCents")).longValue());
        assertNotEquals(items.get(0).id(), items.get(1).id());
        for (var artifact : generator.generate(result.spec()).artifacts()) {
            String payload = new String(Base64.getDecoder().decode(artifact.contentBase64()),
                    java.nio.charset.StandardCharsets.UTF_8);
            assertEquals("UTF-8", artifact.encoding());
            assertTrue(payload.startsWith("\uFEFF"));
            assertFalse(payload.contains("\r"));
        }
    }

    @Test
    void singleEnvelopeMultiplePoliciesKeepsMixedLineEndingsAndBom() {
        var original = bundle("SA", List.of(move("first", "EMISSAO", "XML", "SA", Map.of("premiumCents", 120000), null),
                move("second", "EMISSAO", "XML", "SA", Map.of("premiumCents", 180000), null)));
        var docs = original.artifacts()
                .stream()
                .filter(a -> a.format().equals("BATCH"))
                .map(a -> new String(Base64.getDecoder().decode(a.contentBase64()),
                        java.nio.charset.Charset.forName(a.encoding())))
                .toList();
        String header = docs.get(0).substring(0, docs.get(0).indexOf("\r\n") + 2),
                first = docs.get(0).substring(header.length(), docs.get(0).lastIndexOf("TR")),
                second = docs.get(1).substring(docs.get(1).indexOf("\r\n") + 2);
        String joined = "\uFEFF" + header + first.replace("\r\n", "\n") + second.replace("\r\n", "\n");
        var result = importer
                .load(new ScenarioImport.Request(
                        List.of(new MassaImporter.FileInput("HDI2STD_DOC.txt",
                                Base64.getEncoder()
                                        .encodeToString(joined.getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
                        null, "SA"));
        assertEquals(2, result.spec().journey().size());
        for (var artifact : generator.generate(result.spec()).artifacts()) {
            String payload = new String(Base64.getDecoder().decode(artifact.contentBase64()),
                    java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(payload.startsWith("\uFEFF" + header));
            assertFalse(payload.substring(header.length() + 1).contains("\r"));
        }
    }

    @Test
    void contradictoryPassoMarkersRejectRatherThanChoosingFirst() {
        var original = bundle("SA", List.of(move("emit", "EMISSAO", "XML", "SA", Map.of(), null)));
        var xml = original.artifacts().stream().filter(a -> a.format().equals("XML")).findFirst().orElseThrow();
        var file = new MassaImporter.FileInput("Passo 1/Passo 2/proposta.xml", xml.contentBase64());
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(List.of(file), null, "SA")));
    }

    @Test
    void missingInsurerCannotBeInventedFromChosenProduct() throws Exception {
        var original = bundle("ACZurich", List.of(move("emit", "EMISSAO", "JSON", "ACZurich", Map.of(), null)));
        var json = original.artifacts().stream().filter(a -> a.format().equals("JSON")).findFirst().orElseThrow();
        var body = (com.fasterxml.jackson.databind.node.ObjectNode) Catalog.JSON
                .readTree(Base64.getDecoder().decode(json.contentBase64()));
        body.remove("CodigoSeguradora");
        var file = new MassaImporter.FileInput("proposal.json",
                Base64.getEncoder().encodeToString(Catalog.JSON.writeValueAsBytes(body)));
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(List.of(file), null, "ACZurich")));
    }
}
