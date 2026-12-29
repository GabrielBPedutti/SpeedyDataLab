package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.execution.ExecutionEngine;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.storage.ExecutionHistory;

import java.io.IOException;

import org.springframework.web.bind.annotation.*;

import static br.com.speedyofficer.datalab.model.Model.*;

@RestController
@RequestMapping("/api")
public class ExecutionController {

    private final BundleStore repositorioDePacotes;
    private final ExecutionEngine motorDeExecucao;
    private final ExecutionHistory historicoDeExecucoes;

    public ExecutionController(BundleStore repositorio, ExecutionEngine executor, ExecutionHistory historico) {
        this.repositorioDePacotes = repositorio;
        this.motorDeExecucao = executor;
        this.historicoDeExecucoes = historico;
    }

    @GetMapping("/environments")
    public Object environments() {
        return motorDeExecucao.environments();
    }

    public record RunRequest(String bundleId, String environment, boolean dryRun) {
    }

    @PostMapping("/run")
    public RunResult run(@RequestBody RunRequest requisicao) throws IOException {
        RunResult resultado = motorDeExecucao.run(repositorioDePacotes.load(requisicao.bundleId()),
                requisicao.environment(), requisicao.dryRun());
        historicoDeExecucoes.save(resultado.id(), "RUN", resultado.status(), resultado);
        return resultado;
    }

    @GetMapping("/history")
    public Object history() {
        return historicoDeExecucoes.list();
    }
}
