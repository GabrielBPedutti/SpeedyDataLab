package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TaxDocument;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.MovementSpec;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioBundle;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;
import static br.com.speedyofficer.datalab.model.Model.Step;

/** Explicit occurrence order; no deduplication or implicit insertion of movements. */
final class JourneyGenerator {

    private final Catalog catalog;
    private final BasePayloads payloads;

    JourneyGenerator(Catalog catalog, BasePayloads payloads) {
        this.catalog = catalog;
        this.payloads = payloads;
    }

    ScenarioBundle generate(ScenarioSpec spec) {
        if (spec.journey().size() > 100) {
            throw new IllegalArgumentException("Jornada limitada a 100 ocorrencias");
        }
        List<Artifact> artifacts = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        Map<String, Object> resolved = new LinkedHashMap<>();
        Map<String, Map<String, Object>> states = new LinkedHashMap<>();
        Map<String, String> terminalSteps = new HashMap<>();
        Set<String> ids = new HashSet<>(), usedPolicies = new HashSet<>();
        Map<String, Object> active = null;
        String activeId = null, previous = null;
        List<String> warnings = new ArrayList<>();
        for (MovementSpec occurrence : spec.journey()) {
            int artifactStart = artifacts.size();
            if (!ids.add(occurrence.id())) {
                throw new IllegalArgumentException("Ocorrencia duplicada: " + occurrence.id());
            }
            String movement = occurrence.movement();
            String channel = occurrence.channel() == null ? spec.channel() : occurrence.channel();
            String profile = occurrence.profile() == null ? spec.profile() : occurrence.profile();
            JsonNode product = catalog.product(spec.product());
            if (!contains(product.path("movements"), movement) || !contains(product.path("channels"), channel)
                    || !contains(product.path("profiles"), profile)) {
                throw new IllegalArgumentException(occurrence.id() + ": movimento, canal ou perfil indisponivel");
            }
            boolean java = channel.equals("JSON");
            if (java && !List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA").contains(movement)) {
                throw new IllegalArgumentException(occurrence.id() + ": movimento exige BATCH");
            }
            if (!java && List.of("COTACAO", "CRIVO", "VISTORIA").contains(movement)) {
                throw new IllegalArgumentException(occurrence.id() + ": movimento exige JSON");
            }
            if (channel.equals("XML") && !movement.equals("EMISSAO")) {
                throw new IllegalArgumentException(
                        occurrence.id() + ": XML disponivel para emissao; continuidade exige BATCH");
            }
            Map<String, Object> options = new TreeMap<>(spec.options());
            options.putAll(occurrence.options());
            options.put("identitySeed", spec.seed());
            Map<String, Object> overrides = new TreeMap<>(spec.overrides());
            overrides.putAll(occurrence.overrides());
            canonicalOverrides(options, overrides, spec.product());
            Map<String, Object> source = active;
            String sourceId = activeId;
            if (occurrence.referenceStep() != null && !occurrence.referenceStep().isBlank()) {
                source = states.get(occurrence.referenceStep());
                sourceId = occurrence.referenceStep();
                if (source == null) {
                    throw new IllegalArgumentException(
                            occurrence.id() + ": referencia deve apontar para uma ocorrencia anterior existente");
                }
            }
            if (options.containsKey("existingPolicy") && !options.get("existingPolicy").toString().isBlank()) {
                source = new LinkedHashMap<>(payloads.identity(
                        local(spec, channel, profile, options, Map.of(), List.of()), new Synthetic(spec.seed())));
                String full = options.get("existingPolicy").toString();
                String[] parts = full.split("\\.");
                if (parts.length != 4 || !parts[0].equals("04") || !parts[1].matches("\\d{3}")
                        || !parts[2].matches("\\d{3}") || !parts[3].matches("\\d{6}")) {
                    throw new IllegalArgumentException(occurrence.id()
                            + ": referencia completa exige 04.sucursal.carteira.apolice (3/3/6 digitos)");
                }
                source.put("branch", parts[1]);
                source.put("portfolio", parts[2]);
                source.put("policyNumber", parts[3]);
                source.put("policyFull", full);
                source.put("cancelled", false);
                sourceId = null;
            }
            boolean needsPolicy = !java && !List.of("EMISSAO", "RECUSA").contains(movement);
            if (needsPolicy && (source == null
                    || !Boolean.TRUE.equals(source.get("policyReady")) && !options.containsKey("existingPolicy"))) {
                throw new IllegalArgumentException(occurrence.id()
                        + ": adicione emissao/apolice anterior ou informe referencia existente completa");
            }
            if (needsPolicy && Boolean.TRUE.equals(source.get("cancelled"))) {
                throw new IllegalArgumentException(
                        occurrence.id() + ": apolice cancelada; selecione outra referencia ou use mutacao de jornada");
            }
            Synthetic random = new Synthetic(spec.seed());
            Map<String, Object> identity = source == null
                    ? payloads.identity(local(spec, channel, profile, options, Map.of(), List.of()), random)
                    : new LinkedHashMap<>(source);
            String sourcePolicy = source == null ? "" : source.get("policyFull").toString();
            if (movement.equals("EMISSAO") || movement.equals("RENOVACAO")) {
                if (movement.equals("EMISSAO") && source != null && Boolean.TRUE.equals(source.get("policyReady"))) {
                    identity = payloads.identity(local(spec, channel, profile, options, Map.of(), List.of()), random);
                }
                identity.put("proposal",
                        options.getOrDefault("proposal",
                                (spec.product().equals("SA") && channel.equals("BATCH") ? "0" : "8")
                                        + random.digits(occurrence.id() + ":proposal", 11)));
                identity.put("policyNumber",
                        options.getOrDefault("policyNumber", random.digits(occurrence.id() + ":policy", 6)));
                if (movement.equals("RENOVACAO")) {
                    identity.put("previousPolicy", sourcePolicy);
                    LocalDate next = LocalDate.parse(source.get("endDate").toString());
                    identity.put("startDate", next.toString());
                    identity.put("endDate", next.plusYears(1).toString());
                } else {
                    identity.put("previousPolicy", "");
                }
                identity.put("cancelled", false);
                identity.put("policyReady", !spec.product().equals("ACZurich")
                        && !Boolean.FALSE.equals(options.get("includePolicyReturn")));
            }
            try {
                applyOptions(identity, options, profile, spec.product());
            } catch (java.time.DateTimeException e) {
                throw new IllegalArgumentException(occurrence.id() + ": data invalida");
            }
            if (spec.product().equals("SA") && channel.equals("BATCH")) {
                identity.putIfAbsent("paymentCode", "05");
            }
            if (spec.product().equals("SA") && channel.equals("BATCH") && movement.equals("EMISSAO")) {
                identity.put("proposal", PayloadConventions.saBatchProposal(identity.get("proposal").toString()));
            }
            if (!options.containsKey("contractType")) {
                identity.put("contractType", switch (movement) {
                    case "ENDOSSO" -> "4";
                    case "CANCELAMENTO" -> "12";
                    case "RENOVACAO" -> "15";
                    default -> "1";
                });
            }
            identity.put("endorsementNumber", options.getOrDefault("endorsementNumber",
                    movement.equals("ENDOSSO") ? String.valueOf(spec.journey().indexOf(occurrence)) : "0"));
            if (movement.equals("EMISSAO") || movement.equals("RENOVACAO")) {
                if (!usedPolicies.add(identity.get("policyFull").toString())) {
                    throw new IllegalArgumentException(
                            occurrence.id() + ": colisao de apolice; altere numero ou sucursal");
                }
            }
            if (movement.equals("CANCELAMENTO")) {
                identity.put("cancelled", true);
            }
            identity.put("sourcePolicy", sourcePolicy);
            identity.put("sourceOccurrence", sourceId == null ? "" : sourceId);
            identity.put("profile", profile);
            List<Mutation> applied = new ArrayList<>(spec.mutations());
            applied.addAll(occurrence.mutations());
            List<Mutation> byteMutations = applied.stream()
                    .filter(m -> !MutationEngine.definition(m.id()).formats().contains("JOURNEY"))
                    .toList();
            for (Mutation m : byteMutations) {
                if (!MutationEngine.definition(m.id())
                        .formats()
                        .stream()
                        .anyMatch(f -> f.equals(channel) || f.equals("BATCH")
                                && (!java || movement.equals("EMISSAO") && !spec.product().equals("ACZurich")))) {
                    throw new IllegalArgumentException(occurrence.id() + ": mutacao incompativel " + m.id());
                }
            }
            JsonNode fields = catalog.generationFields(spec.product(), movement, channel);
            validateOverrides(overrides, fields, identity, profile);
            if (movement.equals("EMISSAO") && Boolean.FALSE.equals(options.get("includePolicyReturn"))
                    && overrides.keySet().stream().anyMatch(k -> k.startsWith("batch.VOLTA."))) {
                throw new IllegalArgumentException(
                        occurrence.id() + ": personalizacoes de retorno exigem o Passo 02 habilitado");
            }
            ScenarioSpec local = local(spec, channel, profile, options, overrides, byteMutations);
            List<String> names = new ArrayList<>();
            List<String> dependencies = new ArrayList<>();
            if (previous != null) {
                dependencies.add(previous);
            }
            if (sourceId != null && terminalSteps.containsKey(sourceId)
                    && !dependencies.contains(terminalSteps.get(sourceId))) {
                dependencies.add(terminalSteps.get(sourceId));
            }
            String first = occurrence.id() + "-01", terminal = first;
            if (java) {
                String contract = switch (movement) {
                    case "COTACAO" -> "CotacaoRequest";
                    case "CRIVO" -> "CrivoRequest";
                    case "VISTORIA" -> "VistoriaRequest";
                    default -> "PropostaRequest";
                };
                Map<String, Object> data = payloads.jsonFields(contract, local, identity, movement);
                resolved.put(first + ".payload", data);
                names.add(ArtifactWriter.add(artifacts, first + "-" + movement.toLowerCase(Locale.ROOT) + ".json",
                        movement, "JAVA", "JSON", StandardCharsets.UTF_8, bytes(data), local));
            } else if (movement.equals("EMISSAO")) {
                if (channel.equals("XML")) {
                    Map<String, Object> data = payloads.jsonFields("PropostaRequest", local, identity, movement);
                    for (var entry : overrides.entrySet()) {
                        if (entry.getKey().startsWith("xml.")) {
                            String xmlName = entry.getKey().substring(4);
                            data.keySet().removeIf(key -> key.equalsIgnoreCase(xmlName) || key.equals(entry.getKey()));
                            data.put(entry.getKey(), entry.getValue());
                        }
                    }
                    resolved.put(first + ".payload", data);
                    names.add(ArtifactWriter.add(artifacts, first + "-emissao.xml", movement, "SOAP", "XML",
                            StandardCharsets.UTF_8, payloads.soap(data, local).getBytes(StandardCharsets.UTF_8),
                            local));
                } else {
                    names.add(
                            ArtifactWriter.add(artifacts,
                                    "Envio_Emissao_Proposta_Std_Auto_" + identity.get("proposal") + "_" + first
                                            + ".txt",
                                    movement, "IDA", "BATCH", PayloadConventions.encoding(local),
                                    payloads.batch(catalog.layoutFor(spec.product(), movement, "IDA"), movement, local,
                                            identity),
                                    local));
                }
            }
            if (!names.isEmpty()) {
                steps.add(new Step(first, movement, List.copyOf(dependencies), List.copyOf(names),
                        "VERIFY_PERSISTED_STATE"));
            }
            if ((!java || movement.equals("EMISSAO") && !spec.product().equals("ACZurich"))
                    && (!movement.equals("EMISSAO") || !Boolean.FALSE.equals(options.get("includePolicyReturn")))) {
                terminal = movement.equals("EMISSAO") ? occurrence.id() + "-02" : first;
                String type = switch (movement) {
                    case "PARCELA" -> "COBR_P2";
                    case "COMISSAO" -> "COMISS_C4";
                    case "RECUSA" -> "DEV";
                    default -> "DOC";
                };
                String name = ArtifactWriter.add(artifacts,
                        "hdi2std_" + type + "_" + identity.get("policyNumber") + "_" + terminal + ".txt", movement,
                        "VOLTA", "BATCH", PayloadConventions.encoding(local),
                        payloads.batch(catalog.layoutFor(spec.product(), movement, "VOLTA"), movement, local, identity),
                        local);
                steps.add(new Step(terminal, movement,
                        movement.equals("EMISSAO") ? List.of(first) : List.copyOf(dependencies), List.of(name),
                        "VERIFY_PERSISTED_STATE"));
            }
            for (Mutation m : occurrence.mutations()) {
                if (!MutationEngine.definition(m.id()).formats().contains("JOURNEY")
                        && artifacts.subList(artifactStart, artifacts.size())
                                .stream()
                                .noneMatch(a -> a.mutations().contains(m))) {
                    throw new IllegalArgumentException(
                            occurrence.id() + ": nenhum artefato corresponde a mutacao " + m.id());
                }
            }
            states.put(occurrence.id(), new LinkedHashMap<>(identity));
            resolved.put(occurrence.id() + ".identity", new LinkedHashMap<>(identity));
            resolved.put(terminal + ".identity", new LinkedHashMap<>(identity));
            if (!List.of("PARCELA", "COMISSAO", "RECUSA").contains(movement)) {
                active = identity;
                activeId = occurrence.id();
            }
            terminalSteps.put(occurrence.id(), terminal);
            previous = terminal;
        }
        // Journey corruption happens after resolving a valid base; payloads are not repaired.
        List<Mutation> journeyMutations = new ArrayList<>(spec.mutations());
        for (MovementSpec item : spec.journey()) {
            for (Mutation m : item.mutations()) {
                if (MutationEngine.definition(m.id()).formats().contains("JOURNEY")) {
                    journeyMutations.add(new Mutation(m.id(), item.id(), m.target(), m.parameters(), m.expectation()));
                }
            }
        }
        for (Mutation m : journeyMutations) {
            if (MutationEngine.definition(m.id()).formats().contains("JOURNEY")) {
                int at = m.artifact() == null ? steps.size() - 1
                        : java.util.stream.IntStream.range(0, steps.size())
                                .filter(i -> steps.get(i).id().startsWith(m.artifact() + "-"))
                                .findFirst()
                                .orElse(-1);
                if (at < 0) {
                    throw new IllegalArgumentException("Alvo da mutacao de jornada ausente");
                }
                Step target = steps.get(at);
                switch (m.id()) {
                    case "MOVEMENT_DUPLICATE" -> steps.add(at + 1, new Step(target.id() + "-duplicate",
                            target.movement(), target.dependsOn(), target.artifacts(), target.expectation()));
                    case "MOVEMENT_REORDER" -> Collections.reverse(steps);
                    case "PREREQUISITE_MISSING" -> steps.remove(m.artifact() == null ? 0 : at);
                    default -> throw new IllegalArgumentException("Mutacao de jornada desconhecida");
                }
                warnings.add("Mutacao de jornada aplicada: " + m.id());
            }
        }
        for (Mutation m : spec.mutations()) {
            if (!MutationEngine.definition(m.id()).formats().contains("JOURNEY")
                    && artifacts.stream().noneMatch(a -> a.mutations().contains(m))) {
                throw new IllegalArgumentException("Nenhum artefato corresponde a mutacao " + m.id());
            }
        }
        warnings.add("Contrato estatico verificado; aceite de negocio depende de validacao no runtime.");
        String id = Synthetic.hash(bytes(new TreeMap<>(Map.of("spec", spec, "catalog", catalog.hash()))))
                .substring(0, 24);
        return new ScenarioBundle(id, spec, resolved, List.copyOf(steps), List.copyOf(artifacts), List.copyOf(warnings),
                catalog.hash());
    }

