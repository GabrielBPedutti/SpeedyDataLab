package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Concrete person layouts that replace Delphi's temporary Resto section. */
public final class Record13Layouts {

    private Record13Layouts() {
    }

    public static final Set<String> LAYOUTS = Set.of("santander-emissao-propostas", "SA-TProcesso", "ACSA-TProcesso",
            "ACAllianz-TProcesso", "ACHDI-TProcesso");

    public static boolean supports(String layout) {
        return LAYOUTS.contains(layout);
    }

    static boolean matchesWidth(String layout, int width) {
        return supports(layout) && Set.of(175, 235, 300, 314).contains(width);
    }

    public static Map<String, String> originalTypes(String text) {
        var result = new HashMap<String, String>();
        for (String line : text.lines().toList()) {
            if (line.startsWith("05") && line.length() >= 252) {
                String kind = switch (line.charAt(251)) {
                    case '1' -> "F";
                    case '2' -> "J";
                    default -> "UNKNOWN";
                };
                result.merge(line.substring(2, 14), kind, (a, b) -> a.equals(b) ? a : "UNKNOWN");
            }
        }
        return result;
    }

    public static JsonNode generated(String layout, String kind) {
        return view(layout, kind, "13" + " ".repeat(298));
    }

    static JsonNode fields(String layout) {
        ArrayNode fields = CatalogJson.JSON.createArrayNode();
        Set<String> seen = new HashSet<>();
        for (String kind : List.of("F", "J")) {
            for (JsonNode field : generated(layout, kind).path("campos")) {
                if (!field.path("nome").asText().startsWith("filler") && seen.add(field.path("nome").asText())) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    public static JsonNode view(String layout, String kind, String line) {
        if (!matchesWidth(layout, line.length()) || !Set.of("F", "J").contains(kind)) {
            throw new IllegalArgumentException("Registro13 exige layout PF/PJ e largura comprovados");
        }
        try (var in = Record13Layouts.class.getResourceAsStream("/catalog/sanitizer-record13.json")) {
            JsonNode root = CatalogJson.JSON.readTree(in);
            ObjectNode result = root.path("variants").path(kind).deepCopy();
            boolean sa = Set.of("santander-emissao-propostas", "SA-TProcesso").contains(layout);
            if (sa && kind.equals("F")) {
                for (JsonNode field : result.path("campos")) {
                    if (field.path("nome").asText().equals("PrefixoDoTelefone")) {
                        ((ObjectNode) field).put("inicio", 158).put("fim", 162);
                    }
                    if (field.path("nome").asText().equals("NumeroDeTelefone")) {
                        ((ObjectNode) field).put("inicio", 163).put("fim", 172);
                    }
                }
                if (line.length() >= 300) {
                    ((ArrayNode) result.path("campos")).addObject()
                            .put("nome", "NomeSocial")
                            .put("inicio", 176)
                            .put("fim", 295)
                            .put("tipo", "TEXTO")
                            .put("action", "NAME");
                    result.put("width", 295);
                }
            }
            int width = result.path("width").asInt();
            if (line.length() < width || !line.substring(width).isBlank()) {
                throw new IllegalArgumentException("Colunas adicionais do registro13 sem politica");
            }
            if (line.length() > width) {
                ((ArrayNode) result.path("campos")).addObject()
                        .put("nome", "fillerRegistro13")
                        .put("inicio", width + 1)
                        .put("fim", line.length())
                        .put("tipo", "TEXTO")
                        .put("action", "PRESERVE");
            }
            result.put("width", line.length());
            return result;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Contrato registro13 indisponivel", e);
        }
    }
}
