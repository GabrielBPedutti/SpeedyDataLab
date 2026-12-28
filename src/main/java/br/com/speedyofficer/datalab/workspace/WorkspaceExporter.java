package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Case;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Edit;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.ExportRequest;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.ExportResult;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.archive;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.decode;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.encode;
import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.error;

final class WorkspaceExporter {

    private final Catalog catalog;
    private final WorkspaceAnalyzer analyzer;

    WorkspaceExporter(Catalog catalog, WorkspaceAnalyzer analyzer) {
        this.catalog = catalog;
        this.analyzer = analyzer;
    }

    ExportResult export(ExportRequest request) {
        if (request == null || request.workspace() == null) {
            throw error("Massa nao informada");
        }
        var workspace = request.workspace();
        if (!catalog.hash().equals(workspace.catalogHash())) {
            throw error("Catalogo alterado; carregue a massa novamente");
        }
        if (workspace.productContext() != null) {
            catalog.product(workspace.productContext());
        }
        var analysis = analyzer.analyze(workspace.files(), workspace.productContext());
        Case selected = null;
        if (request.caseId() != null) {
            selected = analysis.cases()
                    .stream()
                    .filter(c -> c.id().equals(request.caseId()))
                    .findFirst()
                    .orElseThrow(() -> error("Proposta nao encontrada"));
        }
        Set<String> allowedParts = new HashSet<>();
        if (selected != null) {
            analysis.caseParts().get(selected.id()).forEach(p -> allowedParts.add(p.id));
        }
        Map<String, List<Edit>> byFile = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>(), targetsSeen = new HashSet<>();
        for (Edit edit : request.edits() == null ? List.<Edit>of() : request.edits()) {
            Slot slot = analysis.slots().get(edit.fieldId());
            if (slot == null || !slot.field().editable() || !seen.add(edit.fieldId())) {
                throw error("Campo nao editavel ou repetido");
            }
            if (selected != null && analysis.parts()
                    .stream()
                    .noneMatch(p -> allowedParts.contains(p.id) && p.slots.contains(slot))) {
                throw error("Edicao fora da proposta selecionada");
            }
            if (edit.value() == null) {
                throw error("Valor nao informado");
            }
            for (Slot target : analysis.aliases().getOrDefault(edit.fieldId(), List.of(slot))) {
                if (!targetsSeen.add(target.field().id())) {
                    throw error("Campo alterado mais de uma vez");
                }
                WorkspaceEditor.validate(target, edit.value());
                byFile.computeIfAbsent(target.fileId(), k -> new ArrayList<>())
                        .add(new Edit(target.field().id(), edit.value()));
            }
        }
        var outputs = new ArrayList<File>();
        for (File file : workspace.files()) {
            List<Part> fileParts = analysis.parts().stream().filter(p -> p.file.equals(file.id())).toList();
            if (selected != null && fileParts.stream().noneMatch(p -> allowedParts.contains(p.id))) {
                continue;
            }
            String text = decode(file);
            String edited = WorkspaceEditor.patch(file, text, byFile.getOrDefault(file.id(), List.of()),
                    analysis.slots());
            if (selected != null && fileParts.stream().anyMatch(p -> !allowedParts.contains(p.id))) {
                if (file.format().equals("BATCH")) {
                    edited = WorkspaceEditor.selectLines(file, edited, fileParts, allowedParts);
                } else if (file.format().equals("XML")) {
                    edited = WorkspaceEditor.selectXmlParts(edited, fileParts, allowedParts);
                }
            }
            outputs.add(new File(file.id(), file.name(), file.format(), file.encoding(), file.contract(), file.layout(),
                    Base64.getEncoder().encodeToString(encode(file, edited))));
        }
        if (outputs.isEmpty()) {
            throw error("Nenhum arquivo na proposta selecionada");
        }
        var raw = new LinkedHashMap<String, byte[]>();
        for (File f : outputs) {
            raw.put(f.name(), Base64.getDecoder().decode(f.contentBase64()));
        }
        return new ExportResult("massa.zip", archive(raw), List.copyOf(outputs), List.of());
    }
}