    private ScenarioSpec local(ScenarioSpec spec, String channel, String profile, Map<String, Object> options,
            Map<String, Object> overrides, List<Mutation> mutations) {
        return new ScenarioSpec(spec.product(), channel, profile, List.of("EMISSAO"), spec.seed(), spec.referenceDate(),
                false, options, overrides, mutations);
    }

    private static byte[] bytes(Object object) {
        try {
            return Catalog.JSON.writeValueAsBytes(object);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean contains(JsonNode array, String value) {
        for (JsonNode n : array) {
            if (n.asText().equals(value)) {
                return true;
            }
        }
        return false;
    }

    private void applyOptions(Map<String, Object> x, Map<String, Object> options, String profile, String product) {
        for (String key : List.of("branch", "portfolio", "policyNumber", "proposal", "startDate", "endDate",
                "birthDate", "plate", "chassis", "fipe", "postalCode", "effectDate", "contractType",
                "endorsementNumber", "cancelReason", "parcelNumber", "paymentCode", "personType", "modelYear",
                "materialLimitCents", "bodilyLimitCents", "usageCode")) {
            if (options.containsKey(key)) {
                x.put(key, options.get(key).toString());
            }
        }
        if (!x.get("branch").toString().matches("\\d{3}") || !x.get("portfolio").toString().matches("\\d{3}")
                || !x.get("policyNumber").toString().matches("\\d{6}")) {
            throw new IllegalArgumentException("Sucursal/carteira exigem 3 digitos; apolice exige 6");
        }
        x.put("policyFull", "04." + x.get("branch") + "." + x.get("portfolio") + "." + x.get("policyNumber"));
        LocalDate start = LocalDate.parse(x.get("startDate").toString()),
                end = LocalDate.parse(x.get("endDate").toString());
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("Fim da vigencia deve ser posterior ao inicio");
        }
        if (options.containsKey("installments")) {
            x.put("installments", number(options, "installments", 1, 12));
        }
        if (options.containsKey("premiumCents")) {
            x.put("premiumCents", number(options, "premiumCents", 1, 1000000000L));
        }
        long premium = ((Number) x.get("premiumCents")).longValue(), iof = premium * 738 / 10000;
        x.put("iofCents", iof);
        x.put("totalCents", premium + iof);
        long commission = options.containsKey("commissionBasisPoints")
                ? number(options, "commissionBasisPoints", 0, 10000)
                : Long.parseLong(x.getOrDefault("commissionBasisPoints", 1000).toString());
        x.put("commissionBasisPoints", commission);
        x.put("commissionCents", premium * commission / 10000);
        for (String key : List.of("materialLimitCents", "bodilyLimitCents")) {
            if (options.containsKey(key)) {
                x.put(key, number(options, key, 0, 100000000000L));
            }
        }
        x.put("package", product.equals("SA") ? (profile.equals("RCF") ? "6" : "1") : "0001");
        Synthetic random = new Synthetic(Long.parseLong(options.getOrDefault("identitySeed", 0).toString()));
        if ("2".equals(x.get("personType")) && !TaxDocument.validCnpj(x.get("cpf").toString())) {
            x.put("cpf", TaxDocument.cnpj(random.digits("company", 8) + "0001"));
        }
        if ("1".equals(x.get("personType")) && !TaxDocument.validCpf(x.get("cpf").toString())) {
            x.put("cpf", random.cpf("insured"));
        }
        if (options.containsKey("document")) {
            x.put("cpf", options.get("document"));
        }
    }

    private void canonicalOverrides(Map<String, Object> options, Map<String, Object> overrides, String product) {
        Map<String, Object> mapped = new HashMap<>();
        for (var entry : overrides.entrySet()) {
            String field = entry.getKey().substring(entry.getKey().lastIndexOf('.') + 1).replaceAll("\\[\\d+\\]$", "");
            String name = Synthetic.normalized(field);
            String value = String.valueOf(entry.getValue());
            String key = null;
            if (name.contains("sucursal")) {
                key = "branch";
            } else if (product.equals("SA") && entry.getKey().startsWith("batch.IDA.")
                    && name.equals("codigoformapagamento")) {
                key = "paymentCode";
            } else if (name.equals("carteira")) {
                key = "portfolio";
            } else if (name.equals("apolice") || name.contains("numeroapolice") && !name.contains("anterior")
                    || name.contains("numerodaapolice") && !name.contains("anterior")) {
                key = "policyNumber";
            } else if (name.equals("numeroproposta05") || name.equals("numeroproposta")
                    || name.equals("numerodaproposta") || name.equals("codigodaproposta")) {
                key = "proposal";
            } else if (List
                    .of("cpfcnpj10", "numerocpfcgc10", "numerocpfcnpj10", "cpfcgc10", "cpfcnpjdocliente",
                            "numerodocpfcnpjdocliente", "numerocpfcnpjsegurado", "numerocpfcgcsegurado", "documento")
                    .contains(name)) {
                TaxDocument.Parsed parsed = TaxDocument.parse(field, value);
                if (!TaxDocument.validCpf(parsed.value()) && !TaxDocument.validCnpj(parsed.value())) {
                    throw new IllegalArgumentException("Documento invalido: " + entry.getKey());
                }
                key = "document";
                value = parsed.value();
            } else if (name.equals("endosso") || name.contains("numero") && name.contains("endosso")) {
                key = "endorsementNumber";
            } else if (name.startsWith("tipopessoa")) {
                key = "personType";
            } else if (name.contains("chassi") && !name.startsWith("indicador")) {
                key = "chassis";
            } else if (name.equals("placa") || name.equals("placa20")) {
                key = "plate";
            } else if (name.startsWith("tipousoveiculo") || name.contains("tipodeuso")) {
                key = "usageCode";
            }
            if (key != null) {
                if (List.of("branch", "portfolio", "policyNumber").contains(key)) {
                    int width = key.equals("policyNumber") ? 6 : 3;
                    if (value.length() > width && value.substring(0, value.length() - width).matches("0+")) {
                        value = value.substring(value.length() - width);
                    }
                }
                if (mapped.containsKey(key) && !mapped.get(key).equals(value)
                        || options.containsKey(key) && !options.get(key).toString().equals(value)) {
                    throw new IllegalArgumentException(
                            "Overrides conflitantes para " + key + "; use um unico valor coerente");
                }
                mapped.put(key, value);
            }
        }
        options.putAll(mapped);
    }

    private long number(Map<String, Object> options, String key, long min, long max) {
        try {
            long n = Long.parseLong(options.get(key).toString());
            if (n < min || n > max) {
                throw new IllegalArgumentException();
            }
            return n;
        } catch (Exception e) {
            throw new IllegalArgumentException("Opcao fora dos limites: " + key);
        }
    }

    private void validateOverrides(Map<String, Object> overrides, JsonNode fields, Map<String, Object> identity,
            String profile) {
        for (var entry : overrides.entrySet()) {
            String key = (entry.getKey().startsWith("request.") ? entry.getKey().replaceAll("\\.\\d+\\.", ".*.")
                    : entry.getKey()).replaceAll("\\[\\d+\\]$", "");
            JsonNode definition = null;
            if (entry.getKey().matches(".*\\[0\\]$|.*\\.0\\..*")) {
                throw new IllegalArgumentException("Indice de colecao inicia em 1: " + entry.getKey());
            }
            for (JsonNode f : fields) {
                if (f.path("key").asText().equals(key) || f.path("name").asText().equals(entry.getKey())) {
                    definition = f;
                    break;
                }
            }
            if (definition == null) {
                throw new IllegalArgumentException("Campo indisponivel nesta ocorrencia: " + entry.getKey());
            }
            var requestIndex = java.util.regex.Pattern
                    .compile("request\\.(PropostaParcelaRequest|PropostaCoberturaRequest)\\.(\\d+)\\.")
                    .matcher(entry.getKey());
            if (requestIndex.find()) {
                long maximum = requestIndex.group(1).equals("PropostaParcelaRequest")
                        ? ((Number) identity.get("installments")).longValue()
                        : profile.equals("RCF") ? 2 : 3;
                if (Long.parseLong(requestIndex.group(2)) > maximum) {
                    throw new IllegalArgumentException("Indice fora da colecao gerada: " + entry.getKey());
                }
            }
            var batchIndex = java.util.regex.Pattern.compile("batch\\.[^.]+\\.([^.]+)\\..*\\[(\\d+)\\]$")
                    .matcher(entry.getKey());
            if (batchIndex.find()) {
                long maximum = List.of("15", "CR").contains(batchIndex.group(1))
                        ? ((Number) identity.get("installments")).longValue()
                        : List.of("CC", "50").contains(batchIndex.group(1)) ? profile.equals("RCF") ? 2 : 3 : 1;
                if (Long.parseLong(batchIndex.group(2)) > maximum) {
                    throw new IllegalArgumentException("Indice fora dos registros gerados: " + entry.getKey());
                }
            }
            Object value = entry.getValue();
            String text = value == null ? "" : value.toString();
            if (definition.path("required").asBoolean() && text.isBlank()) {
                throw new IllegalArgumentException("Campo obrigatorio: " + entry.getKey());
            }
            if (definition.hasNonNull("maxLength") && text.length() > definition.path("maxLength").asInt()) {
                throw new IllegalArgumentException("Campo excede tamanho: " + entry.getKey());
            }
            JsonNode domain = definition.path("allowedValues");
            if (!text.isEmpty() && domain.isArray() && !domain.isEmpty() && !contains(domain, text)) {
                throw new IllegalArgumentException("Valor fora do dominio: " + entry.getKey());
            }
            if (entry.getKey().startsWith("batch.")
                    && definition.path("label").asText().equalsIgnoreCase("Tipo de registro")) {
                throw new IllegalArgumentException("Tipo de registro e estrutural; use mutacao para corrompe-lo");
            }
            if (!text.isBlank() && Synthetic.normalized(entry.getKey()).matches(".*(cpf|cnpj|cgc).*")) {
                var doc = TaxDocument.parse(entry.getKey(), text);
                if (!TaxDocument.validCpf(doc.value()) && !TaxDocument.validCnpj(doc.value())) {
                    throw new IllegalArgumentException(
                            "CPF/CNPJ exige estrutura e digitos verificadores validos: " + entry.getKey());
                }
            }
        }
    }
}
