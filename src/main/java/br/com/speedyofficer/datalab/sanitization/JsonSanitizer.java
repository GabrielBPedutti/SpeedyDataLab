package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;

/** Walks contract fields and applies literal JSON patches. */
final class JsonSanitizer {

    private final Catalog catalog;

    JsonSanitizer(Catalog catalog) {
        this.catalog = catalog;
    }

    String sanitize(String text, String contract, SanitizationContext ctx, int index) throws Exception {
        if (contract == null) {
            throw new IllegalArgumentException("Contrato JSON obrigatorio");
        }
        var mapper = Catalog.JSON.copy()
                .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
        JsonNode root = mapper.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("JSON deve ser um objeto");
        }
        walkJson((ObjectNode) root, contract, ctx, index, "");
        return ctx.finishJson(text, root);
    }

    private void walkJson(ObjectNode object, String contract, SanitizationContext ctx, int index, String path) {
        Map<String, JsonNode> fields = new HashMap<>();
        catalog.fields(contract).forEach(f -> fields.put(f.path("name").asText(), f));
        // Generator and the API define these two typed child contracts on PropostaRequest.
        if (contract.equals("PropostaRequest")) {
            for (String collection : List.of("ListaParcelas", "ListaCoberturas")) {
                fields.put(collection, Catalog.JSON.createObjectNode().put("name", collection));
            }
        }
        for (var it = object.fields(); it.hasNext();) {
            var entry = it.next();
            String name = entry.getKey();
            String configured = ctx.rules.jsonAction(ctx.project, contract, name);
            JsonNode field = fields.get(name);
            if (configured != null && entry.getValue().isContainerNode()) {
                throw new IllegalArgumentException("Regra de campo sensivel exige valor simples");
            }
            if (field == null && configured != null) {
                field = Catalog.JSON.createObjectNode().put("name", name);
            }
            if (field == null) {
                throw new IllegalArgumentException("JSON contem campo fora do contrato; revise antes de sanitizar");
            }
            String target = path + name;
            JsonNode v = entry.getValue();
            if (v.isArray()) {
                String nested = switch (name) {
                    case "ListaParcelas" -> "PropostaParcelaRequest";
                    case "ListaCoberturas" -> "PropostaCoberturaRequest";
                    default -> null;
                };
                if (nested == null && !v.isEmpty()) {
                    throw new IllegalArgumentException("Colecao sem politica de sanitizacao");
                }
                if (nested != null) {
                    for (int j = 0; j < v.size(); j++) {
                        if (!v.get(j).isObject()) {
                            throw new IllegalArgumentException("Item de colecao invalido");
                        }
                        walkJson((ObjectNode) v.get(j), nested, ctx, index, target + "[" + j + "].");
                    }
                }
                continue;
            }
            if (v.isObject()) {
                throw new IllegalArgumentException("Objeto sem politica de sanitizacao");
            }
            String action = Objects.requireNonNullElse(configured, policy(name));
            // The Java DTO explicitly declares TelefoneContato22 as Long, unlike textual phones.
            if (contract.equals("PropostaRequest") && name.equals("TelefoneContato22")
                    && field.path("type").asText().equals("Long") && v.isIntegralNumber() && v.canConvertToLong()
                    && v.longValue() >= 0) {
                String replacement = ctx.applyRule(name, v.asText(), 0, index, target, action, configured);
                if (!replacement.matches("[0-9]{1,18}")) {
                    throw new IllegalArgumentException("Telefone numerico fora do contrato");
                }
                object.put(name, Long.parseLong(replacement));
                continue;
            }
            if (!v.isNull() && !v.isTextual() && !action.equals("PRESERVE")) {
                throw new IllegalArgumentException("Campo pessoal exige texto para preservar zeros e formato");
            }
            if (v.isNull()) {
                ctx.note(index, target, action, "NULL_PRESERVED");
                continue;
            }
            String value = ctx.applyRule(name, v.asText(), field.path("maxLength").asInt(0), index, target, action,
                    configured);
            if (!value.equals(v.asText())) {
                object.put(name, value);
            }
        }
    }
}
