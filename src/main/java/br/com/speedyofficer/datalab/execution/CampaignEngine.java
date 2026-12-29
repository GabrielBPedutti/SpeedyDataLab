package br.com.speedyofficer.datalab.execution;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.generation.MutationEngine;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.validation.Validator;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static br.com.speedyofficer.datalab.model.Model.*;

public final class CampaignEngine implements AutoCloseable {

    public record CaseResult(int index, String bundleId, String status, String signature) {
    }

    public record Progress(String id, String status, int completed, List<CaseResult> cases, Map<String, Integer> groups,
            String error) {
    }

    private static final class Job {

        final AtomicBoolean cancelamentoSolicitado = new AtomicBoolean();
        volatile Progress progresso;
    }

    private final ConcurrentMap<String, Job> campanhasPorId = new ConcurrentHashMap<>();
    private final ExecutorService executorDeCampanhas = Executors.newSingleThreadExecutor(acao -> {
        Thread thread = new Thread(acao, "fuzz-campaign");
        thread.setDaemon(true);
        return thread;
    });
    private final Generator geradorDeCenarios;
    private final Validator validadorDeCenarios;
    private final BundleStore repositorioDePacotes;
    private final ExecutionEngine motorDeExecucao;

    public CampaignEngine(Catalog catalogo, BundleStore repositorio, ExecutionEngine executor) {
        geradorDeCenarios = new Generator(catalogo);
        validadorDeCenarios = new Validator(catalogo);
        repositorioDePacotes = repositorio;
        motorDeExecucao = executor;
    }

    public String start(CampaignSpec spec) {
        ScenarioBundle base = geradorDeCenarios.generate(spec.base());
        if (!validadorDeCenarios.validate(base, true).valid()) {
            throw new IllegalArgumentException("Base da campanha viola contrato estatico");
        }

        List<String> identificadores = listarAplicaveis(spec);
        if (identificadores.isEmpty()) {
            throw new IllegalArgumentException("Nenhuma mutacao aplicavel");
        }

        String identificador = UUID.randomUUID().toString();
        Job tarefa = new Job();
        tarefa.progresso = new Progress(identificador, "QUEUED", 0, List.of(), Map.of(), null);
        campanhasPorId.put(identificador, tarefa);
        executorDeCampanhas.submit(() -> executarCampanha(identificador, tarefa, spec, identificadores));
        return identificador;
    }

    private List<String> listarAplicaveis(CampaignSpec especificacaoCampanha) {
        Set<String> formatos = new HashSet<>(List.of(especificacaoCampanha.base().channel(), "JOURNEY"));
        if (!especificacaoCampanha.base().channel().equals("JSON")) {
            formatos.add("BATCH");
        }

        for (Artifact artefato : geradorDeCenarios.generate(especificacaoCampanha.base()).artifacts()) {
            formatos.add(artefato.format());
        }

        List<String> saida = new ArrayList<>();
        for (var definicao : MutationEngine.DEFINITIONS) {
            if (definicao.formats().stream().anyMatch(formatos::contains)
                    && (especificacaoCampanha.mutationIds().isEmpty() || especificacaoCampanha.mutationIds()
                        .contains(definicao.id()))) {
                saida.add(definicao.id());
            }
        }

        for (String identificador : especificacaoCampanha.mutationIds()) {
            if (!saida.contains(identificador)) {
                throw new IllegalArgumentException("Mutacao indisponivel: " + identificador);
            }
        }

        return saida;
    }

