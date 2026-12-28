package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Workspace;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Analysis;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.archive;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.error;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.manifestPayloads;

final class WorkspaceLoader {

    private final Catalog catalog;
    private final WorkspaceAnalyzer analyzer;

    WorkspaceLoader(Catalog catalog, WorkspaceAnalyzer analyzer) {
        this.catalog = catalog;
        this.analyzer = analyzer;
    }

    Workspace resolveContext(Workspace workspace, String product) {
        if (workspace == null || !catalog.hash().equals(workspace.catalogHash())) {
            throw error("Carregue a massa com o catalogo atual");
        }
        JsonNode capability = catalog.product(product);
        Analysis prior = analyzer.analyze(workspace.files(), workspace.productContext());
        if (prior.parts().stream().anyMatch(p -> p.product.isBlank() && p.movement.equals("VISTORIA"))) {
            boolean supports = false;
            for (JsonNode movement : capability.path("movements")) {
                if (movement.asText().equals("VISTORIA")) {
                    supports = true;
                }
            }
            if (!supports) {
                throw error("O produto escolhido nao suporta vistoria JSON");
            }
        }
        var analysis = analyzer.analyze(workspace.files(), product);
        var warnings = new ArrayList<>(workspace.warnings());
        warnings.removeIf(w -> w.equals(
                "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora."));
        if (analysis.parts().stream().anyMatch(p -> p.product.isBlank())) {
            warnings.add(
                    "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora.");
        }
        return new Workspace(workspace.files(), analysis.cases(), List.copyOf(warnings), workspace.report(),
                workspace.catalogHash(), product);
    }

