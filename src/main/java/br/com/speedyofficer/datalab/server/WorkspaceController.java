package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class WorkspaceController {

    private final Catalog catalogoDeContratos;

    public WorkspaceController(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    @PostMapping("/generation/workspace")
    public MassaWorkspace.Workspace workspaceUpload(@RequestBody String body) {
        return new MassaWorkspace(catalogoDeContratos).load(FileUploadJson.read(body, ScenarioImport.Request.class));
    }

    @PostMapping("/generation/workspace/zip-review")
    public MassaWorkspace.ZipReview workspaceZipReviewUpload(@RequestBody String body) {
        return new MassaWorkspace(catalogoDeContratos).reviewZip(FileUploadJson.read(body, ZipSanitizer.Request.class));
    }

    @PostMapping("/generation/workspace/export")
    public MassaWorkspace.ExportResult workspaceExportUpload(@RequestBody String body) {
        return new MassaWorkspace(catalogoDeContratos).export(FileUploadJson.read(body,
                MassaWorkspace.ExportRequest.class));
    }

    @PostMapping("/generation/workspace/context")
    public MassaWorkspace.Workspace workspaceContextUpload(@RequestBody String body) {
        var requisicao = FileUploadJson.read(body, MassaWorkspace.ContextRequest.class);
        return new MassaWorkspace(catalogoDeContratos).resolveContext(requisicao.workspace(), requisicao.product());
    }
}