    private void executarCampanha(String identificador, Job tarefa, CampaignSpec especificacao,
            List<String> identificadores) {
        long prazoLimite = System.nanoTime() + TimeUnit.SECONDS.toNanos(especificacao.durationSeconds());
        Random aleatorio = new Random(especificacao.seed());
        List<CaseResult> casos = new ArrayList<>();
        Map<String, Integer> grupos = new TreeMap<>();

        try {
            for (int indice = 0; indice < especificacao.maxCases() && !tarefa.cancelamentoSolicitado.get()
                    && System.nanoTime() < prazoLimite; indice++) {
                ScenarioBundle referencia = geradorDeCenarios.generate(especificacao.base());
                List<Mutation> selecionado = new ArrayList<>();
                int quantidadeMutacoes = 1 + aleatorio.nextInt(especificacao.maxMutations());

                for (int indiceMutacao = 0; indiceMutacao < quantidadeMutacoes; indiceMutacao++) {
                    String identificadorMutacao = identificadores.get(aleatorio.nextInt(identificadores.size()));
                    var definicao = MutationEngine.definition(identificadorMutacao);
                    if (definicao.formats().contains("JOURNEY")) {
                        selecionado.add(new Mutation(identificadorMutacao, null, null, Map.of(), "EXPLORE"));
                        continue;
                    }

                    List<Artifact> alvos = referencia.artifacts()
                            .stream()
                            .filter(artefato -> definicao.formats().contains(artefato.format()))
                            .toList();
                    if (alvos.isEmpty()) {
                        continue;
                    }

                    Artifact artefato = alvos.get(aleatorio.nextInt(alvos.size()));
                    String alvo = artefato.format().equals("JSON")
                            ? (artefato.movement().equals("COTACAO") ? "NomeSegurado"
                                    : artefato.movement().equals("CRIVO") ? "NumeroCalculo"
                                            : artefato.movement().equals("VISTORIA") ? "NomeContato" : "NomeRazaoSocial10")
                            : artefato.format().equals("XML") ? "xmlEntrada" : null;
                    selecionado.add(new Mutation(identificadorMutacao, artefato.name(), alvo, Map.of(), "EXPLORE"));
                }

                ScenarioSpec base = especificacao.base();
                ScenarioSpec mutado = new ScenarioSpec(base.product(), base.channel(), base.profile(),
                        base.movements(), base.seed(), base.referenceDate(), base.isolated(), base.options(),
                        base.overrides(), selecionado, base.journey());
                ScenarioBundle pacote;
                String status, assinatura;

                try {
                    pacote = geradorDeCenarios.generate(mutado);
                    repositorioDePacotes.export(pacote);
                    if (especificacao.execute()) {
                        RunResult resultadoExecucao = motorDeExecucao.run(pacote, especificacao.environment(), false);
                        status = resultadoExecucao.status();
                        assinatura = String.join("|", resultadoExecucao.divergences());
                    } else {
                        ValidationResult resultado = validadorDeCenarios.validate(pacote, false);
                        status = resultado.valid() ? "STATIC_ACCEPTED" : "STATIC_REJECTED";
                        assinatura = resultado.checks()
                                .stream()
                                .filter(verificacao -> verificacao.severity().equals("ERROR"))
                                .map(Check::code)
                                .distinct()
                                .sorted()
                                .reduce((artefato, candidato) -> artefato + "|" + candidato)
                                .orElse("NO_STATIC_ERROR");
                    }

                    String assinaturaResumida = Synthetic.hash(assinatura.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                            .substring(0, 16);
                    grupos.merge(assinaturaResumida, 1, Integer::sum);
                    casos.add(new CaseResult(indice, pacote.id(), status, assinaturaResumida));
                    if (especificacao.execute() && Set.of("ENVIRONMENT_FAILURE", "CRASH", "TIMEOUT").contains(status)) {
                        tarefa.progresso = new Progress(identificador, "STOPPED", casos.size(), List.copyOf(casos),
                                Map.copyOf(grupos),
                                "Ambiente requer verificacao antes de continuar");
                        persistirProgresso(tarefa.progresso);
                        return;
                    }
                } catch (IllegalArgumentException excecao) {
                    casos.add(new CaseResult(indice, null, "INAPPLICABLE_COMBINATION", excecao.getMessage()));
                }
                tarefa.progresso = new Progress(identificador, "RUNNING", casos.size(), List.copyOf(casos),
                        Map.copyOf(grupos), null);
                persistirProgresso(tarefa.progresso);
            }
            tarefa.progresso = new Progress(identificador,
                    tarefa.cancelamentoSolicitado.get() ? "CANCELLED" : System.nanoTime() >= prazoLimite
                            ? "TIME_LIMIT" : "COMPLETED",
                    casos.size(), List.copyOf(casos), Map.copyOf(grupos), null);
        } catch (Exception excecao) {
            tarefa.progresso = new Progress(identificador, "FAILED", casos.size(), List.copyOf(casos), Map.copyOf(grupos),
                    excecao.getClass().getSimpleName() + ": " + excecao.getMessage());
        }
        persistirProgresso(tarefa.progresso);
    }

    private void persistirProgresso(Progress progresso) {
        try {
            Path diretorio = repositorioDePacotes.root().resolve("campaigns");
            Files.createDirectories(diretorio);
            Files.write(diretorio.resolve(progresso.id() + ".json"),
                    Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(progresso));
        } catch (Exception excecao) {
            throw new IllegalStateException("Falha preservando campanha", excecao);
        }
    }

    public Progress progress(String id) {
        Job tarefa = campanhasPorId.get(id);
        if (tarefa != null) {
            return tarefa.progresso;
        }

        try {
            return Catalog.JSON.readValue(
                    repositorioDePacotes.root().resolve("campaigns").resolve(UUID.fromString(id) + ".json").toFile(),
                            Progress.class);
        } catch (Exception excecao) {
            throw new IllegalArgumentException("Campanha nao encontrada");
        }
    }

    public void cancel(String id) {
        Job tarefa = campanhasPorId.get(id);
        if (tarefa == null) {
            throw new IllegalArgumentException("Campanha nao ativa");
        }
        tarefa.cancelamentoSolicitado.set(true);
    }

    /** Greedy reduction by invariant signature, preserving seed and base data. */
    public ScenarioBundle reduce(ScenarioSpec spec, java.util.function.Predicate<ScenarioBundle> reproduces) {
        ScenarioBundle original = geradorDeCenarios.generate(spec);
        if (!reproduces.test(original)) {
            throw new IllegalArgumentException("Falha nao reproduzida");
        }

        List<Mutation> restante = new ArrayList<>(spec.mutations());
        for (int indice = 0; indice < restante.size();) {
            List<Mutation> candidato = new ArrayList<>(restante);
            candidato.remove(indice);
            ScenarioSpec reduzido = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(),
                    spec.seed(), spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), candidato,
                    spec.journey());
            ScenarioBundle pacote;

            try {
                pacote = geradorDeCenarios.generate(reduzido);
                if (reproduces.test(pacote)) {
                    restante = candidato;
                    continue;
                }
            } catch (IllegalArgumentException ignorado) {
            }
            indice++;
        }

