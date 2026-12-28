package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.validation.Validator;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static br.com.speedyofficer.datalab.model.Model.*;

@RestController
@RequestMapping("/api")
public class BundleController {

    private final BundleStore store;
    private final CampaignEngine campaigns;
    private final Validator validator;

    public BundleController(Catalog catalog, BundleStore store, CampaignEngine campaigns) {
        this.store = store;
        this.campaigns = campaigns;
        this.validator = new Validator(catalog);
    }

    @GetMapping("/bundles/{id}")
    public ScenarioBundle bundle(@PathVariable String id) throws IOException {
        return store.load(id);
    }

    @GetMapping("/bundles/{id}/export")
    public ResponseEntity<byte[]> download(@PathVariable String id) throws IOException {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=cenario-" + id + ".zip")
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(store.zip(id));
    }

    @PostMapping("/bundles/{id}/reduce")
    public ScenarioBundle reduce(@PathVariable String id) throws IOException {
        ScenarioBundle b = store.load(id);
        Set<String> codes = errorCodes(validator.validate(b, false));
        if (codes.isEmpty()) {
            throw new IllegalArgumentException("Nenhuma falha estatica para reduzir");
        }
        ScenarioBundle reduced = campaigns.reduce(b.spec(),
                candidate -> errorCodes(validator.validate(candidate, false)).containsAll(codes));
        store.export(reduced);
        return reduced;
    }

    private Set<String> errorCodes(ValidationResult v) {
        Set<String> codes = new TreeSet<>();
        v.checks().stream().filter(c -> c.severity().equals("ERROR")).forEach(c -> codes.add(c.code()));
        return codes;
    }
}
