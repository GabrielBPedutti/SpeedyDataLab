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
        boolean isHdi = layout.startsWith("ACHDI-TProcessamentoTipado6572");
        boolean isSa = layout.startsWith("SA-TProcessamentoTipado1589") || layout.equals("hdi-recusa-propostas-1589")
                || layout.equals("ACSA-TProcessamentoTipado6572PropostasRecusadas") || layout.equals("hdi-apolice-1589")
                || layout.equals("hdi-comissao-1589");
        if (!isHdi && !isSa) {
            return true;
        }

        String esperado = isHdi ? "6572" : "1589";
        if (line.startsWith("HE")) {
            return correspondeAoCodigo(line, 10, 20, esperado);
        }
        if (line.startsWith("CE") || line.startsWith("CT") || line.startsWith("IT")) {
            return correspondeAoCodigo(line, 2, 7, esperado);
        }

        return true;
    }

    // Generated text fields can be space-padded. An empty field is not evidence
    // of a different insurer. CT 899 requires positive HDI identification below.
    private static boolean correspondeAoCodigo(String linha, int inicio, int fim, String esperado) {
        if (linha.length() < fim) {
            return false;
        }

        String codigo = linha.substring(inicio, fim).strip();
        if (codigo.isEmpty()) {
            return true;
        }

        int deslocamento = 0;
        while (deslocamento < codigo.length() && codigo.charAt(deslocamento) == '0') {
            deslocamento++;
        }

        return codigo.substring(deslocamento).equals(esperado);
    }

    public static JsonNode record(String layoutId, JsonNode baseRecord, String line) {
        if (baseRecord == null || line == null || line.length() < 2
                || !line.startsWith(baseRecord.path("codigo").asText())) {
            throw new IllegalArgumentException("Registro posicional divergente");
        }

        int largura = obterLargura(baseRecord);
        ObjectNode resultado = baseRecord.deepCopy();
        if (Record13Layouts.supports(layoutId) && line.startsWith("01") && largura == 300 && line.length() >= 110
                && line.length() < 300) {
            JsonNode ultimo = baseRecord.path("campos").get(baseRecord.path("campos").size() - 1);
            if (ultimo.path("nome").asText().equals("filler") && ultimo.path("inicio").asInt() == 111) {
                ArrayNode campos = resultado.putArray("campos");
                for (JsonNode campo : baseRecord.path("campos")) {
                    if (campo.path("inicio").asInt() <= line.length()) {
                        ObjectNode recortado = campo.deepCopy();
                        recortado.put("fim", Math.min(campo.path("fim").asInt(), line.length()));
                        campos.add(recortado);
                    }
                }

                return resultado;
            }
        }
        if ("SA-TProcessamentoTipado1589Apolice".equals(layoutId) && line.startsWith("CT") && largura == 887
                && line.length() == 899 && line.substring(887).matches("[0-9]{12}")) {
            ((ArrayNode) resultado.get("campos")).addObject()
                    .put("nome", "filler")
                    .put("inicio", 888)
                    .put("fim", 899)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE");
            return resultado;
        }
        if (line.startsWith("13") && Record13Layouts.supports(layoutId)) {
            if (!Record13Layouts.isLarguraCompativel(layoutId, line.length())) {
                throw new IllegalArgumentException("Largura do registro13 fora dos layouts PF/PJ");
            }
            // Without proposal context only the common prefix can be interpreted.
            ArrayNode campos = resultado.putArray("campos");
            for (JsonNode campo : baseRecord.path("campos")) {
                if (campo.path("fim").asInt() <= 14) {
                    campos.add(campo.deepCopy());
                }
            }
            resultado.put("requiresPersonType", true);
            resultado.put("width", line.length());
            return resultado;
        }
        if (line.length() == largura) {
            return resultado;
        }
        // HDI 6572 reads a missing final Renovacao Ativa as empty. Never pad the input.
        if (HDI_REFUSALS.equals(layoutId) && largura == 546 && line.length() == 545 && line.startsWith("CE06572")) {
            ArrayNode campos = (ArrayNode) resultado.get("campos");
            JsonNode ultimo = campos.get(campos.size() - 1);
            if ("renovacaoAtiva".equals(ultimo.path("nome").asText()) && ultimo.path("inicio").asInt() == 546
                    && ultimo.path("fim").asInt() == 546) {
                campos.remove(campos.size() - 1);
                if (obterLargura(resultado) == 545) {
                    return resultado;
                }
            }
        }

        boolean isHdi = "ACHDI-TProcessamentoTipado6572Apolice".equals(layoutId);
        // HDI variants share the prefix through 887. The 909 offsets do not
        // describe either observed extension, so keep the tail byte-for-byte.
        if (isHdi && line.startsWith("CT") && largura == 909
                && ((line.length() == 899 && line.startsWith("06572", 2) && line.substring(887).equals("0".repeat(12)))
                        || (line.length() == 911 && line.substring(887).matches("0{12}[0-9]{12}")))) {
            ArrayNode campos = resultado.putArray("campos");
            for (JsonNode campo : baseRecord.path("campos")) {
                if (campo.path("fim").asInt() <= 887) {
                    campos.add(campo.deepCopy());
                }
            }
            if (obterLargura(resultado) != 887) {
                throw new IllegalArgumentException("Prefixo CT HDI divergente");
            }
            campos.addObject()
                    .put("nome", "sufixoCT" + line.length())
                    .put("inicio", 888)
                    .put("fim", line.length())
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE")
                    .put("policy", "PRESERVE");
            return resultado;
        }

        boolean legado = "SA-TProcessamentoTipado1589Apolice".equals(layoutId)
                && "IT".equals(baseRecord.path("codigo").asText()) && largura == 896;
        if (legado && line.length() == 888) {
            ArrayNode campos = resultado.putArray("campos");
            int removido = 0;

            for (JsonNode campo : baseRecord.path("campos")) {
                if ("fipe".equals(campo.path("nome").asText()) && campo.path("inicio").asInt() == 889
                        && campo.path("fim").asInt() == 896) {
                    removido++;
                } else {
                    campos.add(campo.deepCopy());
                }
            }
            if (removido == 1 && obterLargura(resultado) == 888) {
                return resultado;
            }
        }
        if (line.length() == 898 && ((legado && line.substring(896).isBlank())
                || (isHdi && line.startsWith("IT") && largura == 896 && line.endsWith("  ")))) {
            ObjectNode preenchimento = ((ArrayNode) resultado.get("campos")).addObject();
            preenchimento.put("nome", "fillerFinal")
                    .put("inicio", 897)
                    .put("fim", 898)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE")
                    .put("policy", "PRESERVE");
            return resultado;
        }
        throw new IllegalArgumentException("Comprimento divergente do layout posicional");
    }

    public static boolean matchesWidth(String layoutId, JsonNode baseRecord, String line) {
        try {
            record(layoutId, baseRecord, line);
            return true;
        } catch (IllegalArgumentException | ClassCastException excecao) {
            return false;
        }
    }

    public static boolean literalMarker(String layoutId, String line) {
        return "SA-TProcessamentoTipado1589Apolice".equals(layoutId) && "?".equals(line);
    }

    private static int obterLargura(JsonNode registro) {
        int largura = 0;
        for (JsonNode campo : registro.path("campos")) {
            largura = Math.max(largura, campo.path("fim").asInt());
        }

        return largura;
    }
}
