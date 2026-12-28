package br.com.speedyofficer.datalab.generation;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Reads imported metadata and translates invalid metadata to the original rejection message. */
final class ImportedValues {

    private ImportedValues() {
    }

    static Object normal(Object value) {
        return value instanceof Number ? new java.math.BigDecimal(value.toString()).stripTrailingZeros() : value;
    }

    static String text(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) {
            throw error("Metadado de origem ausente: " + key);
        }
        return value.toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            throw error("Opcoes de origem ausentes");
        }
        return (Map<String, Object>) value;
    }

    static Set<String> union(Set<String> a, Set<String> b) {
        var result = new HashSet<>(a);
        result.addAll(b);
        return result;
    }

    static IllegalArgumentException error(String text) {
        return new IllegalArgumentException(text + ". Massa importada nao alterada.");
    }
}
