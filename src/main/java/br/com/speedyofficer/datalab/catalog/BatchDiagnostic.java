package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** A suggestion for the operator only. Never adds a candidate or changes input bytes. */
public final class BatchDiagnostic {

    private BatchDiagnostic() {
    }

    public static final String MULTIBYTE = "Batch UTF-8 com caracteres que ocupam mais de um byte. As colunas podem ficar deslocadas. Confira o encoding do arquivo original. O DataLab não converteu o conteúdo.";

    private record Candidate(String id, int known, int compatible, int total, String problem) {
    }

    private static final Map<String, String> TYPES = Map.of("Apolice", "Apólice", "Comissao", "Comissão", "Parcela",
            "Baixa de parcelas", "PropostasRecusadas", "Propostas recusadas");
    private static final String HDI_PREFIX = "ACHDI-TProcessamentoTipado6572";

    private static final String SA_PREFIX = "SA-TProcessamentoTipado1589";

    public static String explain(Catalog catalog, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String header = text.lines().filter(s -> !s.isBlank()).findFirst().orElse("");
        boolean hdi = header.length() >= 20 && header.startsWith("HE")
                && header.substring(10, 20).strip().matches("0*6572");
        boolean sa = header.length() >= 20 && header.startsWith("HE")
                && header.substring(10, 20).strip().matches("0*1589");
        String prefix = sa ? SA_PREFIX : HDI_PREFIX;
        boolean santander = header.startsWith("01") && header.length() >= 80;
        if (!hdi && !sa && !santander) {
            return null;
        }
        List<String> lines = text.lines().limit(50001).toList();
        if (lines.size() > 50000) {
            return "Arquivo posicional extenso. Confira o layout e divida o lote para diagnosticar cada parte.";
        }
        List<Candidate> candidates = new ArrayList<>();
        for (var layout : catalog.layouts()) {
            String id = layout.path("nome").asText();
            if ((hdi || sa) ? id.startsWith(prefix) && TYPES.containsKey(id.substring(prefix.length()))
                    : id.endsWith("-TProcesso") || id.equals("santander-emissao-propostas")) {
                candidates.add(inspect(layout, id, lines));
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        var order = Comparator.comparingInt(Candidate::known).thenComparingInt(Candidate::compatible);
        Candidate best = Collections.max(candidates, order);
        if (best.known < 2 && santander) {
            return null;
        }
        var tied = candidates.stream().filter(c -> order.compare(c, best) == 0).toList();
        String label = hdi ? "HDI" : sa ? "SantanderAuto (SA)" : "Batch iniciado por 01";
        if ((hdi || sa) && tied.size() == 1) {
            label += " · " + TYPES.get(best.id.substring(prefix.length())) + " (layout provável)";
        } else {
            label += " · layout não confirmado";
        }
        if ((hdi || sa) && lines.stream().anyMatch(line -> !PositionalVariants.insurerMatches(best.id, line))) {
            return label
                    + ". O código da seguradora no cabeçalho diverge de outro registro. Confira a origem do arquivo.";
        }
        if (best.problem == null) {
            return label + ". Confira a codificação e a versão do arquivo.";
        }
        if (tied.stream().map(Candidate::problem).distinct().count() > 1) {
            return label + ". Há mais de uma estrutura possível. Confira os tamanhos e a versão do layout.";
        }
        return label + ". " + best.compatible + " de " + best.total + " registros compatíveis. " + best.problem;
    }

    private static Candidate inspect(JsonNode layout, String id, List<String> lines) {
        var records = new HashMap<String, JsonNode>();
        for (var r : layout.path("registros")) {
            records.put(r.path("codigo").asText(), r);
        }
        int known = 0, compatible = 0, total = 0;
        String problem = null;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            if (id.equals(SA_PREFIX + "Apolice") && PositionalVariants.literalMarker(id, line)) {
                continue;
            }
            total++;
            JsonNode record = line.length() < 2 ? null : records.get(line.substring(0, 2));
            if (record == null) {
                if (problem == null) {
                    problem = "Linha " + (i + 1) + " com registro desconhecido para esse layout.";
                }
                continue;
            }
            known++;
            if (PositionalVariants.matchesWidth(id, record, line)) {
                compatible++;
                continue;
            }
            if (problem != null) {
                continue;
            }
            int width = 0;
            for (var field : record.path("campos")) {
                width = Math.max(width, field.path("fim").asInt());
            }
            String code = record.path("codigo").asText();
            String reference = code.equals("13") && Record13Layouts.supports(id)
                    ? "Confira a variante de pessoa física ou jurídica."
                    : PositionalVariants.HDI_REFUSALS.equals(id) && code.equals("CE")
                            ? "O registro CE da HDI aceita 545 ou 546 posições. Confira também o código da seguradora."
                            : line.length() == width ? "O conteúdo diverge da variante prevista."
                                    : "O layout de referência prevê " + width + ".";
            problem = "Linha " + (i + 1) + ", registro " + code + " com " + line.length() + " posições. " + reference;
        }
        return new Candidate(id, known, compatible, total, problem);
    }
}
