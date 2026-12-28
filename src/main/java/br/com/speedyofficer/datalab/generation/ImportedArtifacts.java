package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static br.com.speedyofficer.datalab.generation.ImportedValues.error;
import static br.com.speedyofficer.datalab.generation.ImportedValues.map;
import static br.com.speedyofficer.datalab.generation.ImportedValues.normal;
import static br.com.speedyofficer.datalab.generation.ImportedValues.text;
import static br.com.speedyofficer.datalab.generation.ImportedValues.union;
import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

/** Regenerates reviewed imports by changing approved literal intervals only. */
public final class ImportedArtifacts {

    private final Catalog catalog;
    private static final String SOURCES = "__sourceArtifacts", BASELINE = "__sourceOptions";
    private static final Set<String> EDITABLE = Set.of("plate", "chassis", "personType", "document", "policyNumber",
            "branch", "portfolio", "premiumCents", "installments", "paymentCode", "startDate", "endDate", "effectDate",
            "proposal", "materialLimitCents", "bodilyLimitCents", "commissionBasisPoints");

    public ImportedArtifacts(Catalog catalog) {
        this.catalog = catalog;
    }

    public static boolean hasSources(ScenarioSpec spec) {
        return spec.journey().stream().anyMatch(m -> m.options().containsKey(SOURCES));
    }

