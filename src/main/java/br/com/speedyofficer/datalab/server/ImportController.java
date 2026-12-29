package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.scenario.ScenarioArchive;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.springframework.web.bind.annotation.*;

/** Lê envelopes de upload com conteúdo base64 antes de encaminhar a importação. */
@RestController
@RequestMapping("/api")
public class ImportController {

    private final Catalog catalogoDeContratos;

    public ImportController(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    @PostMapping("/generation/import")
    public MassaImporter.Result importMassaUpload(@RequestBody String body) {
        return importMassa(FileUploadJson.read(body, MassaImporter.Request.class));
    }

    public MassaImporter.Result importMassa(MassaImporter.Request request) {
        return new MassaImporter(catalogoDeContratos).load(request);
    }

    @PostMapping("/generation/import-scenario")
    public ScenarioImport.Result importScenarioUpload(@RequestBody String body) {
        return importScenario(FileUploadJson.read(body, ScenarioImport.Request.class));
    }

    public ScenarioImport.Result importScenario(ScenarioImport.Request request) {
        return new ScenarioImport(catalogoDeContratos).load(request);
    }

    @PostMapping("/generation/import-scenario/inspect")
    public ScenarioArchive.Result inspectScenarioUpload(@RequestBody String body) {
        return inspectScenario(FileUploadJson.read(body, ScenarioArchive.Request.class));
    }

    public ScenarioArchive.Result inspectScenario(ScenarioArchive.Request request) {
        return new ScenarioArchive(catalogoDeContratos).inspect(request);
    }
}
