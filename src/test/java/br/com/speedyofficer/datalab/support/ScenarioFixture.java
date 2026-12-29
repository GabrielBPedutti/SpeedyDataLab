package br.com.speedyofficer.datalab.support;

import java.time.LocalDate;
import java.util.*;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import static br.com.speedyofficer.datalab.model.Model.*;

/** Cenários sintéticos com seed e data fixas para reproduzir os testes. */
public class ScenarioFixture {

    protected final Catalog catalog = new Catalog();
    protected final Generator generator = new Generator(catalog);

    public MovementSpec move(String id, String movement, String channel, String product, Map<String, Object> options,
            String reference) {
        return new MovementSpec(id, movement, channel, product.equals("SA") ? "RCF" : "PADRAO", reference, options,
                Map.of(), List.of());
    }

    public ScenarioBundle bundle(String product, List<MovementSpec> items) {
        return generator.generate(new ScenarioSpec(product, items.get(0).channel(),
                product.equals("SA") ? "RCF" : "PADRAO", items.stream().map(MovementSpec::movement).toList(), 1589,
                LocalDate.of(2026, 10, 5), false, Map.of(), Map.of(), List.of(), items));
    }
}
