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

    static boolean isLarguraCompativel(String layout, int largura) {
        return supports(layout) && Set.of(175, 235, 300, 314).contains(largura);
    }

    public static Map<String, String> originalTypes(String text) {
        var resultado = new HashMap<String, String>();
        for (String linha : text.lines().toList()) {
            if (linha.startsWith("05") && linha.length() >= 252) {
                String tipo = switch (linha.charAt(251)) {
                    case '1' -> "F";
                    case '2' -> "J";
                    default -> "UNKNOWN";
                };
                resultado.merge(linha.substring(2, 14), tipo, (tipoPessoaAnterior, tipoPessoaRecebido) ->
                        tipoPessoaAnterior.equals(tipoPessoaRecebido) ? tipoPessoaAnterior : "UNKNOWN");
            }
        }

        return resultado;
    }

    public static JsonNode generated(String layout, String kind) {
        return view(layout, kind, "13" + " ".repeat(298));
    }

    static JsonNode obterCampos(String layout) {
        ArrayNode campos = CatalogJson.JSON.createArrayNode();
        Set<String> vistos = new HashSet<>();

        for (String tipo : List.of("F", "J")) {
            for (JsonNode campo : generated(layout, tipo).path("campos")) {
                if (!campo.path("nome").asText().startsWith("filler") && vistos.add(campo.path("nome").asText())) {
                    campos.add(campo);
                }
            }
        }

        return campos;
    }

    public static JsonNode view(String layout, String kind, String line) {
        if (!isLarguraCompativel(layout, line.length()) || !Set.of("F", "J").contains(kind)) {
            throw new IllegalArgumentException("Registro13 exige layout PF/PJ e largura comprovados");
        }

        try (var entrada = Record13Layouts.class.getResourceAsStream("/catalog/sanitizer-record13.json")) {
            JsonNode raiz = CatalogJson.JSON.readTree(entrada);
            ObjectNode resultado = raiz.path("variants").path(kind).deepCopy();
            boolean isSa = Set.of("santander-emissao-propostas", "SA-TProcesso").contains(layout);
            if (isSa && kind.equals("F")) {
                for (JsonNode campo : resultado.path("campos")) {
                    if (campo.path("nome").asText().equals("PrefixoDoTelefone")) {
                        ((ObjectNode) campo).put("inicio", 158).put("fim", 162);
                    }
                    if (campo.path("nome").asText().equals("NumeroDeTelefone")) {
                        ((ObjectNode) campo).put("inicio", 163).put("fim", 172);
                    }
                }
                if (line.length() >= 300) {
                    ((ArrayNode) resultado.path("campos")).addObject()
                            .put("nome", "NomeSocial")
                            .put("inicio", 176)
                            .put("fim", 295)
                            .put("tipo", "TEXTO")
                            .put("action", "NAME");
                    resultado.put("width", 295);
                }
            }

            int largura = resultado.path("width").asInt();
            if (line.length() < largura || !line.substring(largura).isBlank()) {
                throw new IllegalArgumentException("Colunas adicionais do registro13 sem politica");
            }
            if (line.length() > largura) {
                ((ArrayNode) resultado.path("campos")).addObject()
                        .put("nome", "fillerRegistro13")
                        .put("inicio", largura + 1)
                        .put("fim", line.length())
                        .put("tipo", "TEXTO")
                        .put("action", "PRESERVE");
            }
            resultado.put("width", line.length());
            return resultado;
        } catch (java.io.IOException excecao) {
            throw new IllegalStateException("Contrato registro13 indisponivel", excecao);
        }
    }
}
