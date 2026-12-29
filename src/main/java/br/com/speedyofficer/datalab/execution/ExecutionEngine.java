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

    private final BundleStore repositorioDePacotes;
    private final Path configuracaoDeExecucao;

    public ExecutionEngine(BundleStore repositorio, Path configuracao) {
        this.repositorioDePacotes = repositorio;
        this.configuracaoDeExecucao = configuracao;
    }

    public JsonNode environments() {
        var saida = Catalog.JSON.createArrayNode();
        if (!Files.exists(configuracaoDeExecucao)) {
            return saida;
        }

        try {
            for (JsonNode plataforma : Catalog.JSON.readTree(configuracaoDeExecucao.toFile()).path("environments")) {
                saida.add(Catalog.JSON.createObjectNode()
                        .put("id", plataforma.path("id").asText())
                        .put("label", plataforma.path("label").asText())
                        .put("product", plataforma.path("product").asText())
                        .put("ready", plataforma.path("enabled").asBoolean()));
            }

            return saida;
        } catch (IOException excecao) {
            throw new IllegalArgumentException("Perfil de ambiente invalido");
        }
    }

    public RunResult run(ScenarioBundle bundle, String environment, boolean dryRun) throws IOException {
        if (!Files.exists(configuracaoDeExecucao)) {
            return montarResultadoBloqueado(bundle,
                    "Nenhum ambiente configurado; consulte config/environments.example.json");
        }

        JsonNode perfil = null;
        for (JsonNode plataforma : Catalog.JSON.readTree(configuracaoDeExecucao.toFile()).path("environments")) {
            if (plataforma.path("id").asText().equals(environment)) {
                perfil = plataforma;
            }
        }
        if (perfil == null || !perfil.path("enabled").asBoolean()) {
            return montarResultadoBloqueado(bundle, "Ambiente ausente ou desabilitado");
        }
        if (!perfil.path("product").asText().equals(bundle.spec().product())) {
            throw new IllegalArgumentException("Produto diferente do perfil de ambiente");
        }

        String identificadorExecucao = UUID.randomUUID().toString();
        Path diretorioPacote = repositorioDePacotes.export(bundle), diretorio =
                repositorioDePacotes.root().resolve("runs").resolve(identificadorExecucao);
        Files.createDirectories(diretorio);
        Map<String, Object> requisicao = new LinkedHashMap<>();
        requisicao.put("runId", identificadorExecucao);
        requisicao.put("bundleId", bundle.id());
        requisicao.put("bundleDirectory", diretorioPacote.toString());
        requisicao.put("evidenceDirectory", diretorio.toString());
        requisicao.put("dryRun", dryRun);
        requisicao.put("bundle", bundle);
        Path entrada = diretorio.resolve("request.json"), resultado = diretorio.resolve("runner-result.json");
        Files.write(entrada, Catalog.JSON.writeValueAsBytes(requisicao));
        Path diretorioBloqueio = repositorioDePacotes.root().resolve("locks");
        Files.createDirectories(diretorioBloqueio);
        String recurso = perfil.path("resource").asText(environment);
        Path caminhoBloqueio = diretorioBloqueio
                .resolve(Synthetic.hash(recurso.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".lock");
        try (FileChannel canal = FileChannel.open(caminhoBloqueio, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock bloqueio = canal.lock()) {
            List<String> comando = new ArrayList<>();
            for (JsonNode argumento : perfil.path("command")) {
                comando.add(argumento.asText().replace("{request}", entrada.toString()).replace("{result}",
                        resultado.toString()));
            }
            if (comando.isEmpty()) {
                throw new IllegalArgumentException("command ausente no perfil");
            }

            ProcessBuilder construtor = new ProcessBuilder(comando);
            construtor.redirectErrorStream(true);
            construtor.redirectOutput(diretorio.resolve("runner.log").toFile());
            Process processo = construtor.start();
            int tempoLimite = perfil.path("timeoutSeconds").asInt(300);
            if (tempoLimite < 1 || tempoLimite > 86400) {
                throw new IllegalArgumentException("timeoutSeconds invalido");
            }

            try {
                if (!processo.waitFor(tempoLimite, TimeUnit.SECONDS)) {
                    processo.descendants().forEach(ProcessHandle::destroyForcibly);
                    processo.destroyForcibly();
                    return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), "TIMEOUT", List.of(),
                            List.of("Runner excedeu o prazo; consultar estado de recuperacao antes de nova execucao."),
                            diretorio.toString()), diretorio);
                }
            } catch (InterruptedException excecao) {
                processo.descendants().forEach(ProcessHandle::destroyForcibly);
                processo.destroyForcibly();
                Thread.currentThread().interrupt();
                return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), "CANCELLED", List.of(),
                        List.of("Execucao interrompida; baseline deve ser verificada."), diretorio.toString()), diretorio);
            }
            if (!Files.exists(resultado)) {
                return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), "ENVIRONMENT_FAILURE", List.of(),
                        List.of("Runner nao produziu resultado estruturado."), diretorio.toString()), diretorio);
            }

            RunResult obtido = Catalog.JSON.readValue(resultado.toFile(), RunResult.class);
            if (!identificadorExecucao.equals(obtido.id()) || !bundle.id().equals(obtido.bundleId())) {
                return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), "ENVIRONMENT_FAILURE", List.of(),
                        List.of("Resultado nao corresponde a chamada atual."), diretorio.toString()), diretorio);
            }

            Set<String> estados = Set.of("PASSED", "EXPECTED_REJECTION", "NORMALIZED", "BUSINESS_FAILURE",
                    "ENVIRONMENT_FAILURE", "CRASH", "TIMEOUT", "DIVERGENCE", "DRY_RUN");
            if (!estados.contains(obtido.status())) {
                throw new IllegalArgumentException("Status de runner desconhecido");
            }
            if ((obtido.status().equals("PASSED") || obtido.status().equals("EXPECTED_REJECTION")
                    || obtido.status().equals("NORMALIZED")) && (obtido.steps() == null || obtido.steps().isEmpty())) {
                return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), "DIVERGENCE", List.of(),
                        List.of("Runner declarou sucesso sem evidencias por etapa."), diretorio.toString()), diretorio);
            }
            if (dryRun && !obtido.status().equals("DRY_RUN")) {
                throw new IllegalArgumentException("Dry-run deve retornar DRY_RUN");
            }

            return salvarResultado(new RunResult(identificadorExecucao, bundle.id(), obtido.status(), obtido.steps(),
                    obtido.divergences(),
                    diretorio.toString()), diretorio);
        }
    }

    private RunResult montarResultadoBloqueado(ScenarioBundle pacote, String motivo) {
        return new RunResult(UUID.randomUUID().toString(), pacote.id(), "ENVIRONMENT_FAILURE", List.of(), List.of(motivo),
                null);
    }

    private RunResult salvarResultado(RunResult resultadoExecucao, Path diretorio) throws IOException {
        Files.write(diretorio.resolve("result.json"),
                Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(resultadoExecucao));
        return resultadoExecucao;
    }
}
