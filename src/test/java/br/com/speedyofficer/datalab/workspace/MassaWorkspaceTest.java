package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.support.ScenarioFixture;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MassaWorkspaceTest {

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path temporary;
    final Catalog catalog = new Catalog();
    final MassaWorkspace service = new MassaWorkspace(catalog);

    private MassaWorkspace.Workspace load(String name, String text, String contract) {
        var choice = contract == null ? null : List.of(new ZipSanitizer.Choice(1, null, null, contract, null, false));
        return service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput(name,
                        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))),
                null, null, null, null, null, false, true, choice));
    }

    @Test
    void observationsLoadAndExportLiterallyWithOriginalName() {
        var workspace = load("pasta/observacao.txt", "OK 200\r\n", null);
        assertEquals(1, workspace.cases().size());
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, null, List.of()));
        assertEquals("pasta/observacao.txt", result.files().get(0).name());
        assertEquals(workspace.files().get(0).contentBase64(), result.files().get(0).contentBase64());
    }

    @Test
    void caseSelectionDoesNotFabricateMovementForAnObservation() {
        var workspace = load("observacao.txt", "OK 200", null);
        assertEquals("ARQUIVO", workspace.cases().get(0).movements().get(0).movement());
        var field = workspace.cases().get(0).movements().get(0).groups().get(0).fields().get(0);
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, workspace.cases().get(0).id(),
                List.of(new MassaWorkspace.Edit(field.id(), "OK 201"))));
        assertEquals("OK 201",
                new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8));
    }

    @Test
    void exportRejectsUnknownOrOutdatedFields() {
        var workspace = load("observacao.txt", "OK 200", null);
        assertThrows(IllegalArgumentException.class, () -> service.export(
                new MassaWorkspace.ExportRequest(workspace, null, List.of(new MassaWorkspace.Edit("made-up", "x")))));
        var old = new MassaWorkspace.Workspace(workspace.files(), workspace.cases(), workspace.warnings(),
                workspace.report(), "old", null);
        assertThrows(IllegalArgumentException.class,
                () -> service.export(new MassaWorkspace.ExportRequest(old, null, List.of())));
    }

    @Test
    void sanitizationFailuresNeverReturnOriginals() {
        assertThrows(IllegalArgumentException.class, () -> load("unknown.txt", "personal unknown contents", null));
    }

    @Test
    void everyExportContractLoadsAndNoEditExportKeepsEveryByte() throws Exception {
        var fixtures = new MassaLoadParityTest();
        for (var profile : new ExportContracts().profiles()) {
            String format = profile.path("format").asText(), id = profile.path("id").asText();
            String text = format.equals("JSON") ? fixtures.jsonFixture(profile) : fixtures.xmlFixture(profile);
            var workspace = load("massa." + (format.equals("XML") ? "xml" : "json"), text, id);
            var result = service.export(new MassaWorkspace.ExportRequest(workspace, null, List.of()));
            assertEquals(workspace.files().get(0).contentBase64(), result.files().get(0).contentBase64(), id);
            assertFalse(workspace.cases().isEmpty(), id);
        }
    }

    @Test
    void xmlSelfClosingFieldsCanBeEditedWithoutRewritingOtherBytes() {
        var workspace = load("proposta.xml",
                "<xmlEntrada>\r\n<registro05><nomeSegurado>Célia</nomeSegurado><cidade/></registro05>\r\n</xmlEntrada>",
                null);
        var field = workspace.cases()
                .get(0)
                .movements()
                .get(0)
                .groups()
                .stream()
                .flatMap(g -> g.fields().stream())
                .filter(f -> f.name().equals("cidade"))
                .findFirst()
                .orElseThrow();
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, null,
                List.of(new MassaWorkspace.Edit(field.id(), "Cidade nova"))));
        String baseline = new String(Base64.getDecoder().decode(workspace.files().get(0).contentBase64()),
                StandardCharsets.UTF_8),
                edited = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                        StandardCharsets.UTF_8);
        assertEquals(baseline.replace("<cidade/>", "<cidade>Cidade nova</cidade>"), edited);
    }

    @Test
    void everyBatchLayoutLoadsAndNoEditExportKeepsEveryByte() {
        for (var layout : catalog.layouts()) {
            String id = layout.path("nome").asText();
            StringBuilder fixture = new StringBuilder();
            Map<String, com.fasterxml.jackson.databind.JsonNode> records = new LinkedHashMap<>();
            for (var r : layout.path("registros")) {
                records.put(r.path("codigo").asText(), r);
            }
            for (var record : records.values()) {
                String code = record.path("codigo").asText();
                int width = 0;
                for (var field : record.path("campos")) {
                    width = Math.max(width, field.path("fim").asInt());
                }
                if (code.length() != 2 && !RenewalDetails.supports(id)) {
                    continue;
                }
                String row = code + " ".repeat(width - code.length());
                if (RenewalDetails.supports(id)) {
                    row = "012345678901" + " ".repeat(74);
                }
                if (Record13Layouts.supports(id) && code.equals("05")) {
                    char[] chars = row.toCharArray();
                    "012345678901".getChars(0, 12, chars, 2);
                    chars[251] = '1';
                    row = new String(chars);
                }
                if (Record13Layouts.supports(id) && code.equals("13")) {
                    row = "13" + "012345678901" + " ".repeat(286);
                }
                fixture.append(row).append("\r\n");
            }
            String source = RenewalDetails.automatic(id)
                    ? "000000000000" + " ".repeat(74) + "\r\n" + "012345678901" + " ".repeat(74) + "\r\n"
                            + "9999999999990000003" + " ".repeat(67) + "\r\n"
                    : fixture.toString();
            String base64 = Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8));
            var choice = new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, id, false);
            var workspace = service
                    .load(new ScenarioImport.Request(List.of(new MassaImporter.FileInput("massa.txt", base64)), null,
                            null, null, null, null, false, true, List.of(choice)));
            var result = service.export(new MassaWorkspace.ExportRequest(workspace, null, List.of()));
            assertEquals(workspace.files().get(0).contentBase64(), result.files().get(0).contentBase64(), id);
        }
    }

    @Test
    void physicalXmlFieldsLinkAcrossSeparateFilesByProposal() {
        String first = "<xmlEntrada><registro05><numeroProposta05>12345678901</numeroProposta05><nomeSegurado>Célia</nomeSegurado></registro05></xmlEntrada>";
        var inputs = List.of(
                new MassaImporter.FileInput("Passo 01/proposta.xml",
                        Base64.getEncoder().encodeToString(first.getBytes(StandardCharsets.UTF_8))),
                new MassaImporter.FileInput("Passo 02/proposta.xml",
                        Base64.getEncoder().encodeToString(first.getBytes(StandardCharsets.UTF_8))));
        var workspace = service.load(new ScenarioImport.Request(inputs, null, "SA"));
        assertEquals(1, workspace.cases().size());
        assertEquals(2, workspace.cases().get(0).movements().size());
        assertEquals("12345678901", workspace.cases().get(0).proposal());
    }

    @Test
    void selectedProposalCollectsEmissionRepeatedEndorsementsAndRenewal() {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("SA",
                List.of(fixture.move("emit", "EMISSAO", "XML", "SA", Map.of(), null),
                        fixture.move("end1", "ENDOSSO", "BATCH", "SA", Map.of(), "emit"),
                        fixture.move("end2", "ENDOSSO", "BATCH", "SA", Map.of(), "end1"),
                        fixture.move("renew", "RENOVACAO", "BATCH", "SA", Map.of(), "end2")));
        var files = new ArrayList<MassaImporter.FileInput>();
        var entries = new ArrayList<ZipSanitizer.Choice>();
        for (var a : bundle.artifacts()) {
            files.add(new MassaImporter.FileInput(a.name(), a.contentBase64()));
            if (a.format().equals("BATCH")) {
                entries.add(new ZipSanitizer.Choice(files.size(), "BATCH", a.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
        }
        var workspace = service
                .load(new ScenarioImport.Request(files, null, "SA", null, null, null, false, true, entries));
        assertEquals(1, workspace.cases().size(),
                workspace.cases()
                        .stream()
                        .map(c -> c.product() + ":" + c.proposal() + ":" + c.policy() + ":"
                                + c.movements().stream().map(MassaWorkspace.Movement::movement).toList())
                        .toList()
                        .toString());
        var movements = workspace.cases().get(0).movements();
        assertEquals(List.of("EMISSAO", "ENDOSSO", "ENDOSSO", "RENOVACAO"),
                movements.stream().map(MassaWorkspace.Movement::movement).toList());
        assertEquals(2, movements.get(0).files().size());
        var exported = service
                .export(new MassaWorkspace.ExportRequest(workspace, workspace.cases().get(0).id(), List.of()));
        assertEquals(workspace.files().size(), exported.files().size());
        for (int i = 0; i < workspace.files().size(); i++) {
            assertEquals(workspace.files().get(i).contentBase64(), exported.files().get(i).contentBase64());
        }
    }

    @Test
    void carrierlessInspectionNeedsContextWithoutSanitizingAgain() {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("ACHDI",
                List.of(fixture.move("inspect", "VISTORIA", "JSON", "ACHDI", Map.of(), null)));
        var artifact = bundle.artifacts().get(0);
        var workspace = service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("vistoria.json", artifact.contentBase64())), null, "SA"));
        assertEquals("", workspace.cases().get(0).product());
        assertEquals("VISTORIA", workspace.cases().get(0).movements().get(0).movement());
        assertThrows(IllegalArgumentException.class, () -> service.resolveContext(workspace, "SA"));
        var resolved = service.resolveContext(workspace, "ACHDI");
        assertEquals("ACHDI", resolved.cases().get(0).product());
        assertEquals(workspace.files(), resolved.files());
        assertEquals(workspace.report(), resolved.report());
        var exported = service
                .export(new MassaWorkspace.ExportRequest(resolved, resolved.cases().get(0).id(), List.of()));
        assertEquals(workspace.files().get(0).contentBase64(), exported.files().get(0).contentBase64());
    }

    @Test
    void explicitCarrierCannotBeChangedByResolvingContext() {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("ACAllianz",
                List.of(fixture.move("quote", "COTACAO", "JSON", "ACAllianz", Map.of(), null)));
        var artifact = bundle.artifacts().get(0);
        var workspace = service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("cotacao.json", artifact.contentBase64())), null, "SA"));
        assertEquals("ACAllianz", workspace.cases().get(0).product());
        var resolved = service.resolveContext(workspace, "ACHDI");
        assertEquals("ACAllianz", resolved.cases().get(0).product());
        assertEquals(workspace.files(), resolved.files());
    }

    @Test
    void generatedBundleManifestLoadsOnlyVerifiedPayloads() throws Exception {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("SA", List.of(fixture.move("emit", "EMISSAO", "XML", "SA", Map.of(), null)));
        var store = new BundleStore(temporary);
        store.export(bundle);
        var workspace = service.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(store.zip(bundle.id())), null));
        assertEquals(1, workspace.cases().size());
        assertEquals(bundle.artifacts().size(), workspace.files().size());
        assertTrue(workspace.files().stream().allMatch(f -> f.name().startsWith("payloads/")));
        assertEquals(1, workspace.cases().get(0).movements().size());
        assertEquals(2, workspace.cases().get(0).movements().get(0).files().size());
    }

    @Test
    void jsonDecimalAndBooleanEditsKeepUntouchedFormatting() {
        // A deliberately inconsistent boolean amount is still a literal regression fixture.
        String text = "{\r\n  \"Documento\": {\"Automovel\": {\"Totais\": {\"PremioLiquido\":1.0,\"PremioLiquidoTotal\":true}}}\r\n}";
        var workspace = load("pedido.json", text, "SA-HDI-Request");
        var fields = workspace.cases()
                .stream()
                .flatMap(c -> c.movements().stream())
                .flatMap(m -> m.groups().stream())
                .flatMap(g -> g.fields().stream())
                .toList();
        var decimal = fields.stream().filter(f -> f.name().equals("PremioLiquido")).findFirst().orElseThrow();
        var bool = fields.stream().filter(f -> f.name().equals("PremioLiquidoTotal")).findFirst().orElseThrow();
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, null,
                List.of(new MassaWorkspace.Edit(decimal.id(), "2.50"), new MassaWorkspace.Edit(bool.id(), "false"))));
        String edited = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertEquals(text.replace("1.0", "2.50").replace("true", "false"), edited);
    }

    @Test
    void oneEmissionPlateEditsItsRequestAndDocButNotTheEndorsement() {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("SA", List.of(fixture.move("emit", "EMISSAO", "XML", "SA", Map.of(), null),
                fixture.move("end", "ENDOSSO", "BATCH", "SA", Map.of(), "emit")));
        var workspace = loadGenerated(bundle);
        var emission = workspace.cases().get(0).movements().get(0);
        var plates = emission.groups()
                .stream()
                .flatMap(g -> g.fields().stream())
                .filter(f -> f.label().equals("Placa"))
                .toList();
        assertEquals(1, plates.size());
        assertEquals(2, plates.get(0).fileCount());
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, workspace.cases().get(0).id(),
                List.of(new MassaWorkspace.Edit(plates.get(0).id(), "ABC1D23"))));
        int changed = 0;
        for (int i = 0; i < workspace.files().size(); i++) {
            var before = workspace.files().get(i);
            var after = result.files().get(i);
            if (!before.contentBase64().equals(after.contentBase64())) {
                changed++;
                assertTrue(emission.files().contains(before.id()));
                assertTrue(
                        new String(Base64.getDecoder().decode(after.contentBase64()), Charset.forName(after.encoding()))
                                .contains("ABC1D23"));
            }
        }
        assertEquals(2, changed);
    }

    @Test
    void conflictingEmissionPlateValuesStayIndependent() {
        var fixture = new ScenarioFixture();
        var bundle = fixture.bundle("SA",
                List.of(fixture.move("emit", "EMISSAO", "XML", "SA", Map.of("plate", "AAA1234"), null)));
        var files = new ArrayList<MassaImporter.FileInput>();
        var choices = new ArrayList<ZipSanitizer.Choice>();
        for (var artifact : bundle.artifacts()) {
            String bytes = artifact.contentBase64();
            if (artifact.format().equals("BATCH")) {
                String text = new String(Base64.getDecoder().decode(bytes), Charset.forName(artifact.encoding()))
                        .replace("AAA1234", "XYZ1234");
                bytes = Base64.getEncoder().encodeToString(text.getBytes(Charset.forName(artifact.encoding())));
                choices.add(new ZipSanitizer.Choice(files.size() + 1, "BATCH", artifact.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
            files.add(new MassaImporter.FileInput(artifact.name(), bytes));
        }
        var workspace = service
                .load(new ScenarioImport.Request(files, null, "SA", null, null, null, false, true, choices));
        var emission = workspace.cases().get(0).movements().get(0);
        var plates = emission.groups()
                .stream()
                .flatMap(g -> g.fields().stream())
                .filter(f -> f.label().startsWith("Placa"))
                .toList();
        assertEquals(2, plates.size());
        assertTrue(plates.stream().allMatch(f -> f.fileCount() == 1));
        assertNotEquals(plates.get(0).value(), plates.get(1).value());
        var result = service.export(new MassaWorkspace.ExportRequest(workspace, null,
                List.of(new MassaWorkspace.Edit(plates.get(0).id(), "ABC1D23"))));
        assertEquals(1, java.util.stream.IntStream.range(0, workspace.files().size())
                .filter(i -> !workspace.files().get(i).contentBase64().equals(result.files().get(i).contentBase64()))
                .count());
    }

    private MassaWorkspace.Workspace loadGenerated(Model.ScenarioBundle bundle) {
        var files = new ArrayList<MassaImporter.FileInput>();
        var choices = new ArrayList<ZipSanitizer.Choice>();
        for (var a : bundle.artifacts()) {
            files.add(new MassaImporter.FileInput(a.name(), a.contentBase64()));
            if (a.format().equals("BATCH")) {
                choices.add(new ZipSanitizer.Choice(files.size(), "BATCH", a.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
        }
        return service.load(new ScenarioImport.Request(files, null, "SA", null, null, null, false, true, choices));
    }

    @Test
    void twoProposalsSharingAQuotationKeepSeparateHistories() {
        String quote = "{\"CodigoSeguradora\":\"0046\",\"NumeroCotacaoAutocompara\":\"Qshared\",\"NumeroCalculo\":123}";
        String a = "{\"CodigoSeguradora\":\"0046\",\"NumeroProposta05\":\"111\",\"NumeroPropostaAutoCompara22\":9001,\"NumeroCotacaoAutocompara21\":\"Qshared\",\"NumeroCalculoAutocompara21\":123}";
        String b = a.replace("111", "222").replace("9001", "9002");
        var workspace = loadJson("ACHDI", List.of(quote, a, b),
                List.of("CotacaoRequest", "PropostaRequest", "PropostaRequest"));
        assertEquals(2, workspace.cases().size());
        for (var c : workspace.cases()) {
            assertEquals(List.of("COTACAO", "EMISSAO"),
                    c.movements().stream().map(MassaWorkspace.Movement::movement).toList());
        }
        var selected = workspace.cases().stream().filter(c -> c.proposal().equals("111")).findFirst().orElseThrow();
        var exported = service.export(new MassaWorkspace.ExportRequest(workspace, selected.id(), List.of()));
        assertEquals(2, exported.files().size());
        assertTrue(exported.files().stream().noneMatch(f -> f.id().equals("arquivo-3")));
    }

    @Test
    void internalProposalReferenceNeverMatchesSupplierProposalByCoincidence() {
        String proposal = "{\"CodigoSeguradora\":\"0046\",\"NumeroProposta05\":\"111\",\"NumeroPropostaAutoCompara22\":9001}";
        String unrelated = "{\"NumeroPropostaAutocompara\":111}";
        var workspace = loadJson("ACHDI", List.of(proposal, unrelated), List.of("PropostaRequest", "VistoriaRequest"));
        assertEquals(2, workspace.cases().size());
        var related = loadJson("ACHDI", List.of(proposal, unrelated.replace("111", "9001")),
                List.of("PropostaRequest", "VistoriaRequest"));
        assertEquals(1, related.cases().size());
        assertEquals(2, related.cases().get(0).movements().size());
    }

    @Test
    void indexOnlyChoiceFallsBackToInspectionAndWrongChoiceFailsSafely() {
        var input = new MassaImporter.FileInput("observacao.txt",
                Base64.getEncoder().encodeToString("OK 200".getBytes(StandardCharsets.UTF_8)));
        var emptyChoice = new ZipSanitizer.Choice(1, null, null, null, null, false);
        assertEquals(1, service.load(new ScenarioImport.Request(List.of(input), null, null, null, null, null, false,
                true, List.of(emptyChoice))).files().size());
        var wrong = new ZipSanitizer.Choice(1, null, null, null, "SA-TProcesso", false);
        assertThrows(IllegalArgumentException.class, () -> service.load(
                new ScenarioImport.Request(List.of(input), null, null, null, null, null, false, true, List.of(wrong))));
    }

    private MassaWorkspace.Workspace loadJson(String product, List<String> contents, List<String> contracts) {
        var files = new ArrayList<MassaImporter.FileInput>();
        var choices = new ArrayList<ZipSanitizer.Choice>();
        for (int i = 0; i < contents.size(); i++) {
            files.add(new MassaImporter.FileInput("Passo " + (i + 1) + "/massa.json",
                    Base64.getEncoder().encodeToString(contents.get(i).getBytes(StandardCharsets.UTF_8))));
            choices.add(new ZipSanitizer.Choice(i + 1, "JSON", "UTF-8", contracts.get(i), null, false));
        }
        return service.load(new ScenarioImport.Request(files, null, product, null, null, null, false, true, choices));
    }

    @Test
    void renewalFullPreviousPolicyWinsAcrossBranchesAndWrongReferencesStayWrong() {
        var fixture = new ScenarioFixture();
        for (boolean wrong : List.of(false, true)) {
            var bundle = fixture.bundle("SA",
                    List.of(fixture.move("emit", "EMISSAO", "XML", "SA",
                            Map.of("branch", "001", "policyNumber", "000111"), null),
                            fixture.move("renew", "RENOVACAO", "BATCH", "SA",
                                    Map.of("branch", wrong ? "001" : "003", "policyNumber", "000222"), "emit")));
            var artifacts = new ArrayList<Model.Artifact>();
            for (var artifact : bundle.artifacts()) {
                if (artifact.movement().equals("RENOVACAO")) {
                    artifact = replaceBatchField(artifact, "codigoDaSucursal", wrong ? "000001" : "000003");
                    artifact = replaceBatchField(artifact, "apoliceAnterior", "000111");
                    artifact = replaceBatchField(artifact, "numeroApoliceAnterior",
                            wrong ? "04009904999999" : "04001904000111");
                }
                artifacts.add(artifact);
            }
            var modified = new Model.ScenarioBundle(bundle.id(), bundle.spec(), bundle.resolved(), bundle.steps(),
                    List.copyOf(artifacts), bundle.warnings(), bundle.catalogHash());
            var workspace = loadGenerated(modified);
            if (wrong) {
                assertEquals(2, workspace.cases().size(),
                        "An intentionally wrong full reference must not be repaired using the short reference");
            } else {
                assertEquals(1, workspace.cases().size(),
                        "Renewal must refer to the original branch in its full previous-policy field");
                assertEquals(List.of("EMISSAO", "RENOVACAO"),
                        workspace.cases().get(0).movements().stream().map(MassaWorkspace.Movement::movement).toList());
            }
        }
    }

    private Model.Artifact replaceBatchField(Model.Artifact artifact, String name, String value) {
        var definition = catalog.layout("SA-TProcessamentoTipado1589Apolice")
                .path("registros")
                .findValues("campos")
                .stream()
                .flatMap(n -> {
                    var list = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
                    n.forEach(list::add);
                    return list.stream();
                })
                .filter(f -> f.path("nome").asText().equals(name))
                .findFirst()
                .orElseThrow();
        int from = definition.path("inicio").asInt() - 1, to = definition.path("fim").asInt();
        String text = new String(Base64.getDecoder().decode(artifact.contentBase64()),
                Charset.forName(artifact.encoding()));
        var matcher = java.util.regex.Pattern.compile("(?m)^CT[^\\r\\n]*").matcher(text);
        var patches = new ArrayList<LiteralPatcher.Patch>();
        while (matcher.find()) {
            patches.add(new LiteralPatcher.Patch(matcher.start() + from, matcher.start() + to,
                    value + " ".repeat(to - from - value.length())));
        }
        String bytes = Base64.getEncoder()
                .encodeToString(LiteralPatcher.apply(text, patches).getBytes(Charset.forName(artifact.encoding())));
        return new Model.Artifact(artifact.name(), artifact.movement(), artifact.direction(), artifact.format(),
                artifact.encoding(), artifact.sha256(), artifact.baseSha256(), bytes, bytes, artifact.mutations());
    }
}
