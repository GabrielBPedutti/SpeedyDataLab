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

    private final BundleStore repositorioDePacotes;
    private final ExecutionHistory historicoDeExecucoes;
    private final Generator geradorDeCenarios;
    private final Validator validadorDeCenarios;

    public GenerationController(Catalog catalogo, BundleStore repositorio, ExecutionHistory historico) {
        this.repositorioDePacotes = repositorio;
        this.historicoDeExecucoes = historico;
        this.geradorDeCenarios = new Generator(catalogo);
        this.validadorDeCenarios = new Validator(catalogo);
    }

    @PostMapping("/generate")
    public ScenarioBundle generateUpload(@RequestBody String body) throws IOException {
        return generate(FileUploadJson.read(body, ScenarioSpec.class));
    }

    public ScenarioBundle generate(ScenarioSpec spec) throws IOException {
        ScenarioBundle pacote = geradorDeCenarios.generate(spec);
        ValidationResult validacao = validadorDeCenarios.validate(pacote, true);
        var artefatosIniciais = pacote.artifacts();
        var importado = spec.journey()
                .stream()
                .filter(passo -> passo.options().containsKey("__sourceArtifacts"))
                .flatMap(passo -> artefatosIniciais.stream()
                        .filter(artefato -> artefato.name()
                                .matches(java.util.regex.Pattern.quote(passo.id()) + "-\\d+-importado\\.(?:xml|json|txt)"))
                        .map(Artifact::name))
                .toList();
        boolean somenteErrosImportados = validacao.checks()
                .stream()
                .filter(verificacao -> verificacao.severity().equals("ERROR"))
                .allMatch(verificacao -> importado.stream()
                        .anyMatch(nome -> verificacao.target().equals(nome) || verificacao.target().startsWith(nome
                            + ":")));
        if (!validacao.valid() && !somenteErrosImportados) {
            throw new IllegalArgumentException("Base viola contrato: " + validacao.checks()
                    .stream()
                    .filter(verificacao -> verificacao.severity().equals("ERROR"))
                    .map(verificacao -> verificacao.target() + " " + verificacao.message())
                    .limit(5)
                    .toList());
        }
        if (!validacao.valid()) {
            var avisos = new ArrayList<>(pacote.warnings());
            avisos.add("Massa importada com inconsistencias: revise a validacao antes de utilizar.");
            pacote = new ScenarioBundle(pacote.id(), pacote.spec(), pacote.resolved(), pacote.steps(),
                    pacote.artifacts(), List.copyOf(avisos),
                    pacote.catalogHash());
        }
        repositorioDePacotes.export(pacote);
        historicoDeExecucoes.save(pacote.id(), "BUNDLE", validacao.valid() ? "GENERATED" : "INVALID", pacote);
        return pacote;
    }

    @PostMapping("/validate")
    public ValidationResult validateUpload(@RequestBody String body) {
        return validate(FileUploadJson.read(body, ScenarioBundle.class));
    }

    public ValidationResult validate(ScenarioBundle pacote) {
        return validadorDeCenarios.validate(pacote, false);
    }
}
