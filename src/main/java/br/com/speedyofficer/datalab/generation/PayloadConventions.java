package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.Charset;
import java.util.Map;

/** Shared layout conventions for generated requests and batch records. */
final class PayloadConventions {

    private PayloadConventions() {
    }

    static final Map<String, String> OPERATIONS = Map.of("EMISSAO", "0000000001", "ENDOSSO", "0000000004",
            "CANCELAMENTO", "0000000012", "RENOVACAO", "0000000015", "RECUSA", "0000000014", "PARCELA", "0000000001",
            "COMISSAO", "0000000001");

    static Charset encoding(ScenarioSpec s) {
        return Charset.forName(s.product().equals("ACSA") ? "windows-1252" : "UTF-8");
    }

    static boolean contains(JsonNode a, String s) {
        for (JsonNode n : a) {
            if (n.asText().equals(s)) {
                return true;
            }
        }
        return false;
    }

    static String saBatchProposal(String value) {
        if (!value.matches("\\d{1,12}")) {
            throw new IllegalArgumentException("Proposta BATCH SA exige de 1 a 12 digitos");
        }
        String padded = "0".repeat(12 - value.length()) + value;
        if (padded.charAt(0) != '0') {
            throw new IllegalArgumentException("Proposta BATCH SA deve iniciar com zero para o parser V4");
        }
        return padded;
    }
}
