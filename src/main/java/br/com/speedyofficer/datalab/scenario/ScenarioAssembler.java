package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.scenario.ScenarioPayloadParser.Item;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.error;

/** Links the decoded requests and returns into an ordered journey. */
final class ScenarioAssembler {

    private ScenarioAssembler() {
    }

    static ScenarioSpec assemble(List<Item> items, long seed, LocalDate reference, LocalDate fallbackDate) {
        if (items.isEmpty()) {
            throw error("Nenhum movimento identificado");
        }
        String product = items.get(0).product();
        var journey = new ArrayList<MovementSpec>();
        var policies = new HashMap<String, String>();
        var requests = new HashMap<String, Integer>();
        String active = null;
        for (Item item : items) {
            if (!product.equals(item.product())) {
                throw error("Massa mistura produtos");
            }
            var options = new LinkedHashMap<>(item.options());
            var overrides = new LinkedHashMap<>(item.overrides());
            String proposal = String.valueOf(options.getOrDefault("proposal", "")).replaceFirst("^0+(?!$)", "");
            Integer matched = requests.get(proposal);
            if (item.returned() && item.movement().equals("EMISSAO") && matched == null) {
                var candidates = new HashSet<Integer>();
                for (int candidate : requests.values()) {
                    if (compatibleCore(journey.get(candidate).options(), options)) {
                        candidates.add(candidate);
                    }
                }
                if (candidates.size() > 1) {
                    throw error("DOC sem proposta inequivoca entre os pedidos anteriores");
                }
                if (candidates.size() == 1) {
                    matched = candidates.iterator().next();
                }
            }
            if (item.returned() && item.movement().equals("EMISSAO") && matched != null) {
                int index = matched;
                MovementSpec prior = journey.get(index);
                if (Boolean.TRUE.equals(prior.options().get("includePolicyReturn"))) {
                    throw error("Mais de um DOC para a mesma proposta");
                }
                for (String key : List.of("premiumCents", "installments", "personType", "document", "startDate",
                        "endDate", "plate", "chassis")) {
                    if (options.containsKey(key) && prior.options().containsKey(key)
                            && !options.get(key).toString().equals(prior.options().get(key).toString())) {
                        throw error("Proposta e DOC contradizem o campo " + key);
                    }
                }
                var sourceFiles = new ArrayList<Object>();
                sourceFiles.addAll((List<?>) prior.options().get("__sourceArtifacts"));
                sourceFiles.addAll((List<?>) options.get("__sourceArtifacts"));
                var merged = new LinkedHashMap<>(prior.options());
                merged.putAll(options);
                merged.put("__sourceArtifacts", sourceFiles);
                merged.remove("__referenceDate");
                if (prior.options().containsKey("proposal")) {
                    merged.put("proposal", prior.options().get("proposal"));
                }
                merged.put("includePolicyReturn", true);
                var all = new LinkedHashMap<>(prior.overrides());
                all.putAll(overrides);
                requests.values().removeIf(value -> value == index);
                journey.set(index, new MovementSpec(prior.id(), prior.movement(), prior.channel(), prior.profile(),
                        prior.referenceStep(), merged, all, List.of()));
                policies.put(policy(merged), prior.id());
                active = prior.id();
                continue;
            }
            String id = item.step() != null && item.step().matches("[A-Za-z][A-Za-z0-9_-]{0,39}")
                    ? item.step().replaceFirst("-0[12]$", "")
                    : "importado-" + (journey.size() + 1);
            if (journey.stream().anyMatch(m -> m.id().equals(id))) {
                throw error("Passos repetidos sem identificacao de ocorrencia independente");
            }
            String source = null;
            if (!List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA", "RECUSA").contains(item.movement())) {
                String previous = item.movement().equals("RENOVACAO") ? item.previousPolicy() : policy(options);
                source = policies.get(previous);
                if (source == null) {
                    if (previous.isBlank()) {
                        throw error("Movimento sem apolice de referencia");
                    }
                    options.put("existingPolicy", previous);
                }
            }
            if (item.movement().equals("EMISSAO") && !item.returned()) {
                options.put("includePolicyReturn", false);
                if (!proposal.isBlank() && requests.put(proposal, journey.size()) != null) {
                    throw error("Propostas repetidas sem vinculo inequivoco com os DOCs");
                }
            }
            Object transportDate = options.remove("__referenceDate");
            if (reference == null && transportDate != null) {
                reference = LocalDate.parse(transportDate.toString());
            }
            if (reference == null && options.containsKey("startDate")) {
                reference = LocalDate.parse(options.get("startDate").toString());
            }
            if (reference == null) {
                reference = fallbackDate;
            }
            if (reference == null) {
                throw error("Massa sem data de referencia identificavel");
            }
            var occurrence = new MovementSpec(id, item.movement(), item.channel(), item.profile(), source, options,
                    overrides, List.of());
            journey.add(occurrence);
            if (List.of("EMISSAO", "RENOVACAO", "ENDOSSO").contains(item.movement()) && !policy(options).isBlank()) {
                policies.put(policy(options), id);
                active = id;
            }
        }
        for (int i = 0; i < journey.size(); i++) {
            var item = journey.get(i);
            var options = new LinkedHashMap<>(item.options());
            var baseline = new LinkedHashMap<>(options);
            baseline.keySet().removeIf(key -> key.startsWith("__"));
            options.put("__sourceOptions", baseline);
            options.put("__sourceOverrides", new LinkedHashMap<>(item.overrides()));
            options.put("__sourceChannel", item.channel());
            options.put("__sourceProfile", item.profile());
            options.put("__sourceMovement", item.movement());
            journey.set(i, new MovementSpec(item.id(), item.movement(), item.channel(), item.profile(),
                    item.referenceStep(), options, item.overrides(), item.mutations()));
        }
        var first = journey.get(0);
        return new ScenarioSpec(product, first.channel(), first.profile(),
                journey.stream().map(MovementSpec::movement).toList(), seed, reference, false, Map.of(), Map.of(),
                List.of(), journey);
    }

    private static boolean compatibleCore(Map<String, Object> request, Map<String, Object> returned) {
        if (!request.containsKey("premiumCents") || !returned.containsKey("premiumCents")
                || !request.get("premiumCents").toString().equals(returned.get("premiumCents").toString())) {
            return false;
        }
        for (String key : List.of("installments", "personType", "document", "startDate", "endDate", "plate",
                "chassis")) {
            if (request.containsKey(key) && returned.containsKey(key)
                    && !request.get(key).toString().equals(returned.get(key).toString())) {
                return false;
            }
        }
        return true;
    }

    private static String policy(Map<String, Object> options) {
        return options.containsKey("policyNumber")
                ? "04." + options.getOrDefault("branch", "001") + "." + options.getOrDefault("portfolio", "904") + "."
                        + options.get("policyNumber")
                : "";
    }
}
