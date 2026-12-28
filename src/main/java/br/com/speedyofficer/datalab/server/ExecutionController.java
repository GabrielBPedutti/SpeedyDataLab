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

    private final BundleStore store;
    private final ExecutionEngine runner;
    private final ExecutionHistory history;

    public ExecutionController(BundleStore store, ExecutionEngine runner, ExecutionHistory history) {
        this.store = store;
        this.runner = runner;
        this.history = history;
    }

    @GetMapping("/environments")
    public Object environments() {
        return runner.environments();
    }

    public record RunRequest(String bundleId, String environment, boolean dryRun) {
    }

    @PostMapping("/run")
    public RunResult run(@RequestBody RunRequest req) throws IOException {
        RunResult result = runner.run(store.load(req.bundleId()), req.environment(), req.dryRun());
        history.save(result.id(), "RUN", result.status(), result);
        return result;
    }

    @GetMapping("/history")
    public Object history() {
        return history.list();
    }
}
