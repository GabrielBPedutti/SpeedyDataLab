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

    private static final Map<String, String> TIPOS_DE_REGISTRO = Map.of("Apolice", "Apólice", "Comissao", "Comissão",
            "Parcela",
            "Baixa de parcelas", "PropostasRecusadas", "Propostas recusadas");
    private static final String PREFIXO_HDI = "ACHDI-TProcessamentoTipado6572";

    private static final String PREFIXO_SA = "SA-TProcessamentoTipado1589";

    public static String explain(Catalog catalog, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }

        String cabecalho = text.lines().filter(texto -> !texto.isBlank()).findFirst().orElse("");
        boolean isHdi = cabecalho.length() >= 20 && cabecalho.startsWith("HE")
                && cabecalho.substring(10, 20).strip().matches("0*6572");
        boolean isSa = cabecalho.length() >= 20 && cabecalho.startsWith("HE")
                && cabecalho.substring(10, 20).strip().matches("0*1589");
        String prefixo = isSa ? PREFIXO_SA : PREFIXO_HDI;
        boolean santander = cabecalho.startsWith("01") && cabecalho.length() >= 80;
        if (!isHdi && !isSa && !santander) {
            return null;
        }

        List<String> linhas = text.lines().limit(50001).toList();
        if (linhas.size() > 50000) {
            return "Arquivo posicional extenso. Confira o layout e divida o lote para diagnosticar cada parte.";
        }

        List<Candidate> candidatos = new ArrayList<>();
        for (var layout : catalog.layouts()) {
            String identificador = layout.path("nome").asText();
            if ((isHdi || isSa) ? identificador.startsWith(prefixo)
                    && TIPOS_DE_REGISTRO.containsKey(identificador.substring(prefixo.length()))
                    : identificador.endsWith("-TProcesso") || identificador.equals("santander-emissao-propostas")) {
                candidatos.add(inspecionarLayout(layout, identificador, linhas));
            }
        }
        if (candidatos.isEmpty()) {
            return null;
        }

        var ordem = Comparator.comparingInt(Candidate::known).thenComparingInt(Candidate::compatible);
        Candidate melhor = Collections.max(candidatos, ordem);
        if (melhor.known < 2 && santander) {
            return null;
        }

        var empatados = candidatos.stream().filter(candidato -> ordem.compare(candidato, melhor) == 0).toList();
        String rotulo = isHdi ? "HDI" : isSa ? "SantanderAuto (SA)" : "Batch iniciado por 01";
        if ((isHdi || isSa) && empatados.size() == 1) {
            rotulo += " · " + TIPOS_DE_REGISTRO.get(melhor.id.substring(prefixo.length())) + " (layout provável)";
        } else {
            rotulo += " · layout não confirmado";
        }
        if ((isHdi || isSa) && linhas.stream().anyMatch(linha -> !PositionalVariants.insurerMatches(melhor.id, linha))) {
            return rotulo
                    + ". O código da seguradora no cabeçalho diverge de outro registro. Confira a origem do arquivo.";
        }
        if (melhor.problem == null) {
            return rotulo + ". Confira a codificação e a versão do arquivo.";
        }
        if (empatados.stream().map(Candidate::problem).distinct().count() > 1) {
            return rotulo + ". Há mais de uma estrutura possível. Confira os tamanhos e a versão do layout.";
        }

        return rotulo + ". " + melhor.compatible + " de " + melhor.total + " registros compatíveis. " + melhor.problem;
    }

    private static Candidate inspecionarLayout(JsonNode layout, String identificador, List<String> linhas) {
        var registros = new HashMap<String, JsonNode>();
        for (var registroCatalogo : layout.path("registros")) {
            registros.put(registroCatalogo.path("codigo").asText(), registroCatalogo);
        }

        int conhecido = 0, compativel = 0, total = 0;
        String problema = null;

        for (int indice = 0; indice < linhas.size(); indice++) {
            String linha = linhas.get(indice);
            if (linha.isBlank()) {
                continue;
            }
            if (identificador.equals(PREFIXO_SA + "Apolice") && PositionalVariants.literalMarker(identificador, linha)) {
                continue;
            }
            total++;
            JsonNode registro = linha.length() < 2 ? null : registros.get(linha.substring(0, 2));
            if (registro == null) {
                if (problema == null) {
                    problema = "Linha " + (indice + 1) + " com registro desconhecido para esse layout.";
                }
                continue;
            }
            conhecido++;
            if (PositionalVariants.matchesWidth(identificador, registro, linha)) {
                compativel++;
                continue;
            }
            if (problema != null) {
                continue;
            }

            int largura = 0;
            for (var campo : registro.path("campos")) {
                largura = Math.max(largura, campo.path("fim").asInt());
            }

            String codigo = registro.path("codigo").asText();
            String referencia = codigo.equals("13") && Record13Layouts.supports(identificador)
                    ? "Confira a variante de pessoa física ou jurídica."
                    : PositionalVariants.HDI_REFUSALS.equals(identificador) && codigo.equals("CE")
                            ? "O registro CE da HDI aceita 545 ou 546 posições. Confira também o código da seguradora."
                            : linha.length() == largura ? "O conteúdo diverge da variante prevista."
                                    : "O layout de referência prevê " + largura + ".";
            problema = "Linha " + (indice + 1) + ", registro " + codigo + " com " + linha.length() + " posições. "
                    + referencia;
        }

        return new Candidate(identificador, conhecido, compativel, total, problema);
    }
}
