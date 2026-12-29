package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;

import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

public final class Generator {

    private final Catalog catalogoDeContratos;
    private final BasePayloads geradorDeConteudos;

    public Generator(Catalog catalogo) {
        this.catalogoDeContratos = catalogo;
        this.geradorDeConteudos = new BasePayloads(catalogo);
    }

    public ScenarioBundle generate(ScenarioSpec spec) {
        if (ImportedArtifacts.hasSources(spec)) {
            return new ImportedArtifacts(catalogoDeContratos).generate(spec);
        }

        if (!spec.journey().isEmpty()) {
            return new JourneyGenerator(catalogoDeContratos, geradorDeConteudos).gerarCenario(spec);
        }

        return new LegacyScenarioGenerator(catalogoDeContratos, geradorDeConteudos).gerarCenario(spec);
    }
}
