package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.PositionalVariants;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.Set;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.canonical;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;

/** Applies fixed-width layouts while preserving line endings and untouched columns. */
final class BatchSanitizer {

    private final Catalog catalog;

    BatchSanitizer(Catalog catalog) {
        this.catalog = catalog;
    }

    static boolean hasCtBankFields(String layout) {
        return "SA-TProcessamentoTipado1589Apolice".equals(layout)
                || "ACHDI-TProcessamentoTipado6572Apolice".equals(layout);
    }

    static JsonNode record13(SanitizationContext ctx, String layout, String line) {
        if (!Record13Layouts.LAYOUTS.contains(layout) || line.length() < 14) {
            throw new IllegalArgumentException("Registro13 exige contrato PF/PJ comprovado");
        }
        Set<String> types = ctx.personTypes.get(layout + ":" + line.substring(2, 14));
        if (types == null || types.size() != 1 || types.contains("UNKNOWN")) {
            throw new IllegalArgumentException(
                    "Registro13 exige tipo PF/PJ original inequivoco no registro05 da mesma proposta e layout");
        }
        return Record13Layouts.view(layout, types.iterator().next(), line);
    }

    String sanitize(String text, String layoutId, SanitizationContext ctx, int index) {
        if (layoutId == null) {
            throw new IllegalArgumentException("Layout batch obrigatorio");
        }
        JsonNode layout = catalog.layout(layoutId);
        boolean bom = text.startsWith("\uFEFF");
        String body = bom ? text.substring(1) : text;
        StringBuilder out = new StringBuilder(bom ? "\uFEFF" : "");
        int lineNumber = 0;
        var matcher = java.util.regex.Pattern.compile("([^\\r\\n]*)(\\r\\n|\\r|\\n|$)").matcher(body);
        while (matcher.find() && matcher.start() < body.length()) {
            String line = matcher.group(1), ending = matcher.group(2);
            lineNumber++;
            if (line.isBlank()) {
                ctx.note(index, "linha[" + lineNumber + "]", "PRESERVE", "BLANK_BATCH_LINE");
                out.append(line).append(ending);
                continue;
            }
            if (PositionalVariants.literalMarker(layoutId, line)) {
                ctx.note(index, "linha[" + lineNumber + "]", "PRESERVE", "LITERAL_BATCH_MARKER_PRESERVED");
                out.append(line).append(ending);
                continue;
            }
            if (line.length() < 2) {
                throw new IllegalArgumentException("Registro vazio ou curto; base nao sanitizada");
            }
            if (!PositionalVariants.insurerMatches(layoutId, line)) {
                throw new IllegalArgumentException("SUSEP do HE ou seguradora CT/IT contradiz o layout selecionado");
            }
            JsonNode record = null;
            for (JsonNode r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(RenewalDetails.code(layoutId, line))) {
                    record = r;
                }
            }
            if (record == null) {
                throw new IllegalArgumentException("Registro fora do layout; base nao sanitizada");
            }
            boolean specialized = line.startsWith("13") && Record13Layouts.LAYOUTS.contains(layoutId);
            if (specialized) {
                record = record13(ctx, layoutId, line);
            }
            if (!specialized) {
                record = PositionalVariants.record(layoutId, record, line);
            }
            int width = 0;
            for (JsonNode f : record.path("campos")) {
                width = Math.max(width, f.path("fim").asInt());
            }
            if (specialized) {
                if (!line.substring(width).isBlank()) {
                    throw new IllegalArgumentException("Colunas adicionais do registro13 sem politica");
                }
                width = line.length();
            }
            if (width != line.length()) {
                throw new IllegalArgumentException("Comprimento divergente do layout; base nao sanitizada");
            }
            if (line.startsWith("10") && Record13Layouts.LAYOUTS.contains(layoutId)) {
                Set<String> kinds = ctx.personTypes.get(layoutId + ":" + line.substring(2, 14));
                if (kinds != null && kinds.size() == 1 && !kinds.contains("UNKNOWN")) {
                    for (JsonNode f : record.path("campos")) {
                        if (Set.of("numerodocpfoucgc", "numerocpfcgc").contains(canonical(f.path("nome").asText()))) {
                            ctx.documentKind(index, "linha[" + lineNumber + "]." + f.path("nome").asText(),
                                    kinds.contains("F") ? "CPF" : "CNPJ");
                        }
                    }
                }
            }
            char[] chars = line.toCharArray();
            boolean[] covered = new boolean[width];
            for (JsonNode f : record.path("campos")) {
                int start = f.path("inicio").asInt() - 1, end = f.path("fim").asInt();
                Arrays.fill(covered, start, end, true);
                String name = f.path("nome").asText(), old = line.substring(start, end);
                String baseAction = hasCtBankFields(layoutId) && line.startsWith("CT")
                        && Set.of("numeroDaContaParaDebito", "numeroDaContaParaDebitoPos535").contains(name)
                                ? "BANK_ACCOUNT"
                                : f.path("action").asText(policy(name));
                String configured = ctx.rules.action("BATCH", layoutId, line.substring(0, 2), name, start + 1);
                String value = ctx.applyRule(name, old.trim(), end - start, index, "linha[" + lineNumber + "]." + name,
                        baseAction, configured);
                if (!value.equals(old.trim())) {
                    if (value.length() > end - start) {
                        throw new IllegalArgumentException("Substituicao excede campo");
                    }
                    String padded = value.length() == old.trim().length()
                            ? old.substring(0, old.indexOf(old.trim())) + value
                                    + old.substring(old.indexOf(old.trim()) + old.trim().length())
                            : f.path("tipo").asText().equals("NUMERO")
                                    ? "0".repeat(end - start - value.length()) + value
                                    : value + " ".repeat(end - start - value.length());
                    padded.getChars(0, padded.length(), chars, start);
                    ctx.patches.add(new LiteralPatcher.Patch(matcher.start() + start + (bom ? 1 : 0),
                            matcher.start() + end + (bom ? 1 : 0), padded));
                }
            }
            for (int k = 2; k < width; k++) {
                if (!covered[k] && !Character.isWhitespace(chars[k])) {
                    throw new IllegalArgumentException("Dados em colunas sem politica; revise o layout");
                }
            }
            out.append(chars).append(ending);
        }
        if (lineNumber == 0) {
            throw new IllegalArgumentException("Arquivo vazio");
        }
        return out.toString();
    }
}
