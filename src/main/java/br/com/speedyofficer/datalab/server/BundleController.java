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

    private final BundleStore repositorioDePacotes;
    private final CampaignEngine motorDeCampanhas;
    private final Validator validadorDeCenarios;

    public BundleController(Catalog catalogo, BundleStore repositorio, CampaignEngine campanhas) {
        this.repositorioDePacotes = repositorio;
        this.motorDeCampanhas = campanhas;
        this.validadorDeCenarios = new Validator(catalogo);
    }

    @GetMapping("/bundles/{id}")
    public ScenarioBundle bundle(@PathVariable String id) throws IOException {
        return repositorioDePacotes.load(id);
    }

    @GetMapping("/bundles/{id}/export")
    public ResponseEntity<byte[]> download(@PathVariable String id) throws IOException {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=cenario-" + id + ".zip")
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(repositorioDePacotes.zip(id));
    }

    @PostMapping("/bundles/{id}/reduce")
    public ScenarioBundle reduce(@PathVariable String id) throws IOException {
        ScenarioBundle pacote = repositorioDePacotes.load(id);
        Set<String> codigos = reunirCodigosDeErro(validadorDeCenarios.validate(pacote, false));
        if (codigos.isEmpty()) {
            throw new IllegalArgumentException("Nenhuma falha estatica para reduzir");
        }

        ScenarioBundle reduzido = motorDeCampanhas.reduce(pacote.spec(),
                candidato -> reunirCodigosDeErro(validadorDeCenarios.validate(candidato, false)).containsAll(codigos));
        repositorioDePacotes.export(reduzido);
        return reduzido;
    }

    private Set<String> reunirCodigosDeErro(ValidationResult validacao) {
        Set<String> codigos = new TreeSet<>();
        validacao.checks().stream().filter(verificacao -> verificacao.severity().equals("ERROR"))
                .forEach(verificacao -> codigos.add(verificacao.code()));
        return codigos;
    }
}
