package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

final class LegacyScenarioGenerator {

    private final Catalog catalog;
    private final BasePayloads payloads;

    LegacyScenarioGenerator(Catalog catalog, BasePayloads payloads) {
        this.catalog = catalog;
        this.payloads = payloads;
    }

    ScenarioBundle generate(ScenarioSpec spec) {
        JsonNode product = catalog.product(spec.product());
        if (!PayloadConventions.contains(product.path("channels"), spec.channel())) {
            throw new IllegalArgumentException("Canal indisponivel para " + spec.product());
        }
        if (!PayloadConventions.contains(product.path("profiles"), spec.profile())) {
            throw new IllegalArgumentException("Perfil indisponivel");
        }
        for (String m : spec.movements()) {
            if (!PayloadConventions.contains(product.path("movements"), m)) {
                throw new IllegalArgumentException("Movimento indisponivel: " + m);
            }
        }
        if (spec.channel().equals("JSON") && spec.movements()
                .stream()
                .anyMatch(m -> !List.of("COTACAO", "CRIVO", "EMISSAO", "VISTORIA").contains(m))) {
            throw new IllegalArgumentException("Movimento exige continuidade batch");
        }
        List<String> sequence = new ArrayList<>();
        if (!spec.isolated()) {
            if (spec.channel().equals("JSON") && !spec.movements().contains("COTACAO")
                    && spec.movements().stream().anyMatch(m -> !m.equals("COTACAO"))) {
                sequence.add("COTACAO");
            }
            if (!spec.channel().equals("JSON") && !spec.movements().contains("EMISSAO")
                    && spec.movements().stream().anyMatch(m -> !m.equals("EMISSAO") && !m.equals("RECUSA"))) {
                sequence.add("EMISSAO");
            }
        }
        for (String m : spec.movements()) {
            sequence.add(m);
        }
        if (spec.isolated() && sequence.stream().anyMatch(m -> !List.of("EMISSAO", "COTACAO").contains(m))
                && !spec.options().containsKey("existingPolicy")) {
            throw new IllegalArgumentException("Movimento isolado exige options.existingPolicy");
        }
        for (Mutation mutation : spec.mutations()) {
            var def = MutationEngine.definition(mutation.id());
            if (!def.formats().contains("JOURNEY") && !def.formats().contains(spec.channel())) {
                throw new IllegalArgumentException("Mutacao incompativel: " + def.id());
            }
            if (def.formats().contains("JOURNEY")) {
                switch (def.id()) {
                    case "MOVEMENT_DUPLICATE":
                        sequence.add(sequence.get(sequence.size() - 1));
                        break;
                    case "MOVEMENT_REORDER":
                        Collections.reverse(sequence);
                        break;
                    case "PREREQUISITE_MISSING":
                        if (sequence.size() < 2) {
                            throw new IllegalArgumentException("Jornada sem pre-condicao removivel");
                        }
                        sequence.remove(0);
                        break;
                }
            }
        }
        Synthetic random = new Synthetic(spec.seed());
        Map<String, Object> resolved = payloads.identity(spec, random);
        List<Artifact> artifacts = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        int index = 0;
        String previous = null;
        for (String movement : sequence) {
            String stepId = String.format("%02d", ++index);
            List<String> names = new ArrayList<>();
            if (movement.equals("RENOVACAO")) {
                resolved.put("previousPolicy", resolved.get("policyFull"));
                resolved.put("proposal", "8" + random.digits("renewal:" + stepId + ":proposal", 11));
                resolved.put("policyNumber", random.digits("renewal:" + stepId + ":policy", 6));
                resolved.put("policyFull", "04." + resolved.get("branch") + ".904." + resolved.get("policyNumber"));
                resolved.put("startDate", spec.referenceDate().plusYears(1).toString());
                resolved.put("endDate", spec.referenceDate().plusYears(2).toString());
            }
            resolved.put(stepId + ".identity",
                    new LinkedHashMap<>(resolved.entrySet()
                            .stream()
                            .filter(e -> !e.getKey().contains("."))
                            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                                    (a, b) -> a, LinkedHashMap::new))));
            if (spec.channel().equals("JSON")) {
                String contract = switch (movement) {
                    case "COTACAO" -> "CotacaoRequest";
                    case "CRIVO" -> "CrivoRequest";
                    case "VISTORIA" -> "VistoriaRequest";
                    default -> "PropostaRequest";
                };
                Map<String, Object> data = payloads.jsonFields(contract, spec, resolved, movement);
                resolved.put(stepId + ".payload", data);
                names.add(ArtifactWriter.add(artifacts, stepId + "-" + movement.toLowerCase(Locale.ROOT) + ".json",
                        movement, "JAVA", "JSON", StandardCharsets.UTF_8, ArtifactWriter.bytes(data), spec));
            } else {
                if (movement.equals("EMISSAO") && spec.channel().equals("XML")) {
                    Map<String, Object> data = payloads.jsonFields("PropostaRequest", spec, resolved, movement);
                    resolved.put(stepId + ".payload", data);
                    names.add(ArtifactWriter.add(artifacts, stepId + "-emissao.xml", movement, "SOAP", "XML",
                            StandardCharsets.UTF_8, payloads.soap(data, spec).getBytes(StandardCharsets.UTF_8), spec));
                } else if (movement.equals("EMISSAO")) {
                    names.add(
                            ArtifactWriter.add(artifacts,
                                    "Envio_Emissao_Proposta_Std_Auto_" + resolved.get("proposal") + "_" + stepId
                                            + ".txt",
                                    movement, "IDA", "BATCH", PayloadConventions.encoding(spec),
                                    payloads.batch(catalog.layoutFor(spec.product(), movement, "IDA"), movement, spec,
                                            resolved),
                                    spec));
                }
                if (!movement.equals("EMISSAO") || !spec.isolated()) {
                    String layout = catalog.layoutFor(spec.product(), movement, "VOLTA");
                    String type = switch (movement) {
                        case "PARCELA" -> "COBR_P2";
                        case "COMISSAO" -> "COMISS_C4";
                        case "RECUSA" -> "DEV";
                        default -> "DOC";
                    };
                    names.add(ArtifactWriter.add(artifacts,
                            "hdi2std_" + type + "_" + resolved.get("policyNumber") + "_" + stepId + ".txt", movement,
                            "VOLTA", "BATCH", PayloadConventions.encoding(spec),
                            payloads.batch(layout, movement, spec, resolved), spec));
                }
            }
            steps.add(new Step(stepId, movement, previous == null ? List.of() : List.of(previous), names,
                    "VERIFY_PERSISTED_STATE"));
            previous = stepId;
        }
        for (Mutation m : spec.mutations()) {
            if (!MutationEngine.definition(m.id()).formats().contains("JOURNEY")
                    && artifacts.stream().noneMatch(a -> a.mutations().contains(m))) {
                throw new IllegalArgumentException("Nenhum artefato corresponde a mutacao " + m.id());
            }
        }
        try {
            String id = Synthetic
                    .hash(Catalog.JSON
                            .writeValueAsBytes(new TreeMap<>(Map.of("spec", spec, "catalog", catalog.hash()))))
                    .substring(0, 24);
            return new ScenarioBundle(id, spec, resolved, List.copyOf(steps), List.copyOf(artifacts), List.of(
                    "Validacao estatica do contrato; aceite de negocio exige execucao e verificacao no ambiente.",
                    "Retornos simulados e bindings reais devem ser configurados no perfil de ambiente."),
                    catalog.hash());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
