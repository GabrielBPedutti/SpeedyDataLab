package br.com.speedyofficer.datalab.model;

import java.time.LocalDate;
import java.util.*;

public final class Model {

    private Model() {
    }

    public record Mutation(String id, String artifact, String target, Map<String, Object> parameters,
            String expectation) {

        public Mutation {
            parameters = parameters == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(parameters));
            expectation = expectation == null ? "EXPLORE" : expectation;
        }
    }

    public record ScenarioSpec(String product, String channel, String profile, List<String> movements, long seed,
            LocalDate referenceDate, boolean isolated, Map<String, Object> options, Map<String, Object> overrides,
            List<Mutation> mutations, List<MovementSpec> journey) {

        public ScenarioSpec(String product, String channel, String profile, List<String> movements, long seed,
                LocalDate referenceDate, boolean isolated, Map<String, Object> options, Map<String, Object> overrides,
                List<Mutation> mutations) {
            this(product, channel, profile, movements, seed, referenceDate, isolated, options, overrides, mutations,
                    List.of());
        }

        public ScenarioSpec {
            product = product == null ? "SA" : product;
            channel = channel == null ? "BATCH" : channel;
            profile = profile == null ? (product.equals("SA") ? "RCF" : "PADRAO") : profile;
            movements = movements == null || movements.isEmpty() ? List.of("EMISSAO") : List.copyOf(movements);
            referenceDate = referenceDate == null ? LocalDate.of(2026, 9, 30) : referenceDate;

            // A ordenação fixa das opções e personalizações estabiliza a serialização.
            options = options == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(options));
            overrides = overrides == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(overrides));
            mutations = mutations == null ? List.of() : List.copyOf(mutations);
            journey = journey == null ? List.of() : List.copyOf(journey);
        }
    }

    public record MovementSpec(String id, String movement, String channel, String profile, String referenceStep,
            Map<String, Object> options, Map<String, Object> overrides, List<Mutation> mutations) {

        public MovementSpec {
            if (id == null || !id.matches("[A-Za-z][A-Za-z0-9_-]{0,39}")) {
                throw new IllegalArgumentException("Identificador de movimento invalido");
            }
            if (movement == null) {
                throw new IllegalArgumentException("Movimento obrigatorio");
            }
            options = options == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(options));
            overrides = overrides == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(overrides));
            mutations = mutations == null ? List.of() : List.copyOf(mutations);
        }
    }

    public record Artifact(String name, String movement, String direction, String format, String encoding,
            String sha256, String baseSha256, String contentBase64, String baseContentBase64,
            List<Mutation> mutations) {
    }

    public record Step(String id, String movement, List<String> dependsOn, List<String> artifacts, String expectation) {
    }

    public record ScenarioBundle(String id, ScenarioSpec spec, Map<String, Object> resolved, List<Step> steps,
            List<Artifact> artifacts, List<String> warnings, String catalogHash) {
    }

    public record Check(String code, String severity, String target, String message) {
    }

    public record ValidationResult(boolean valid, String level, List<Check> checks) {
    }

    public record RunResult(String id, String bundleId, String status, List<Map<String, Object>> steps,
            List<String> divergences, String evidenceDirectory) {
    }

    public record CampaignSpec(ScenarioSpec base, long seed, int maxCases, int maxMutations, int durationSeconds,
            boolean execute, String environment, List<String> mutationIds) {

        public CampaignSpec {
            if (base == null) {
                throw new IllegalArgumentException("base obrigatoria");
            }
            if (maxCases < 1 || maxCases > 10000) {
                throw new IllegalArgumentException("maxCases deve estar entre 1 e 10000");
            }
            if (maxMutations < 1 || maxMutations > 10) {
                throw new IllegalArgumentException("maxMutations deve estar entre 1 e 10");
            }
            if (durationSeconds < 1 || durationSeconds > 86400) {
                throw new IllegalArgumentException("durationSeconds deve estar entre 1 e 86400");
            }
            mutationIds = mutationIds == null ? List.of() : List.copyOf(mutationIds);
        }
    }
}
