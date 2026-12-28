package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.MutationEngine;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class CatalogController {

    private final Catalog catalog;

    public CatalogController(Catalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/catalog")
    public Object catalog() {
        var out = catalog.inventory();
        ((com.fasterxml.jackson.databind.node.ObjectNode) out).set("mutations",
                Catalog.JSON.valueToTree(MutationEngine.DEFINITIONS));
        return out;
    }

    @GetMapping("/generation/fields")
    public Object generationFields(@RequestParam String product, @RequestParam String movement,
            @RequestParam String channel) {
        return catalog.generationFields(product, movement, channel);
    }
}
