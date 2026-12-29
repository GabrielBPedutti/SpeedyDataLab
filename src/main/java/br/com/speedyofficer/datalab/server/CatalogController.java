package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.MutationEngine;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class CatalogController {

    private final Catalog catalogoDeContratos;

    public CatalogController(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
    }

    @GetMapping("/catalog")
    public Object catalog() {
        var saida = catalogoDeContratos.inventory();
        ((com.fasterxml.jackson.databind.node.ObjectNode) saida).set("mutations",
                Catalog.JSON.valueToTree(MutationEngine.DEFINITIONS));
        return saida;
    }

    @GetMapping("/generation/fields")
    public Object generationFields(@RequestParam String product, @RequestParam String movement,
            @RequestParam String channel) {
        return catalogoDeContratos.generationFields(product, movement, channel);
    }
}
