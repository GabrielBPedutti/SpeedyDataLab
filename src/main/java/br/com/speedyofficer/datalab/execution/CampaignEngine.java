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

        final AtomicBoolean cancel = new AtomicBoolean();
        volatile Progress progress;
    }

    private final ConcurrentMap<String, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fuzz-campaign");
        t.setDaemon(true);
        return t;
    });
    private final Generator generator;
    private final Validator validator;
    private final BundleStore store;
    private final ExecutionEngine runner;

    public CampaignEngine(Catalog c, BundleStore s, ExecutionEngine r) {
        generator = new Generator(c);
        validator = new Validator(c);
        store = s;
        runner = r;
    }

    public String start(CampaignSpec spec) {
        ScenarioBundle base = generator.generate(spec.base());
        if (!validator.validate(base, true).valid()) {
            throw new IllegalArgumentException("Base da campanha viola contrato estatico");
        }
        List<String> ids = applicable(spec);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Nenhuma mutacao aplicavel");
        }
        String id = UUID.randomUUID().toString();
        Job job = new Job();
        job.progress = new Progress(id, "QUEUED", 0, List.of(), Map.of(), null);
        jobs.put(id, job);
        worker.submit(() -> perform(id, job, spec, ids));
        return id;
    }

    private List<String> applicable(CampaignSpec s) {
        Set<String> formats = new HashSet<>(List.of(s.base().channel(), "JOURNEY"));
        if (!s.base().channel().equals("JSON")) {
            formats.add("BATCH");
        }
        for (Artifact a : generator.generate(s.base()).artifacts()) {
            formats.add(a.format());
        }
        List<String> out = new ArrayList<>();
        for (var d : MutationEngine.DEFINITIONS) {
            if (d.formats().stream().anyMatch(formats::contains)
                    && (s.mutationIds().isEmpty() || s.mutationIds().contains(d.id()))) {
                out.add(d.id());
            }
        }
        for (String id : s.mutationIds()) {
            if (!out.contains(id)) {
                throw new IllegalArgumentException("Mutacao indisponivel: " + id);
            }
        }
        return out;
    }

    private void perform(String id, Job job, CampaignSpec spec, List<String> ids) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(spec.durationSeconds());
        Random random = new Random(spec.seed());
        List<CaseResult> cases = new ArrayList<>();
        Map<String, Integer> groups = new TreeMap<>();
        try {
            for (int i = 0; i < spec.maxCases() && !job.cancel.get() && System.nanoTime() < deadline; i++) {
                ScenarioBundle baseline = generator.generate(spec.base());
                List<Mutation> selected = new ArrayList<>();
                int n = 1 + random.nextInt(spec.maxMutations());
                for (int m = 0; m < n; m++) {
                    String mutationId = ids.get(random.nextInt(ids.size()));
                    var def = MutationEngine.definition(mutationId);
                    if (def.formats().contains("JOURNEY")) {
                        selected.add(new Mutation(mutationId, null, null, Map.of(), "EXPLORE"));
                        continue;
                    }
                    List<Artifact> targets = baseline.artifacts()
                            .stream()
                            .filter(a -> def.formats().contains(a.format()))
                            .toList();
                    if (targets.isEmpty()) {
                        continue;
                    }
                    Artifact a = targets.get(random.nextInt(targets.size()));
                    String target = a.format().equals("JSON")
                            ? (a.movement().equals("COTACAO") ? "NomeSegurado"
                                    : a.movement().equals("CRIVO") ? "NumeroCalculo"
                                            : a.movement().equals("VISTORIA") ? "NomeContato" : "NomeRazaoSocial10")
                            : a.format().equals("XML") ? "xmlEntrada" : null;
                    selected.add(new Mutation(mutationId, a.name(), target, Map.of(), "EXPLORE"));
                }
                ScenarioSpec base = spec.base();
                ScenarioSpec mutated = new ScenarioSpec(base.product(), base.channel(), base.profile(),
                        base.movements(), base.seed(), base.referenceDate(), base.isolated(), base.options(),
                        base.overrides(), selected, base.journey());
                ScenarioBundle b;
                String status, signature;
                try {
                    b = generator.generate(mutated);
                    store.export(b);
                    if (spec.execute()) {
                        RunResult r = runner.run(b, spec.environment(), false);
                        status = r.status();
                        signature = String.join("|", r.divergences());
                    } else {
                        ValidationResult result = validator.validate(b, false);
                        status = result.valid() ? "STATIC_ACCEPTED" : "STATIC_REJECTED";
                        signature = result.checks()
                                .stream()
                                .filter(c -> c.severity().equals("ERROR"))
                                .map(Check::code)
                                .distinct()
                                .sorted()
                                .reduce((a, c) -> a + "|" + c)
                                .orElse("NO_STATIC_ERROR");
                    }
                    String sig = Synthetic.hash(signature.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                            .substring(0, 16);
                    groups.merge(sig, 1, Integer::sum);
                    cases.add(new CaseResult(i, b.id(), status, sig));
                    if (spec.execute() && Set.of("ENVIRONMENT_FAILURE", "CRASH", "TIMEOUT").contains(status)) {
                        job.progress = new Progress(id, "STOPPED", cases.size(), List.copyOf(cases), Map.copyOf(groups),
                                "Ambiente requer verificacao antes de continuar");
                        persist(job.progress);
                        return;
                    }
                } catch (IllegalArgumentException e) {
                    cases.add(new CaseResult(i, null, "INAPPLICABLE_COMBINATION", e.getMessage()));
                }
                job.progress = new Progress(id, "RUNNING", cases.size(), List.copyOf(cases), Map.copyOf(groups), null);
                persist(job.progress);
            }
            job.progress = new Progress(id,
                    job.cancel.get() ? "CANCELLED" : System.nanoTime() >= deadline ? "TIME_LIMIT" : "COMPLETED",
                    cases.size(), List.copyOf(cases), Map.copyOf(groups), null);
        } catch (Exception e) {
            job.progress = new Progress(id, "FAILED", cases.size(), List.copyOf(cases), Map.copyOf(groups),
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        persist(job.progress);
    }

    private void persist(Progress p) {
        try {
            Path dir = store.root().resolve("campaigns");
            Files.createDirectories(dir);
            Files.write(dir.resolve(p.id() + ".json"),
                    Catalog.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(p));
        } catch (Exception e) {
            throw new IllegalStateException("Falha preservando campanha", e);
        }
    }

    public Progress progress(String id) {
        Job j = jobs.get(id);
        if (j != null) {
            return j.progress;
        }
        try {
            return Catalog.JSON.readValue(
                    store.root().resolve("campaigns").resolve(UUID.fromString(id) + ".json").toFile(), Progress.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Campanha nao encontrada");
        }
    }

    public void cancel(String id) {
        Job j = jobs.get(id);
        if (j == null) {
            throw new IllegalArgumentException("Campanha nao ativa");
        }
        j.cancel.set(true);
    }

    /** Greedy reduction by invariant signature, preserving seed and base data. */
    public ScenarioBundle reduce(ScenarioSpec spec, java.util.function.Predicate<ScenarioBundle> reproduces) {
        ScenarioBundle original = generator.generate(spec);
        if (!reproduces.test(original)) {
            throw new IllegalArgumentException("Falha nao reproduzida");
        }
        List<Mutation> remaining = new ArrayList<>(spec.mutations());
        for (int i = 0; i < remaining.size();) {
            List<Mutation> candidate = new ArrayList<>(remaining);
            candidate.remove(i);
            ScenarioSpec reduced = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(),
                    spec.seed(), spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), candidate,
                    spec.journey());
            ScenarioBundle b;
            try {
                b = generator.generate(reduced);
                if (reproduces.test(b)) {
                    remaining = candidate;
                    continue;
                }
            } catch (IllegalArgumentException ignored) {
            }
            i++;
        }
        ScenarioSpec working = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(),
                spec.seed(), spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), remaining,
                spec.journey());
        for (int occurrence = 0; occurrence < working.journey().size(); occurrence++) {
            for (int index = 0; index < working.journey().get(occurrence).mutations().size();) {
                List<MovementSpec> journey = new ArrayList<>(working.journey());
                MovementSpec item = journey.get(occurrence);
                List<Mutation> mutations = new ArrayList<>(item.mutations());
                mutations.remove(index);
                journey.set(occurrence, new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(),
                        item.referenceStep(), item.options(), item.overrides(), mutations));
                ScenarioSpec candidate = new ScenarioSpec(working.product(), working.channel(), working.profile(),
                        working.movements(), working.seed(), working.referenceDate(), working.isolated(),
                        working.options(), working.overrides(), working.mutations(), journey);
                try {
                    if (reproduces.test(generator.generate(candidate))) {
                        working = candidate;
                        continue;
                    }
                } catch (IllegalArgumentException ignored) {
                }
                index++;
            }
        }
        return generator.generate(working);
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
