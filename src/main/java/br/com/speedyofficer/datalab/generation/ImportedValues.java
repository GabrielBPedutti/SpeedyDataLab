package br.com.speedyofficer.datalab.generation;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Reads imported metadata and translates invalid metadata to the original rejection message. */
final class ImportedValues {

    private ImportedValues() {
    }

    static Object normalizarValorImportado(Object valor) {
        return valor instanceof Number ? new java.math.BigDecimal(valor.toString()).stripTrailingZeros() : valor;
    }

    static String obterTexto(Map<String, Object> mapa, String chave) {
        Object valor = mapa.get(chave);
        if (valor == null) {
            throw erroDeValidacao("Metadado de origem ausente: " + chave);
        }

        return valor.toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            throw erroDeValidacao("Opcoes de origem ausentes");
        }

        return (Map<String, Object>) value;
    }

    static Set<String> unirChaves(Set<String> primeiroConjunto, Set<String> segundoConjunto) {
        var resultado = new HashSet<>(primeiroConjunto);
        resultado.addAll(segundoConjunto);
        return resultado;
    }

    static IllegalArgumentException erroDeValidacao(String texto) {
        return new IllegalArgumentException(texto + ". Massa importada nao alterada.");
    }
}
