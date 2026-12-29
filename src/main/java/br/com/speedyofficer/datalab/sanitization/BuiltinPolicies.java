package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/** Ordered field-name policies. Names supplied by callers are already canonical. */
final class BuiltinPolicies {

    private static final JsonNode REGRAS_PADRAO = carregar();

    private BuiltinPolicies() {
    }

    private static JsonNode carregar() {
        try (var entrada = BuiltinPolicies.class.getResourceAsStream("/catalog/sensitive-defaults.json")) {
            if (entrada == null) {
                throw new IOException("Catalogo ausente");
            }

            JsonNode regras = Catalog.JSON.readTree(entrada).path("rules");
            if (!regras.isArray() || regras.isEmpty()) {
                throw new IOException("Regras ausentes");
            }

            return regras;
        } catch (IOException excecao) {
            throw new IllegalStateException("Politicas padrao indisponiveis", excecao);
        }
    }

    static String obterAcao(String nomeCanonico) {
        for (JsonNode regra : REGRAS_PADRAO) {
            if (corresponde(regra.path("match"), nomeCanonico)) {
                return regra.path("action").asText();
            }
        }

        return "PRESERVE";
    }

    private static boolean corresponde(JsonNode correspondencia, String nome) {
        if (correspondencia.has("any")) {
            for (JsonNode filho : correspondencia.path("any")) {
                if (corresponde(filho, nome)) {
                    return true;
                }
            }

            return false;
        }
        if (correspondencia.has("all")) {
            for (JsonNode filho : correspondencia.path("all")) {
                if (!corresponde(filho, nome)) {
                    return false;
                }
            }

            return true;
        }
        if (correspondencia.has("not")) {
            return !corresponde(correspondencia.path("not"), nome);
        }
        if (correspondencia.has("equals")) {
            for (JsonNode valor : correspondencia.path("equals")) {
                if (nome.equals(valor.asText())) {
                    return true;
                }
            }

            return false;
        }
        if (correspondencia.has("contains")) {
            for (JsonNode valor : correspondencia.path("contains")) {
                if (nome.contains(valor.asText())) {
                    return true;
                }
            }

            return false;
        }
        if (correspondencia.has("startsWith")) {
            for (JsonNode valor : correspondencia.path("startsWith")) {
                if (nome.startsWith(valor.asText())) {
                    return true;
                }
            }

            return false;
        }
        if (correspondencia.has("endsWith")) {
            for (JsonNode valor : correspondencia.path("endsWith")) {
                if (nome.endsWith(valor.asText())) {
                    return true;
                }
            }

            return false;
        }
        throw new IllegalStateException("Operador de politica padrao desconhecido");
    }
}
