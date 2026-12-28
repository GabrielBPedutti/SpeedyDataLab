package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/** Ordered field-name policies. Names supplied by callers are already canonical. */
final class BuiltinPolicies {

    private static final JsonNode RULES = load();

    private BuiltinPolicies() {
    }

    private static JsonNode load() {
        try (var in = BuiltinPolicies.class.getResourceAsStream("/catalog/sensitive-defaults.json")) {
            if (in == null) {
                throw new IOException("Catalogo ausente");
            }
            JsonNode rules = Catalog.JSON.readTree(in).path("rules");
            if (!rules.isArray() || rules.isEmpty()) {
                throw new IOException("Regras ausentes");
            }
            return rules;
        } catch (IOException e) {
            throw new IllegalStateException("Politicas padrao indisponiveis", e);
        }
    }

    static String action(String canonicalName) {
        for (JsonNode rule : RULES) {
            if (matches(rule.path("match"), canonicalName)) {
                return rule.path("action").asText();
            }
        }
        return "PRESERVE";
    }

    private static boolean matches(JsonNode match, String name) {
        if (match.has("any")) {
            for (JsonNode child : match.path("any")) {
                if (matches(child, name)) {
                    return true;
                }
            }
            return false;
        }
        if (match.has("all")) {
            for (JsonNode child : match.path("all")) {
                if (!matches(child, name)) {
                    return false;
                }
            }
            return true;
        }
        if (match.has("not")) {
            return !matches(match.path("not"), name);
        }
        if (match.has("equals")) {
            for (JsonNode value : match.path("equals")) {
                if (name.equals(value.asText())) {
                    return true;
                }
            }
            return false;
        }
        if (match.has("contains")) {
            for (JsonNode value : match.path("contains")) {
                if (name.contains(value.asText())) {
                    return true;
                }
            }
            return false;
        }
        if (match.has("startsWith")) {
            for (JsonNode value : match.path("startsWith")) {
                if (name.startsWith(value.asText())) {
                    return true;
                }
            }
            return false;
        }
        if (match.has("endsWith")) {
            for (JsonNode value : match.path("endsWith")) {
                if (name.endsWith(value.asText())) {
                    return true;
                }
            }
            return false;
        }
        throw new IllegalStateException("Operador de politica padrao desconhecido");
    }
}
