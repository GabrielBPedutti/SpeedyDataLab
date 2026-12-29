package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.files.FileSanitization;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class SanitizationController {

    private final Catalog catalogoDeContratos;

    public SanitizationController(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    @GetMapping("/sanitize/catalog")
    public Object sanitizationCatalog() {
        return new Sanitizer(catalogoDeContratos).description();
    }

    @PostMapping("/sanitize")
    public Sanitizer.Result sanitizeUpload(@RequestBody String body) {
        return sanitize(FileUploadJson.read(body, Sanitizer.Request.class));
    }

    public Sanitizer.Result sanitize(Sanitizer.Request request) {
        return new Sanitizer(catalogoDeContratos).sanitize(request);
    }

    @PostMapping("/sanitize/file/inspect")
    public FileSanitization.Inspection inspectFileUpload(@RequestBody String body) {
        return inspectFile(FileUploadJson.read(body, FileSanitization.Request.class));
    }

    public FileSanitization.Inspection inspectFile(FileSanitization.Request request) {
        return new FileSanitization(catalogoDeContratos).inspect(request);
    }

    @PostMapping("/sanitize/file")
    public MassaImporter.Result sanitizeFileUpload(@RequestBody String body) {
        return sanitizeFile(FileUploadJson.read(body, FileSanitization.Request.class));
    }

    public MassaImporter.Result sanitizeFile(FileSanitization.Request request) {
        return new FileSanitization(catalogoDeContratos).sanitize(request);
    }

    // A inspeção fornece as opções de contrato e codificação para a seleção por entrada.
    @PostMapping("/sanitize/zip/inspect")
    public ZipSanitizer.Inventory inspectZipUpload(@RequestBody String body) {
        return inspectZip(FileUploadJson.read(body, ZipSanitizer.InspectRequest.class));
    }

    public ZipSanitizer.Inventory inspectZip(ZipSanitizer.InspectRequest request) {
        return new ZipSanitizer(catalogoDeContratos).inspect(request);
    }

    @PostMapping("/sanitize/zip")
    public ZipSanitizer.Result sanitizeZipUpload(@RequestBody String body) {
        return sanitizeZip(FileUploadJson.read(body, ZipSanitizer.Request.class));
    }

    public ZipSanitizer.Result sanitizeZip(ZipSanitizer.Request request) {
        return new ZipSanitizer(catalogoDeContratos).sanitize(request);
    }
}
