package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.payload.FileUploadJson;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.validation.Validator;
import br.com.speedyofficer.datalab.storage.ExecutionHistory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.web.bind.annotation.*;

import static br.com.speedyofficer.datalab.model.Model.*;

@RestController
@RequestMapping("/api")
public class GenerationController {

    private final BundleStore store;
    private final ExecutionHistory history;
    private final Generator generator;
    private final Validator validator;

    public GenerationController(Catalog catalog, BundleStore store, ExecutionHistory history) {
        this.store = store;
        this.history = history;
        this.generator = new Generator(catalog);
        this.validator = new Validator(catalog);
    }

    @PostMapping("/generate")
    public ScenarioBundle generateUpload(@RequestBody String body) throws IOException {
        return generate(FileUploadJson.read(body, ScenarioSpec.class));
    }

    public ScenarioBundle generate(ScenarioSpec spec) throws IOException {
        ScenarioBundle b = generator.generate(spec);
        ValidationResult v = validator.validate(b, true);
        var initialArtifacts = b.artifacts();
        var imported = spec.journey()
                .stream()
                .filter(m -> m.options().containsKey("__sourceArtifacts"))
                .flatMap(m -> initialArtifacts.stream()
                        .filter(a -> a.name()
                                .matches(java.util.regex.Pattern.quote(m.id()) + "-\\d+-importado\\.(?:xml|json|txt)"))
                        .map(Artifact::name))
                .toList();
        boolean importedErrorsOnly = v.checks()
                .stream()
                .filter(c -> c.severity().equals("ERROR"))
                .allMatch(c -> imported.stream()
                        .anyMatch(name -> c.target().equals(name) || c.target().startsWith(name + ":")));
        if (!v.valid() && !importedErrorsOnly) {
            throw new IllegalArgumentException("Base viola contrato: " + v.checks()
                    .stream()
                    .filter(c -> c.severity().equals("ERROR"))
                    .map(c -> c.target() + " " + c.message())
                    .limit(5)
                    .toList());
        }
        if (!v.valid()) {
            var warnings = new ArrayList<>(b.warnings());
            warnings.add("Massa importada com inconsistencias: revise a validacao antes de utilizar.");
            b = new ScenarioBundle(b.id(), b.spec(), b.resolved(), b.steps(), b.artifacts(), List.copyOf(warnings),
                    b.catalogHash());
        }
        store.export(b);
        history.save(b.id(), "BUNDLE", v.valid() ? "GENERATED" : "INVALID", b);
        return b;
    }

    @PostMapping("/validate")
    public ValidationResult validateUpload(@RequestBody String body) {
        return validate(FileUploadJson.read(body, ScenarioBundle.class));
    }

    public ValidationResult validate(ScenarioBundle b) {
        return validator.validate(b, false);
    }
}
