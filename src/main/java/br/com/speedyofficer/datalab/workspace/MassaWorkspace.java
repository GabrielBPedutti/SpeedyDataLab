package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import java.util.List;

/** A source package is canonical; business views never regenerate its untouched files. */
public final class MassaWorkspace {

    public record File(String id, String name, String format, String encoding, String contract, String layout,
            String contentBase64) {
    }

    public record Field(String id, String label, String name, String path, String value, String type, boolean editable,
            int width, int fileCount) {

        public Field(String id, String label, String name, String path, String value, String type, boolean editable,
                int width) {
            this(id, label, name, path, value, type, editable, width, 1);
        }
    }

    public record Group(String id, String label, List<Field> fields) {
    }

    public record Movement(String id, String label, String movement, List<String> files, List<Group> groups) {
    }

    public record Case(String id, String label, String product, String proposal, String policy,
            List<Movement> movements, List<String> proposals) {
    }

    public record Workspace(List<File> files, List<Case> cases, List<String> warnings, List<Sanitizer.Change> report,
            String catalogHash, String productContext) {
    }

    public record ZipReview(ZipSanitizer.Result result, Workspace workspace) {
    }

    public record Edit(String fieldId, String value) {
    }

    public record ExportRequest(Workspace workspace, String caseId, List<Edit> edits) {
    }

    public record ContextRequest(Workspace workspace, String product) {
    }

    public record ExportResult(String name, String contentBase64, List<File> files, List<String> warnings) {
    }

    private final WorkspaceLoader carregadorDeMassa;
    private final WorkspaceExporter exportadorDeMassa;

    public MassaWorkspace(Catalog catalogo) {
        var analisador = new WorkspaceAnalyzer(catalogo);
        this.carregadorDeMassa = new WorkspaceLoader(catalogo, analisador);
        this.exportadorDeMassa = new WorkspaceExporter(catalogo, analisador);
    }

    public Workspace resolveContext(Workspace workspace, String product) {
        return carregadorDeMassa.resolverContexto(workspace, product);
    }

    public Workspace load(ScenarioImport.Request request) {
        return carregadorDeMassa.carregar(request);
    }

    public ZipReview reviewZip(ZipSanitizer.Request request) {
        return carregadorDeMassa.revisarZip(request);
    }

    public ExportResult export(ExportRequest request) {
        return exportadorDeMassa.exportarMassa(request);
    }
}
