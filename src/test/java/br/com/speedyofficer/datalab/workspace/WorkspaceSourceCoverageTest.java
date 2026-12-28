package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Independent expected movement tables from active Delphi branches, not catalog cross-products. */
class WorkspaceSourceCoverageTest {

    @Test
    void generatedSourceBoundariesLoadWithTheirActualMovementAcrossAllFiveProducts() {
        Catalog catalog = new Catalog();
        var checks = new ArrayList<org.junit.jupiter.api.function.Executable>();
        for (String product : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            for (String movement : List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA")) {
                checks.add(() -> generatedBoundary(catalog, product, "JSON", movement));
            }
        }
        for (String product : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movement : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                checks.add(() -> generatedBoundary(catalog, product, "BATCH", movement));
            }
        }
        checks.add(() -> generatedBoundary(catalog, "SA", "XML", "EMISSAO"));
        assertAll("45 source-valid product/format/movement boundaries", checks);
    }

    @Test
    void untouchedGeneratorOutputsHaveSourceMovementAndLiteralWorkspaceRoundTrip() {
        Catalog catalog = new Catalog();
        var checks = new ArrayList<org.junit.jupiter.api.function.Executable>();
        for (String product : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            for (String movement : List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA")) {
                checks.add(() -> generatedBoundary(catalog, product, "JSON", movement, false));
            }
        }
        for (String product : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movement : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                checks.add(() -> generatedBoundary(catalog, product, "BATCH", movement, false));
            }
        }
        checks.add(() -> generatedBoundary(catalog, "SA", "XML", "EMISSAO", false));
        assertAll("45 untouched Generator boundaries", checks);
    }

    private void generatedBoundary(Catalog catalog, String product, String channel, String movement) {
        generatedBoundary(catalog, product, channel, movement, true);
    }

    private void generatedBoundary(Catalog catalog, String product, String channel, String movement,
            boolean patchSourceOperation) {
        String context = product + "/" + channel + "/" + movement;
        String profile = product.equals("SA") ? "RCF" : "PADRAO";
        var options = new HashMap<String, Object>();
        options.put("premiumCents", 123457);
        options.put("installments", 3);
        if (List.of("ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO").contains(movement)) {
            options.put("existingPolicy", "04.001.904.000001");
        }
        var occurrence = new Model.MovementSpec("source", movement, channel, profile, null, options, Map.of(),
                List.of());
        var spec = new Model.ScenarioSpec(product, channel, profile, List.of(movement), 1589,
                java.time.LocalDate.of(2026, 10, 8), true, Map.of(), Map.of(), List.of(), List.of(occurrence));
        var generated = new Generator(catalog).generate(spec);
        var artifact = generated.artifacts()
                .stream()
                .filter(a -> a.format().equals(channel) && a.movement().equals(movement)
                        && (!channel.equals("BATCH") || a.direction().equals("VOLTA")))
                .findFirst()
                .orElseThrow(() -> new AssertionError(context + ": missing source artifact"));
        String content = artifact.contentBase64();
        List<ZipSanitizer.Choice> choices = null;
        if (channel.equals("BATCH")) {
            String layout = catalog.layoutFor(product, movement, "VOLTA");
            String text = new String(Base64.getDecoder().decode(content),
                    java.nio.charset.Charset.forName(artifact.encoding()));
            if (patchSourceOperation && List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO").contains(movement)) {
                text = sourceOperation(catalog, layout, product, movement, text);
            }
            content = Base64.getEncoder()
                    .encodeToString(text.getBytes(java.nio.charset.Charset.forName(artifact.encoding())));
            choices = List.of(new ZipSanitizer.Choice(1, "BATCH", artifact.encoding(), null, layout, false));
        }
        // VistoriaRequest has no carrier field; CrivoRequest does, under the alias Seguradora.
        String productContext = movement.equals("VISTORIA") ? product : "SA";
        var request = new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput(
                        "passo1." + (channel.equals("BATCH") ? "txt" : channel.toLowerCase()), content)),
                null, productContext, 1589L, java.time.LocalDate.of(2026, 10, 8), null, false, true, choices);
        var service = new MassaWorkspace(catalog);
        var workspace = service.load(request);
        if (movement.equals("VISTORIA")) {
            var opaqueRequest = new ScenarioImport.Request(request.files(), null, "SA", request.seed(),
                    request.referenceDate(), null, false, true, choices);
            var unresolved = service.load(opaqueRequest);
            assertTrue(unresolved.cases().stream().allMatch(c -> c.product().isEmpty()),
                    context + ": insurer-free source cannot establish an unsupported SA context");
            var resolved = service.resolveContext(unresolved, product);
            assertTrue(resolved.cases().stream().allMatch(c -> c.product().equals(product)),
                    context + ": explicit compatible product must resolve an opaque source");
            assertEquals(unresolved.files(), resolved.files(),
                    context + ": resolving context must not sanitize or rewrite again");
        } else if (channel.equals("JSON")) {
            String contrary = product.equals("ACZurich") ? "ACHDI" : "ACZurich";
            var resolved = service.resolveContext(workspace, contrary);
            assertTrue(resolved.cases().stream().anyMatch(c -> c.product().equals(product)),
                    context + ": source carrier must win over contrary context");
            assertEquals(workspace.files(), resolved.files(), context + ": carrier reanalysis must not rewrite bytes");
        }
        assertTrue(workspace.cases().stream().anyMatch(c -> c.product().equals(product)),
                context + ": product context must not override insurer identity");
        assertTrue(workspace.cases()
                .stream()
                .flatMap(c -> c.movements().stream())
                .anyMatch(m -> m.movement().equals(movement)), context + ": semantic movement missing");
        assertTrue(workspace.cases()
                .stream()
                .flatMap(c -> c.movements().stream())
                .flatMap(m -> m.groups().stream())
                .mapToInt(g -> g.fields().size())
                .sum() > 0, context + ": no field view");
        var exported = service.export(new MassaWorkspace.ExportRequest(workspace, null, List.of()));
        assertEquals(workspace.files(), exported.files(),
                context + ": no-edit export must preserve sanitized source bytes, names and encodings");
    }

    private String sourceOperation(Catalog catalog, String layout, String product, String movement, String text) {
        String code = product.equals("ACAllianz") ? switch (movement) {
            case "ENDOSSO" -> "9";
            case "CANCELAMENTO" -> "12";
            case "RENOVACAO" -> "15";
            default -> "1";
        } : switch (movement) {
            case "ENDOSSO" -> "3";
            case "CANCELAMENTO" -> "5";
            case "RENOVACAO" -> "2";
            default -> "1";
        };
        // Patch the active partner code, independently of Generator's historical defaults.
        for (var record : catalog.layout(layout).path("registros")) {
            for (var field : record.path("campos")) {
                String name = WorkspaceFieldPresentation.normal(field.path("nome").asText());
                if (!name.startsWith(product.equals("ACAllianz") ? "codigooperacaoorigem" : "codigodotipodecontrato")) {
                    continue;
                }
                int start = field.path("inicio").asInt() - 1, end = field.path("fim").asInt();
                String value = "0".repeat(Math.max(0, end - start - code.length())) + code;
                var pattern = java.util.regex.Pattern.compile(
                        "(?m)^" + java.util.regex.Pattern.quote(record.path("codigo").asText()) + "[^\\r\\n]*");
                var matcher = pattern.matcher(text);
                var patches = new ArrayList<LiteralPatcher.Patch>();
                while (matcher.find()) {
                    patches.add(new LiteralPatcher.Patch(matcher.start() + start, matcher.start() + end, value));
                }
                return LiteralPatcher.apply(text, patches);
            }
        }
        throw new AssertionError(layout + ": source operation field missing");
    }

    @Test
    void hdiSantanderPolicyOperationsHaveSourceMeaningAndUnknownIsNotEmission() {
        // UProcessamentoTipado1589/6572: contract 1 emission, 2 renewal, 3/6 endorsement, 5 cancel.
        var expected = Map.of("1", "EMISSAO", "2", "RENOVACAO", "3", "ENDOSSO", "5", "CANCELAMENTO", "6", "ENDOSSO");
        for (String product : List.of("SA", "ACSA", "ACHDI")) {
            String layout = product + "-TProcessamentoTipado" + (product.equals("SA") ? "1589" : "6572") + "Apolice";
            expected.forEach((code, movement) -> assertEquals(movement, WorkspaceMovementRules.batch(product, layout,
                    "CT", Map.of("Codigo do Tipo de Contrato", "000" + code)), product + ":" + code));
            assertEquals("ARQUIVO", WorkspaceMovementRules.batch(product, layout, "CT", Map.of()));
            for (String code : List.of("0", "4", "9", "999")) {
                assertEquals("ARQUIVO",
                        WorkspaceMovementRules.batch(product, layout, "CT", Map.of("tipoContrato", code)),
                        product + ":" + code);
            }
        }
    }

    @Test
    void allianzOperationsAreNotSantanderContractCodes() {
        // Allianz active origin codes: 1, 9/10/11, 12, 15; code 2 is not renewal here.
        var expected = Map.of("1", "EMISSAO", "9", "ENDOSSO", "10", "ENDOSSO", "11", "ENDOSSO", "12", "CANCELAMENTO",
                "15", "RENOVACAO");
        expected.forEach((code, movement) -> assertEquals(movement, WorkspaceMovementRules.batch("ACAllianz",
                "ACAllianz-TProcessamentoTipado5177Apolice", "05", Map.of("codigoOperacaoOrigem05", code))));
        for (String code : List.of("2", "3", "5", "6", "99")) {
            assertEquals("ARQUIVO", WorkspaceMovementRules.batch("ACAllianz",
                    "ACAllianz-TProcessamentoTipado5177Apolice", "05", Map.of("codigoOperacaoOrigem", code)));
        }
    }

    @Test
    void financialAndRefusalRecordsHaveDifferentMeaningFromPolicyRoots() {
        // UProcessamentoTipado5177.pas: financial 05 (436) and 15 (477).
        String financial = "ACAllianz-TProcessamentoTipado5177ParcelaComissao";
        assertEquals("COMISSAO", WorkspaceMovementRules.batch("ACAllianz", financial, "05", Map.of()));
        assertEquals("PARCELA", WorkspaceMovementRules.batch("ACAllianz", financial, "15", Map.of()));
        assertEquals("ARQUIVO", WorkspaceMovementRules.batch("ACAllianz", financial, "01", Map.of()));
        assertEquals("RECUSA", WorkspaceMovementRules.batch("ACHDI", "ACHDI-TProcessamentoTipado6572PropostasRecusadas",
                "CE", Map.of()));
        assertEquals("PARCELA",
                WorkspaceMovementRules.batch("SA", "SA-TProcessamentoTipado1589Parcela", "P2", Map.of()));
        assertEquals("COMISSAO",
                WorkspaceMovementRules.batch("SA", "SA-TProcessamentoTipado1589Comissao", "C4", Map.of()));
    }

    @Test
    void actualHeaderlessRenewalLoadsAndExportsAsEightySixBytesWithoutFakeRecordCode() {
        // Active TProcessoRenovacao.Detalhe: SA UProcessamento.pas6831+, AC6908+.
        Catalog catalog = new Catalog();
        String layout = "SA-TProcessoRenovacao";
        assertTrue(RenewalDetails.supports(layout));
        String row = "012345678901" + String.format("%-30s", "04.001.904.000001") + "01"
                + String.format("%-20s", "11144477735") + "0001" + "0002" + "1589" + "0000000000";
        assertEquals(86, row.length());
        assertTrue(RenewalDetails.matches(layout, row));
        var request = new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("renovacao.txt",
                        Base64.getEncoder().encodeToString((row + "\r\n").getBytes(StandardCharsets.UTF_8)))),
                null, "SA", 1589L, java.time.LocalDate.of(2026, 10, 8), null, false, true,
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, layout, false)));
        var service = new MassaWorkspace(catalog);
        var workspace = service.load(request);
        assertEquals(1, workspace.cases().size());
        assertEquals("RENOVACAO", workspace.cases().get(0).movements().get(0).movement());
        var exported = service.export(new MassaWorkspace.ExportRequest(workspace, null, List.of()));
        assertEquals(workspace.files().get(0).contentBase64(), exported.files().get(0).contentBase64());
        String actual = new String(Base64.getDecoder().decode(exported.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertEquals(86, actual.stripTrailing().length());
        assertTrue(actual.endsWith("\r\n"));
    }
}
