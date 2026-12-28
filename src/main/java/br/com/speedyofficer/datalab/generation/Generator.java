package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;

import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

public final class Generator {

    private final Catalog catalog;
    private final BasePayloads payloads;

    public Generator(Catalog catalog) {
        this.catalog = catalog;
        this.payloads = new BasePayloads(catalog);
    }

    public ScenarioBundle generate(ScenarioSpec spec) {
        if (ImportedArtifacts.hasSources(spec)) {
            return new ImportedArtifacts(catalog).generate(spec);
        }
        if (!spec.journey().isEmpty()) {
            return new JourneyGenerator(catalog, payloads).generate(spec);
        }
        return new LegacyScenarioGenerator(catalog, payloads).generate(spec);
    }
}