    public ScenarioBundle generate(ScenarioSpec spec) {
        var editor = new ImportedArtifactEditor(catalog);
        var cleanItems = new ArrayList<MovementSpec>();
        for (MovementSpec item : spec.journey()) {
            var options = new LinkedHashMap<>(item.options());
            options.keySet().removeIf(key -> key.startsWith("__"));
            if (item.options().containsKey(SOURCES)) {
                editor.changedBrokerOverrides(item);
                if (item.options().containsKey("__sourceChannel")
                        && !item.channel().equals(item.options().get("__sourceChannel"))
                        || item.options().containsKey("__sourceProfile")
                                && !item.profile().equals(item.options().get("__sourceProfile"))
                        || item.options().containsKey("__sourceMovement")
                                && !item.movement().equals(item.options().get("__sourceMovement"))) {
                    throw error("Alteracao de canal, cobertura ou movimento exige nova massa");
                }
                options.keySet()
                        .retainAll(Set.of("branch", "portfolio", "policyNumber", "proposal", "existingPolicy",
                                "includePolicyReturn", "personType", "document"));
            }
            cleanItems.add(
                    new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(), item.referenceStep(),
                            options, item.options().containsKey(SOURCES) ? Map.of() : item.overrides(), List.of()));
        }
        var clean = new ScenarioSpec(spec.product(), spec.channel(), spec.profile(), spec.movements(), spec.seed(),
                spec.referenceDate(), spec.isolated(), spec.options(), spec.overrides(), List.of(), cleanItems);
        var payloads = new BasePayloads(catalog);
        ScenarioBundle base = clean.journey().isEmpty() ? new LegacyScenarioGenerator(catalog, payloads).generate(clean)
                : new JourneyGenerator(catalog, payloads).generate(clean);
        var artifacts = new ArrayList<Artifact>();
        var steps = new ArrayList<Step>();
        var terminal = new HashMap<String, String>();
        String previous = null;
        for (MovementSpec item : spec.journey()) {
            List<Map<String, Object>> templates = templates(item);
            var deps = new ArrayList<String>();
            if (previous != null) {
                deps.add(previous);
            }
            if (item.referenceStep() != null && terminal.containsKey(item.referenceStep())
                    && !deps.contains(terminal.get(item.referenceStep()))) {
                deps.add(terminal.get(item.referenceStep()));
            }
            if (templates.isEmpty()) {
                for (Step step : base.steps()) {
                    if (step.id().startsWith(item.id() + "-")) {
                        for (String name : step.artifacts()) {
                            artifacts.add(base.artifacts()
                                    .stream()
                                    .filter(a -> a.name().equals(name))
                                    .findFirst()
                                    .orElseThrow());
                        }
                        steps.add(new Step(step.id(), step.movement(), List.copyOf(deps), step.artifacts(),
                                step.expectation()));
                        deps = new ArrayList<>(List.of(step.id()));
                        previous = step.id();
                    }
                }
            } else {
                Map<String, Object> baseline = map(item.options().get(BASELINE));
                var changed = new HashSet<String>();
                Map<String, Object> brokerEdits = editor.changedBrokerOverrides(item);
                var brokerHandled = new HashSet<String>();
                for (String key : union(item.options().keySet(), baseline.keySet())) {
                    if (!key.startsWith("__")
                            && !Objects.equals(normal(item.options().get(key)), normal(baseline.get(key)))) {
                        changed.add(key);
                    }
                }
                for (String key : changed) {
                    if (!EDITABLE.contains(key)) {
                        throw error("Alteracao importada sem mapeamento: " + key);
                    }
                }
                int index = 0;
                var handled = new HashSet<String>();
                for (var template : templates) {
                    String format = text(template, "format"), encoding = text(template, "encoding"),
                            direction = text(template, "direction");
                    Charset charset = Charset.forName(encoding);
                    byte[] bytes = Base64.getDecoder().decode(text(template, "contentBase64"));
                    var editOptions = new LinkedHashMap<>(item.options());
                    editOptions.put("__coBrokerEdits", brokerEdits);
                    if (!changed.isEmpty() || !brokerEdits.isEmpty()) {
                        bytes = editor.edit(bytes, charset, format, template, editOptions, baseline, changed, handled);
                    }
                    if (format.equals("XML")) {
                        brokerHandled.addAll(brokerEdits.keySet());
                    }
                    String id = item.id() + "-" + String.format("%02d", ++index), name = id + "-importado."
                            + (format.equals("XML") ? "xml" : format.equals("JSON") ? "json" : "txt");
                    byte[] mutated = bytes;
                    var applied = new ArrayList<Mutation>();
                    for (Mutation mutation : concat(spec.mutations(), item.mutations())) {
                        if (MutationEngine.definition(mutation.id()).formats().contains("JOURNEY")) {
                            throw error("Mutacao de jornada importada exige mapeamento explicito");
                        }
                        if (MutationEngine.definition(mutation.id()).formats().contains(format)
                                && (mutation.artifact() == null || mutation.artifact().equals(item.id())
                                        || mutation.artifact().equals(name))) {
                            mutated = new MutationEngine().apply(mutated, format, charset, mutation);
                            applied.add(mutation);
                        }
                    }
                    artifacts.add(new Artifact(name, item.movement(), direction, format, encoding,
                            Synthetic.hash(mutated), Synthetic.hash(bytes), Base64.getEncoder().encodeToString(mutated),
                            Base64.getEncoder().encodeToString(bytes), List.copyOf(applied)));
                    steps.add(
                            new Step(id, item.movement(), List.copyOf(deps), List.of(name), "VERIFY_PERSISTED_STATE"));
                    deps = new ArrayList<>(List.of(id));
                    previous = id;
                }
                requireHandled(changed, handled);
                if (!brokerHandled.containsAll(brokerEdits.keySet())) {
                    throw error("Co-corretor importado exige proposta XML");
                }
            }
            if (previous != null) {
                terminal.put(item.id(), previous);
            }
        }
        try {
            return new ScenarioBundle(
                    Synthetic.hash(Catalog.JSON.writeValueAsBytes(Map.of("spec", spec, "catalog", catalog.hash())))
                            .substring(0, 24),
                    spec, base.resolved(), List.copyOf(steps), List.copyOf(artifacts), base.warnings(), catalog.hash());
        } catch (Exception e) {
            throw error("Falha montando cenario importado");
        }
    }

    private static void requireHandled(Set<String> changed, Set<String> handled) {
        for (String key : changed) {
            if (!handled.contains(key)) {
                throw error("Campo alterado ausente ou sem mapeamento no artefato: " + key);
            }
        }
    }

    private static List<Map<String, Object>> templates(MovementSpec item) {
        Object value = item.options().get(SOURCES);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw error("Artefatos de origem invalidos");
        }
        return list.stream().map(ImportedValues::map).toList();
    }

    private static List<Mutation> concat(List<Mutation> a, List<Mutation> b) {
        var result = new ArrayList<>(a);
        result.addAll(b);
        return result;
    }

}
