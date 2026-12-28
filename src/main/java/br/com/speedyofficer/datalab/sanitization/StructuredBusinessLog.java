package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.util.*;
import java.time.LocalDate;
import com.fasterxml.jackson.databind.JsonNode;

/** Closed field-by-field classification of the reviewed fragmented Registro90 format. */
final class StructuredBusinessLog {

    private static final String NUMBER = "[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?";
    private static final Map<String, String> FIELDS = load();

    private static Map<String, String> load() {
        try (var in = StructuredBusinessLog.class.getResourceAsStream("/catalog/sanitizer-business-log.json")) {
            JsonNode fields = Catalog.JSON.readTree(in).path("fields");
            Map<String, String> out = new LinkedHashMap<>();
            fields.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
            return Collections.unmodifiableMap(out);
        } catch (Exception e) {
            throw new IllegalStateException("Contrato de registro90 indisponivel", e);
        }
    }

    static Map<String, String> classify(List<String> fragments, List<String> sequences) {
        if (fragments.isEmpty() || fragments.size() > 100 || fragments.size() != sequences.size()) {
            throw invalid();
        }
        for (int i = 0; i < fragments.size(); i++) {
            if (!sequences.get(i).equals("Registro90" + String.format(Locale.ROOT, "%02d", i + 1))
                    || fragments.get(i).isEmpty() || fragments.get(i).length() > 224) {
                throw invalid();
            }
            if (i < fragments.size() - 1 && fragments.get(i).length() != 224) {
                throw invalid();
            }
        }
        String[] sections = String.join("", fragments).split(";", -1);
        if (sections.length != 10 || !sections[9].isEmpty()) {
            throw invalid();
        }
        int[] arities = { 1, 1, 6, 6, 4, 3, 2, 1 };
        for (int i = 0; i < 8; i++) {
            String[] tuples = sections[i].split("##", -1);
            if (tuples.length > 100 || (i < 2 || i > 5) && tuples.length != 1) {
                throw invalid();
            }
            for (String tuple : tuples) {
                String[] values = tuple.split(":", -1);
                if (values.length != arities[i]) {
                    throw invalid();
                }
                for (String value : values) {
                    if (value.isEmpty() || !value.matches(NUMBER)) {
                        throw invalid();
                    }
                }
                if (i == 0 && !values[0].matches("[0-9]{1,5}")) {
                    throw invalid();
                }
                if (i >= 2 && i <= 6 && !values[0].matches("[0-9]{1,5}")) {
                    throw invalid();
                }
            }
        }
        Map<String, String> classified = new LinkedHashMap<>();
        for (String pair : sections[8].split("##", -1)) {
            int colon = pair.indexOf(':');
            if (colon < 1) {
                throw invalid();
            }
            String key = pair.substring(0, colon), value = pair.substring(colon + 1), type = FIELDS.get(key);
            if (type == null || classified.containsKey(key) || !valid(type, value)) {
                throw invalid();
            }
            classified.put(key, type);
        }
        if (!classified.keySet().equals(FIELDS.keySet())) {
            throw invalid();
        }
        return Collections.unmodifiableMap(classified);
    }

    private static boolean valid(String type, String value) {
        return switch (type) {
            case "NUMBER" -> value.isEmpty() || value.matches(NUMBER);
            case "BOOLEAN" -> value.equals("true") || value.equals("false");
            case "VERSION" -> value.matches("[0-9]+p[0-9]+b[0-9]+-[0-9]+");
            case "BUSINESS_DATE", "RISK_DATE" -> date(value);
            case "DURATION" -> value.matches("[0-9]+ milliseconds");
            case "PROCESS_CODES" -> value.matches("[0-9]+(?:, [0-9]+)*");
            case "NEURAL_CLASS" -> value.equals("ALTA");
            case "PERSON_TYPE" -> value.equals("F") || value.equals("J");
            case "RISK_POSTAL_CODE" -> value.matches("[0-9]{8}");
            case "FIPE" -> value.matches("[0-9]{6}-[0-9]");
            case "STATE" -> Set
                    .of("AC", "AL", "AP", "AM", "BA", "CE", "DF", "ES", "GO", "MA", "MT", "MS", "MG", "PA", "PB", "PR",
                            "PE", "PI", "RJ", "RN", "RS", "RO", "RR", "SC", "SP", "SE", "TO")
                    .contains(value);
            case "PROVIDER_CATEGORY" -> value.equals("G");
            case "MONEY_BRL" -> value.matches(NUMBER + " BRL");
            default -> false;
        };
    }

    private static boolean date(String value) {
        try {
            return value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && LocalDate.parse(value) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException(
                "Registro90 fragmentado contem estrutura/campo sem classificacao; revise antes de sanitizar");
    }
}