        ScenarioSpec emEdicao = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(),
                spec.seed(), spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), restante,
                spec.journey());
        for (int ocorrencia = 0; ocorrencia < emEdicao.journey().size(); ocorrencia++) {
            for (int indiceArtefato = 0; indiceArtefato < emEdicao.journey().get(ocorrencia).mutations().size();) {
                List<MovementSpec> jornada = new ArrayList<>(emEdicao.journey());
                MovementSpec item = jornada.get(ocorrencia);
                List<Mutation> mutacoes = new ArrayList<>(item.mutations());
                mutacoes.remove(indiceArtefato);
                jornada.set(ocorrencia, new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(),
                        item.referenceStep(), item.options(), item.overrides(), mutacoes));
                ScenarioSpec candidato = new ScenarioSpec(emEdicao.product(), emEdicao.channel(), emEdicao.profile(),
                        emEdicao.movements(), emEdicao.seed(), emEdicao.referenceDate(), emEdicao.isolated(),
                        emEdicao.options(), emEdicao.overrides(), emEdicao.mutations(), jornada);
                try {
                    if (reproduces.test(geradorDeCenarios.generate(candidato))) {
                        emEdicao = candidato;
                        continue;
                    }
                } catch (IllegalArgumentException ignorado) {
                }
                indiceArtefato++;
            }
        }

        return geradorDeCenarios.generate(emEdicao);
    }

    @Override
    public void close() {
        executorDeCampanhas.shutdownNow();
    }
}
