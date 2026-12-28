package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Field views for proven legacy widths; never changes the source line. */
public final class PositionalVariants {

    static final String HDI_REFUSALS = "ACHDI-TProcessamentoTipado6572PropostasRecusadas";

    private PositionalVariants() {
    }

    // ACSA has a different contract despite the shared numeric identifier.
    public static boolean insurerMatches(String layout, String line) {
        boolean hdi = layout.startsWith("ACHDI-TProcessamentoTipado6572");
        boolean sa = layout.startsWith("SA-TProcessamentoTipado1589") || layout.equals("hdi-recusa-propostas-1589")
                || layout.equals("ACSA-TProcessamentoTipado6572PropostasRecusadas") || layout.equals("hdi-apolice-1589")
                || layout.equals("hdi-comissao-1589");
        if (!hdi && !sa) {
            return true;
        }
        String expected = hdi ? "6572" : "1589";
        if (line.startsWith("HE")) {
            return matchesCode(line, 10, 20, expected);
        }
        if (line.startsWith("CE") || line.startsWith("CT") || line.startsWith("IT")) {
            return matchesCode(line, 2, 7, expected);
        }
        return true;
    }

    // Generated text fields can be space-padded. An empty field is not evidence
    // of a different insurer. CT 899 requires positive HDI identification below.
    private static boolean matchesCode(String line, int start, int end, String expected) {
        if (line.length() < end) {
            return false;
        }
        String code = line.substring(start, end).strip();
        if (code.isEmpty()) {
            return true;
        }
        int offset = 0;
        while (offset < code.length() && code.charAt(offset) == '0') {
            offset++;
        }
        return code.substring(offset).equals(expected);
    }

    public static JsonNode record(String layoutId, JsonNode baseRecord, String line) {
        if (baseRecord == null || line == null || line.length() < 2
                || !line.startsWith(baseRecord.path("codigo").asText())) {
            throw new IllegalArgumentException("Registro posicional divergente");
        }
        int width = width(baseRecord);
        ObjectNode result = baseRecord.deepCopy();
        if (Record13Layouts.supports(layoutId) && line.startsWith("01") && width == 300 && line.length() >= 110
                && line.length() < 300) {
            JsonNode last = baseRecord.path("campos").get(baseRecord.path("campos").size() - 1);
            if (last.path("nome").asText().equals("filler") && last.path("inicio").asInt() == 111) {
                ArrayNode fields = result.putArray("campos");
                for (JsonNode field : baseRecord.path("campos")) {
                    if (field.path("inicio").asInt() <= line.length()) {
                        ObjectNode clipped = field.deepCopy();
                        clipped.put("fim", Math.min(field.path("fim").asInt(), line.length()));
                        fields.add(clipped);
                    }
                }
                return result;
            }
        }
        if ("SA-TProcessamentoTipado1589Apolice".equals(layoutId) && line.startsWith("CT") && width == 887
                && line.length() == 899 && line.substring(887).matches("[0-9]{12}")) {
            ((ArrayNode) result.get("campos")).addObject()
                    .put("nome", "filler")
                    .put("inicio", 888)
                    .put("fim", 899)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE");
            return result;
        }
        if (line.startsWith("13") && Record13Layouts.supports(layoutId)) {
            if (!Record13Layouts.matchesWidth(layoutId, line.length())) {
                throw new IllegalArgumentException("Largura do registro13 fora dos layouts PF/PJ");
            }
            // Without proposal context only the common prefix can be interpreted.
            ArrayNode fields = result.putArray("campos");
            for (JsonNode field : baseRecord.path("campos")) {
                if (field.path("fim").asInt() <= 14) {
                    fields.add(field.deepCopy());
                }
            }
            result.put("requiresPersonType", true);
            result.put("width", line.length());
            return result;
        }
        if (line.length() == width) {
            return result;
        }
        // HDI 6572 reads a missing final Renovacao Ativa as empty. Never pad the input.
        if (HDI_REFUSALS.equals(layoutId) && width == 546 && line.length() == 545 && line.startsWith("CE06572")) {
            ArrayNode fields = (ArrayNode) result.get("campos");
            JsonNode last = fields.get(fields.size() - 1);
            if ("renovacaoAtiva".equals(last.path("nome").asText()) && last.path("inicio").asInt() == 546
                    && last.path("fim").asInt() == 546) {
                fields.remove(fields.size() - 1);
                if (width(result) == 545) {
                    return result;
                }
            }
        }
        boolean hdi = "ACHDI-TProcessamentoTipado6572Apolice".equals(layoutId);
        // HDI variants share the prefix through 887. The 909 offsets do not
        // describe either observed extension, so keep the tail byte-for-byte.
        if (hdi && line.startsWith("CT") && width == 909
                && ((line.length() == 899 && line.startsWith("06572", 2) && line.substring(887).equals("0".repeat(12)))
                        || (line.length() == 911 && line.substring(887).matches("0{12}[0-9]{12}")))) {
            ArrayNode fields = result.putArray("campos");
            for (JsonNode field : baseRecord.path("campos")) {
                if (field.path("fim").asInt() <= 887) {
                    fields.add(field.deepCopy());
                }
            }
            if (width(result) != 887) {
                throw new IllegalArgumentException("Prefixo CT HDI divergente");
            }
            fields.addObject()
                    .put("nome", "sufixoCT" + line.length())
                    .put("inicio", 888)
                    .put("fim", line.length())
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE")
                    .put("policy", "PRESERVE");
            return result;
        }
        boolean legacy = "SA-TProcessamentoTipado1589Apolice".equals(layoutId)
                && "IT".equals(baseRecord.path("codigo").asText()) && width == 896;
        if (legacy && line.length() == 888) {
            ArrayNode fields = result.putArray("campos");
            int removed = 0;
            for (JsonNode field : baseRecord.path("campos")) {
                if ("fipe".equals(field.path("nome").asText()) && field.path("inicio").asInt() == 889
                        && field.path("fim").asInt() == 896) {
                    removed++;
                } else {
                    fields.add(field.deepCopy());
                }
            }
            if (removed == 1 && width(result) == 888) {
                return result;
            }
        }
        if (line.length() == 898 && ((legacy && line.substring(896).isBlank())
                || (hdi && line.startsWith("IT") && width == 896 && line.endsWith("  ")))) {
            ObjectNode filler = ((ArrayNode) result.get("campos")).addObject();
            filler.put("nome", "fillerFinal")
                    .put("inicio", 897)
                    .put("fim", 898)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE")
                    .put("policy", "PRESERVE");
            return result;
        }
        throw new IllegalArgumentException("Comprimento divergente do layout posicional");
    }

    public static boolean matchesWidth(String layoutId, JsonNode baseRecord, String line) {
        try {
            record(layoutId, baseRecord, line);
            return true;
        } catch (IllegalArgumentException | ClassCastException e) {
            return false;
        }
    }

    public static boolean literalMarker(String layoutId, String line) {
        return "SA-TProcessamentoTipado1589Apolice".equals(layoutId) && "?".equals(line);
    }

    private static int width(JsonNode record) {
        int width = 0;
        for (JsonNode field : record.path("campos")) {
            width = Math.max(width, field.path("fim").asInt());
        }
        return width;
    }
}