    Workspace load(ScenarioImport.Request request) {
        if (request == null || (request.files() != null) == (request.zipBase64() != null)) {
            throw error("Selecione arquivos ou um ZIP");
        }
        if (request.product() != null) {
            catalog.product(request.product());
        }
        String productContext = request.product();
        LinkedHashMap<String, byte[]> raw = new LinkedHashMap<>();
        Map<String, String> manifestLayouts = new HashMap<>();
        if (request.zipBase64() != null) {
            raw.putAll(ZipSanitizer.readEntries(request.zipBase64()));
        } else {
            int i = 0;
            for (var f : request.files()) {
                String name = f.name() == null ? "arquivo-" + (++i) : f.name();
                if (raw.put(name, Base64.getDecoder().decode(f.contentBase64())) != null) {
                    throw error("Nome de arquivo repetido");
                }
            }
        }
        if (raw.containsKey("manifest.json")) {
            if (request.selectedEntries() != null || request.entries() != null) {
                throw error("ZIP de cenario nao aceita selecao parcial pelo manifesto");
            }
            try {
                JsonNode manifest = Catalog.JSON.readTree(raw.get("manifest.json"));
                String manifestProduct = manifest.path("spec").path("product").asText();
                catalog.product(manifestProduct);
                if (productContext != null && !productContext.equals(manifestProduct)) {
                    throw error("Produto contradiz o manifesto");
                }
                productContext = manifestProduct;
                for (JsonNode a : manifest.path("artifacts")) {
                    if (a.path("format").asText().equals("BATCH")) {
                        manifestLayouts.put("payloads/" + a.path("name").asText(), catalog.layoutFor(manifestProduct,
                                a.path("movement").asText(), a.path("direction").asText()));
                    }
                }
                raw = manifestPayloads(raw, manifest);
            } catch (IOException e) {
                throw error("Manifesto invalido");
            }
        }
        String archive = archive(raw);
        var service = new ZipSanitizer(catalog);
        var inventory = service.inspect(new ZipSanitizer.InspectRequest(archive));
        Set<Integer> selected = request.selectedEntries() == null ? null : new HashSet<>(request.selectedEntries());
        if (selected != null && (!request.excludeOthers() || selected.isEmpty()
                || selected.size() != request.selectedEntries().size()
                || selected.stream().anyMatch(i -> i == null || i < 1 || i > inventory.entries().size()))) {
            throw error("Selecao de arquivos invalida");
        }
        Map<Integer, ZipSanitizer.Choice> choices = new HashMap<>();
        if (request.entries() != null) {
            for (var c : request.entries()) {
                if (c == null || c.index() < 1 || c.index() > inventory.entries().size()
                        || selected != null && !selected.contains(c.index()) || choices.put(c.index(), c) != null) {
                    throw error("Selecao de contrato invalida ou repetida");
                }
            }
        }
        var inputs = new ArrayList<Sanitizer.Input>();
        var metadata = new ArrayList<ZipSanitizer.Entry>();
        var names = new ArrayList<String>();
        var empty = new ArrayList<File>();
        for (var e : inventory.entries()) {
            if (selected != null && !selected.contains(e.index())) {
                continue;
            }
            byte[] bytes = raw.get(e.path());
            if (e.format().equals("EMPTY")) {
                empty.add(new File("arquivo-" + e.index(), e.path(), "EMPTY", e.encoding(), null, null,
                        Base64.getEncoder().encodeToString(bytes)));
                continue;
            }
            var choice = choices.get(e.index());
            if (choice != null && choice.contract() == null && choice.layout() == null) {
                choice = null;
            }
            String expected = manifestLayouts.get(e.path());
            if (choice == null && expected != null && e.candidates().contains(expected)) {
                choice = new ZipSanitizer.Choice(e.index(), e.format(), e.encoding(), null, expected, false);
            }
            String contract = choice == null ? e.contract() : choice.contract(),
                    layout = choice == null ? e.layout() : choice.layout();
            if (choice != null) {
                String candidate = e.format().equals("BATCH") ? layout : contract;
                if (candidate == null || !e.candidates().contains(candidate)) {
                    throw error("Contrato fora dos candidatos do arquivo " + e.index());
                }
            }
            if (choice == null && e.candidates().size() > 1) {
                throw error("Selecione o contrato do arquivo " + e.index());
            }
            if (e.encoding() == null || !Set.of("XML", "JSON", "BATCH", "TEXT").contains(e.format())) {
                throw error("Arquivo " + e.index() + ": formato ou encoding sem suporte");
            }
            String ruleProject = productContext != null && productContext.startsWith("AC") ? productContext : null;
            inputs.add(new Sanitizer.Input(e.format(), contract, layout, e.encoding(),
                    Base64.getEncoder().encodeToString(bytes), ruleProject));
            metadata.add(e);
            names.add(e.path());
        }
        if (inputs.isEmpty() && empty.isEmpty()) {
            throw error("Selecione arquivos");
        }
        var sanitized = inputs.isEmpty() ? new Sanitizer.Result(List.of(), List.of(), List.of())
                : new Sanitizer(catalog).sanitize(new Sanitizer.Request(inputs, null));
        var files = new ArrayList<File>();
        for (int i = 0; i < inputs.size(); i++) {
            var in = inputs.get(i);
            var out = sanitized.files().get(i);
            files.add(new File("arquivo-" + metadata.get(i).index(), names.get(i), in.format(), in.encoding(),
                    in.contract(), in.layout(), out.contentBase64()));
        }
        files.addAll(empty);
        files.sort(Comparator.comparingInt(f -> Integer.parseInt(f.id().substring(8))));
        var analysis = analyzer.analyze(files, productContext);
        var warnings = new ArrayList<>(sanitized.warnings());
        if (analysis.parts().stream().anyMatch(p -> p.product.isBlank())) {
            warnings.add(
                    "Produto nao identificado em parte da massa. Selecione o produto ao carregar arquivos sem seguradora.");
        }
        long unknown = analysis.parts()
                .stream()
                .filter(p -> p.movement.equals("ARQUIVO") && !p.lines.isEmpty())
                .count();
        if (unknown > 0) {
            warnings.add(unknown + " trecho(s) posicionais sem movimento identificado.");
        }
        if (selected != null && selected.size() < inventory.entries().size()) {
            warnings.add("Arquivos excluidos na selecao nao fazem parte desta massa.");
        }
        var report = sanitized.report()
                .stream()
                .map(c -> new Sanitizer.Change(metadata.get(c.file() - 1).index(), c.field(), c.action(), c.reason()))
                .toList();
        return new Workspace(List.copyOf(files), analysis.cases(), List.copyOf(warnings), report, catalog.hash(),
                productContext);
    }
}
