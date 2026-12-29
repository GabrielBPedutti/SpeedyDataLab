package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.canonical;
import static br.com.speedyofficer.datalab.sanitization.FieldPolicies.policy;

/** Processes recognized messages and delegates embedded records to the batch handler. */
final class ObservationSanitizer implements SanitizationContext.Messages {

    private final Catalog catalog;
    private final BatchSanitizer batch;

    ObservationSanitizer(Catalog catalog, BatchSanitizer batch) {
        this.catalog = catalog;
        this.batch = batch;
    }

    @Override
    public String observation(String text, SanitizationContext ctx, int file, String path) {
        if (text.isBlank()) {
            return text;
        }
        if (PartnerMessagePolicy.vehicle(text) != null) {
            return partnerMessage(text, ctx, file, path);
        }
        var validations = ObservationPolicy.validationMessages(text);
        if (validations != null) {
            if (++ctx.observationDepth > 8) {
                throw new IllegalArgumentException("Observacao excede profundidade8");
            }
            try {
                if (text.contains(". Originado em: ")) {
                    throw new IllegalArgumentException("Causas da excecao exigem politica antes de sanitizar");
                }
                List<LiteralPatcher.Patch> patches = new ArrayList<>();
                int cursor = 0;
                for (int i = 0; i < validations.size(); i++) {
                    String part = validations.get(i),
                            value = observation(part, ctx, file, path + ".validacao[" + i + "]");
                    int start = text.indexOf(part, cursor);
                    if (start < 0) {
                        throw new IllegalArgumentException("Envelope de validacao ambiguo");
                    }
                    if (!part.equals(value)) {
                        patches.add(new LiteralPatcher.Patch(start, start + part.length(), value));
                    }
                    cursor = start + part.length();
                }
                ctx.note(file, path, "REPLACE", "OBSERVATION_JAVA_ENVELOPE_SANITIZED");
                return LiteralPatcher.apply(text, patches);
            } finally {
                ctx.observationDepth--;
            }
        }
        var embedded = ObservationPolicy.embedded(text);
        if (embedded != null) {
            if (ctx.observationLayout == null) {
                throw new IllegalArgumentException("Observacao com linha embutida exige layout explicito");
            }
            if (!embedded.line().startsWith(embedded.record())) {
                throw new IllegalArgumentException("Registro da observacao contradiz a linha embutida");
            }
            var layout = catalog.layout(ctx.observationLayout);
            JsonNode record = null;
            for (JsonNode r : layout.path("registros")) {
                if (r.path("codigo").asText().equals(embedded.record())) {
                    record = r;
                }
            }
            if (record == null) {
                throw new IllegalArgumentException("Registro da observacao fora do layout");
            }
            if (embedded.record().equals("13")) {
                record = BatchSanitizer.record13(ctx, ctx.observationLayout, embedded.line());
            }
            for (JsonNode f : record.path("campos")) {
                if (Set.of("resto", "conteudo").contains(canonical(f.path("nome").asText()))) {
                    throw new IllegalArgumentException(
                            "Registro da observacao tem estrutura sem politica; selecione outra politica ou remova o texto");
                }
            }
            String line = batch.sanitize(embedded.line(), ctx.observationLayout, ctx, file);
            if (!ObservationPolicy.technical(embedded.diagnostic())) {
                throw new IllegalArgumentException(
                        "Diagnostico da observacao sem politica; revise ou selecione remocao explicita");
            }
            String diagnostic = embedded.diagnostic();
            ctx.note(file, path, "REPLACE", "OBSERVATION_EMBEDDED_LINE_SANITIZED");
            if (!diagnostic.equals(embedded.diagnostic())) {
                ctx.note(file, path + ".mensagem", "REPLACE", "OBSERVATION_DIAGNOSTIC_CLEARED");
            }
            return text.substring(0, text.length() - embedded.line().length() - 1) + line + "\"";
        }
        var invalid = ObservationPolicy.invalidValue(text);
        if (invalid != null) {
            String name = null;
            for (JsonNode l : catalog.layouts()) {
                for (JsonNode r : l.path("registros")) {
                    for (JsonNode f : r.path("campos")) {
                        if (canonical(f.path("nome").asText()).equals(canonical(invalid.field()))) {
                            name = f.path("nome").asText();
                        }
                    }
                }
            }
            if (name != null && Set
                    .of("NAME", "DOCUMENT", "EMAIL", "PHONE", "DIGITS", "CARD", "TOKEN", "ADDRESS", "PLATE", "VIN")
                    .contains(policy(name))) {
                String value;
                if (policy(name).equals("DOCUMENT")) {
                    try {
                        TaxDocument.parse(ctx.documentTypes.getOrDefault(canonical(name), name), invalid.value());
                        value = ctx.replace(name, invalid.value(), 0, file, path + ".valor");
                    } catch (IllegalArgumentException e) {
                        value = "[documento invalido removido]";
                        ctx.note(file, path + ".valor", "REPLACE", "OBSERVATION_INVALID_DOCUMENT_CLEARED");
                    }
                } else if (Set.of("NAME", "EMAIL", "ADDRESS").contains(policy(name))) {
                    // The validation message itself describes an overlong value.
                    int size = invalid.value().length();
                    value = ctx.replace(name, invalid.value(), size, file, path + ".valor");
                    value += " ".repeat(size - value.length());
                } else {
                    value = ctx.replace(name, invalid.value(), 0, file, path + ".valor");
                }
                ctx.note(file, path, "REPLACE", "OBSERVATION_VALIDATION_VALUE_SANITIZED");
                int start = (text.startsWith(". ") ? 2 : 0) + "O valor ".length();
                ctx.note(file, path + ".valor", "REPLACE", "ORIGINAL_VALUE_LENGTH_" + invalid.value().length());
                return text.substring(0, start) + value + text.substring(start + invalid.value().length());
            }
        }
        if (ObservationPolicy.technical(text)) {
            ctx.note(file, path, "PRESERVE", "OBSERVATION_TECHNICAL_RECOGNIZED");
            return text;
        }
        throw new IllegalArgumentException("Observação sem regra de sanitização no campo " + path
                + ". Confira o layout da observação antes de exportar.");
    }

    @Override
    public String partnerMessage(String text, SanitizationContext ctx, int file, String path) {
        var m = PartnerMessagePolicy.vehicle(text);
        if (m != null) {
            String plate = ctx.replaceAs("Placa", m.group(1), 0, file, path + ".placa", "PLATE"),
                    vin = ctx.replaceAs("Chassi", m.group(2), 0, file, path + ".chassi", "VIN");
            ctx.note(file, path, "REPLACE", "PARTNER_VEHICLE_MESSAGE_SANITIZED");
            return text.substring(0, m.start(1)) + plate + text.substring(m.end(1), m.start(2)) + vin
                    + text.substring(m.end(2));
        }
        if (PartnerMessagePolicy.business(text) || AchdiPolicies.partnerBusiness(text)
                || AchdiPolicies.soapMessage(ctx.contract, path, text)) {
            ctx.note(file, path, "PRESERVE", "PARTNER_BUSINESS_MESSAGE_RECOGNIZED");
            return text;
        }
        if (text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException("Mensagem da seguradora sem regra de sanitização no campo " + path
                + ". Revise o formato da mensagem antes de exportar.");
    }
}
