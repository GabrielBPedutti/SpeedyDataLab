package br.com.speedyofficer.datalab.execution;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.storage.BundleStore;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static br.com.speedyofficer.datalab.model.Model.*;

/** A configured runner owns baseline, Simula API restoration, live bindings and business oracles. */
public final class ExecutionEngine {

    private final BundleStore store;
    private final Path config;

    public ExecutionEngine(BundleStore store, Path config) {
        this.store = store;
        this.config = config;
    }

    public JsonNode environments() {
        var out = Catalog.JSON.createArrayNode();
        if (!Files.exists(config)) {
            return out;
        }
        try {
            for (JsonNode p : Catalog.JSON.readTree(config.toFile()).path("environments")) {
                out.add(Catalog.JSON.createObjectNode()
                        .put("id", p.path("id").asText())
                        .put("label", p.path("label").asText())
                        .put("product", p.path("product").asText())
                        .put("ready", p.path("enabled").asBoolean()));
            }
            return out;
        } catch (IOException e) {
            throw new IllegalArgumentException("Perfil de ambiente invalido");
        }
    }

    public RunResult run(ScenarioBundle bundle, String environment, boolean dryRun) throws IOException {
        if (!Files.exists(config)) {
            return blocked(bundle, "Nenhum ambiente configurado; consulte config/environments.example.json");
        }
        JsonNode profile = null;
        for (JsonNode p : Catalog.JSON.readTree(config.toFile()).path("environments")) {
            if (p.path("id").asText().equals(environment)) {
                profile = p;
            }
        }
        if (profile == null || !profile.path("enabled").asBoolean()) {
            return blocked(bundle, "Ambiente ausente ou desabilitado");
        }
        if (!profile.path("product").asText().equals(bundle.spec().product())) {
            throw new IllegalArgumentException("Produto diferente do perfil de ambiente");
        }
        String runId = UUID.randomUUID().toString();
        Path bundleDir = store.export(bundle), dir = store.root().resolve("runs").resolve(runId);
        Files.createDirectories(dir);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("runId", runId);
        request.put("bundleId", bundle.id());
        request.put("bundleDirectory", bundleDir.toString());
        request.put("evidenceDirectory", dir.toString());
        request.put("dryRun", dryRun);
        request.put("bundle", bundle);
        Path input = dir.resolve("request.json"), result = dir.resolve("runner-result.json");
        Files.write(input, Catalog.JSON.writeValueAsBytes(request));
        Path lockDir = store.root().resolve("locks");
        Files.createDirectories(lockDir);
        String resource = profile.path("resource").asText(environment);
        Path lockPath = lockDir
                .resolve(Synthetic.hash(resource.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".lock");
        try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock lock = channel.lock()) {
            List<String> command = new ArrayList<>();
            for (JsonNode arg : profile.path("command")) {
                command.add(arg.asText().replace("{request}", input.toString()).replace("{result}", result.toString()));
            }
            if (command.isEmpty()) {
                throw new IllegalArgumentException("command ausente no perfil");
            }
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            builder.redirectOutput(dir.resolve("runner.log").toFile());
            Process process = builder.start();
            int timeout = profile.path("timeoutSeconds").asInt(300);
            if (timeout < 1 || timeout > 86400) {
                throw new IllegalArgumentException("timeoutSeconds invalido");
            }
            try {
                if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                    return save(new RunResult(runId, bundle.id(), "TIMEOUT", List.of(),
                            List.of("Runner excedeu o prazo; consultar estado de recuperacao antes de nova execucao."),
                            dir.toString()), dir);
                }
            } catch (InterruptedException e) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                return save(new RunResult(runId, bundle.id(), "CANCELLED", List.of(),
                        List.of("Execucao interrompida; baseline deve ser verificada."), dir.toString()), dir);
            }
            if (!Files.exists(result)) {
                return save(new RunResult(runId, bundle.id(), "ENVIRONMENT_FAILURE", List.of(),
                        List.of("Runner nao produziu resultado estruturado."), dir.toString()), dir);
            }
            RunResult actual = Catalog.JSON.readValue(result.toFile(), RunResult.class);
            if (!runId.equals(actual.id()) || !bundle.id().equals(actual.bundleId())) {
                return save(new RunResult(runId, bundle.id(), "ENVIRONMENT_FAILURE", List.of(),
                        List.of("Resultado nao corresponde a chamada atual."), dir.toString()), dir);
            }
            Set<String> statuses = Set.of("PASSED", "EXPECTED_REJECTION", "NORMALIZED", "BUSINESS_FAILURE",
                    "ENVIRONMENT_FAILURE", "CRASH", "TIMEOUT", "DIVERGENCE", "DRY_RUN");
            if (!statuses.contains(actual.status())) {
                throw new IllegalArgumentException("Status de runner desconhecido");
            }
            if ((actual.status().equals("PASSED") || actual.status().equals("EXPECTED_REJECTION")
                    || actual.status().equals("NORMALIZED")) && (actual.steps() == null || actual.steps().isEmpty())) {
                return save(new RunResult(runId, bundle.id(), "DIVERGENCE", List.of(),
                        List.of("Runner declarou sucesso sem evidencias por etapa."), dir.toString()), dir);
            }
            if (dryRun && !actual.status().equals("DRY_RUN")) {
                throw new IllegalArgumentException("Dry-run deve retornar DRY_RUN");
            }
            return save(new RunResult(runId, bundle.id(), actual.status(), actual.steps(), actual.divergences(),
                    dir.toString()), dir);
        }
    }

    private RunResult blocked(ScenarioBundle b, String why) {
        return new RunResult(UUID.randomUUID().toString(), b.id(), "ENVIRONMENT_FAILURE", List.of(), List.of(why),
                null);
    }

    private RunResult save(RunResult r, Path dir) throws IOException {
        Files.write(dir.resolve("result.json"), Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(r));
        return r;
    }
}
