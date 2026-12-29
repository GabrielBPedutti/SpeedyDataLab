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

    static void corrigirLayouts(JsonNode layouts) {
        for (JsonNode layout : layouts.path("layouts")) {
            if (supports(layout.path("nome").asText()) || automatic(layout.path("nome").asText())) {
                var objeto = (ObjectNode) layout;
                var registro = objeto.putArray("registros").addObject();
                registro.put("codigo", "");
                var campos = registro.putArray("campos");
                int inicio = 1;
                String[] nomes = { "numeroDaProposta", "numeroDaApolice", "tipoDeDocumento", "numeroDoDocumento",
                        "grupoSeguradoAnterior", "grupoSeguradoAtual", "codigoDaSeguradora", "penumper" };
                int[] larguras = { 12, 30, 2, 20, 4, 4, 4, 10 };

                for (int indice = 0; indice < nomes.length; indice++) {
                    var campoJson = campos.addObject();
                    campoJson.put("nome", nomes[indice])
                            .put("inicio", inicio)
                            .put("fim", inicio + larguras[indice] - 1)
                            .put("tipo", "TEXTO")
                            .put("action", indice == 3 ? "DOCUMENT" : "PRESERVE");
                    campoJson.putArray("aliases").add(nomes[indice]);
                    campoJson.set("source", layout.path("source"));
                    inicio += larguras[indice];
                }
                objeto.putArray("ordemRegistros").add("");
                objeto.put("recordless", true);
                if (automatic(layout.path("nome").asText())) {
                    adicionarRegistro(objeto, "00",
                            new String[] { "tipoDeRegistro", "nomeDoArquivo", "codigoDaSeguradora", "nomeDaSeguradora",
                                    "numeroSequencialDoArquivo", "dataDeGravacaoDoArquivo", "filler" },
                            new int[] { 12, 18, 4, 30, 7, 10, 5 });
                    adicionarRegistro(objeto, "99", new String[] { "tipoDeRegistro", "quantidadeDeRegistros", "filler" },
                            new int[] { 12, 7, 67 });
                    objeto.put("recordless", false);
                    objeto.put("renewalEnvelope", true);
                }
            }
        }
    }

    private static void adicionarRegistro(ObjectNode layout, String codigo, String[] nomes, int[] larguras) {
        var campos = ((ArrayNode) layout.get("registros")).addObject().put("codigo", codigo).putArray("campos");
        int posicao = 1;

        for (int indice = 0; indice < nomes.length; indice++) {
            var campoJson = campos.addObject();
            campoJson.put("nome", nomes[indice])
                    .put("inicio", posicao)
                    .put("fim", posicao + larguras[indice] - 1)
                    .put("tipo", "TEXTO")
                    .put("action", "PRESERVE");
            campoJson.set("source", layout.path("source"));
            posicao += larguras[indice];
        }
    }

    public static String code(String id, String line) {
        return automatic(id) ? line.startsWith("000000000000") ? "00" : line.startsWith("999999999999") ? "99" : ""
                : supports(id) ? "" : line.substring(0, 2);
    }

    public static boolean envelopeMatches(String id, java.util.List<String> lines) {
        return lines.size() >= 3 && lines.get(0).length() == 86 && lines.get(0).startsWith("000000000000")
                && lines.get(lines.size() - 1).length() == 86 && lines.get(lines.size() - 1).startsWith("999999999999")
                && lines.subList(1, lines.size() - 1).stream().allMatch(linha -> matches(id, linha));
    }

    public static boolean matches(String id, String line) {
        if (line.length() != 86 || line.startsWith("000000000000") || line.startsWith("999999999999")
                || !line.substring(0, 12).trim().matches("[0-9]+")) {
            return false;
        }

        String seguradora = line.substring(72, 76).trim();
        String produto = id.substring(0, id.indexOf('-'));
        return seguradora.isEmpty() || switch (produto) {
            case "SA", "ACSA" -> seguradora.equals("1589") || seguradora.equals("0142");
            case "ACHDI" -> seguradora.equals("6572");
            case "ACAllianz" -> seguradora.equals("5177");
            default -> false;
        };
    }
}
