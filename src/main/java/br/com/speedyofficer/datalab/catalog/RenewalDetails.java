package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;

/** Active TProcessoRenovacao.Detalhe has no record prefix, header or trailer. */
public final class RenewalDetails {

    private RenewalDetails() {
    }

    public static boolean supports(String id) {
        return id != null && id.endsWith("-TProcessoRenovacao");
    }

    public static boolean automatic(String id) {
        return id != null && (id.startsWith("ACHDI-") || id.startsWith("ACAllianz-"))
                && id.endsWith("RenovacaoAutomatica");
    }

    static void correctLayouts(JsonNode layouts) {
        for (JsonNode layout : layouts.path("layouts")) {
            if (supports(layout.path("nome").asText()) || automatic(layout.path("nome").asText())) {
                var object = (ObjectNode) layout;
                var record = object.putArray("registros").addObject();
                record.put("codigo", "");
                var fields = record.putArray("campos");
                int start = 1;
                String[] names = { "numeroDaProposta", "numeroDaApolice", "tipoDeDocumento", "numeroDoDocumento",
                        "grupoSeguradoAnterior", "grupoSeguradoAtual", "codigoDaSeguradora", "penumper" };
                int[] widths = { 12, 30, 2, 20, 4, 4, 4, 10 };
                for (int i = 0; i < names.length; i++) {
                    var f = fields.addObject();
                    f.put("nome", names[i])
                            .put("inicio", start)
                            .put("fim", start + widths[i] - 1)
                            .put("tipo", "TEXTO")
                            .put("action", i == 3 ? "DOCUMENT" : "PRESERVE");
                    f.putArray("aliases").add(names[i]);
                    f.set("source", layout.path("source"));
                    start += widths[i];
                }
                object.putArray("ordemRegistros").add("");
                object.put("recordless", true);
                if (automatic(layout.path("nome").asText())) {
                    addRecord(object, "00",
                            new String[] { "tipoDeRegistro", "nomeDoArquivo", "codigoDaSeguradora", "nomeDaSeguradora",
                                    "numeroSequencialDoArquivo", "dataDeGravacaoDoArquivo", "filler" },
                            new int[] { 12, 18, 4, 30, 7, 10, 5 });
                    addRecord(object, "99", new String[] { "tipoDeRegistro", "quantidadeDeRegistros", "filler" },
                            new int[] { 12, 7, 67 });
                    object.put("recordless", false);
                    object.put("renewalEnvelope", true);
                }
            }
        }
    }

    private static void addRecord(ObjectNode layout, String code, String[] names, int[] widths) {
        var fields = ((ArrayNode) layout.get("registros")).addObject().put("codigo", code).putArray("campos");
        int position = 1;
        for (int i = 0; i < names.length; i++) {
            var f = fields.addObject();
            f.put("nome", names[i])
                    .put("inicio", position)
                    .put("fim", position + widths[i] - 1)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE");
            f.set("source", layout.path("source"));
            position += widths[i];
        }
    }

    public static String code(String id, String line) {
        return automatic(id) ? line.startsWith("000000000000") ? "00" : line.startsWith("999999999999") ? "99" : ""
                : supports(id) ? "" : line.substring(0, 2);
    }

    public static boolean envelopeMatches(String id, java.util.List<String> lines) {
        return lines.size() >= 3 && lines.get(0).length() == 86 && lines.get(0).startsWith("000000000000")
                && lines.get(lines.size() - 1).length() == 86 && lines.get(lines.size() - 1).startsWith("999999999999")
                && lines.subList(1, lines.size() - 1).stream().allMatch(line -> matches(id, line));
    }

    public static boolean matches(String id, String line) {
        if (line.length() != 86 || line.startsWith("000000000000") || line.startsWith("999999999999")
                || !line.substring(0, 12).trim().matches("[0-9]+")) {
            return false;
        }
        String insurer = line.substring(72, 76).trim();
        String product = id.substring(0, id.indexOf('-'));
        return insurer.isEmpty() || switch (product) {
            case "SA", "ACSA" -> insurer.equals("1589") || insurer.equals("0142");
            case "ACHDI" -> insurer.equals("6572");
            case "ACAllianz" -> insurer.equals("5177");
            default -> false;
        };
    }
}
