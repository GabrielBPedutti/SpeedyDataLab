package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.util.*;
import java.time.LocalDate;
import com.fasterxml.jackson.databind.JsonNode;

/** Closed field-by-field classification of the reviewed fragmented Registro90 format. */
final class StructuredBusinessLog {

    private static final String PADRAO_NUMERO = "[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?";
    private static final Map<String, String> CAMPOS_DO_LOG = carregar();

    private static Map<String, String> carregar() {
        try (var entrada = StructuredBusinessLog.class.getResourceAsStream("/catalog/sanitizer-business-log.json")) {
            JsonNode campos = Catalog.JSON.readTree(entrada).path("fields");
            Map<String, String> saida = new LinkedHashMap<>();
            campos.fields().forEachRemaining(itemDoMapa -> saida.put(itemDoMapa.getKey(), itemDoMapa.getValue().asText()));
            return Collections.unmodifiableMap(saida);
        } catch (Exception excecao) {
            throw new IllegalStateException("Contrato de registro90 indisponivel", excecao);
        }
    }

    static Map<String, String> classificar(List<String> fragmentos, List<String> sequencias) {
        if (fragmentos.isEmpty() || fragmentos.size() > 100 || fragmentos.size() != sequencias.size()) {
            throw criarErro();
        }

        for (int indice = 0; indice < fragmentos.size(); indice++) {
            if (!sequencias.get(indice).equals("Registro90" + String.format(Locale.ROOT, "%02d", indice + 1))
                    || fragmentos.get(indice).isEmpty() || fragmentos.get(indice).length() > 224) {
                throw criarErro();
            }
            if (indice < fragmentos.size() - 1 && fragmentos.get(indice).length() != 224) {
                throw criarErro();
            }
        }

        String[] secoes = String.join("", fragmentos).split(";", -1);
        if (secoes.length != 10 || !secoes[9].isEmpty()) {
            throw criarErro();
        }

        int[] aridades = { 1, 1, 6, 6, 4, 3, 2, 1 };
        for (int indice = 0; indice < 8; indice++) {
            String[] tuplas = secoes[indice].split("##", -1);
            if (tuplas.length > 100 || (indice < 2 || indice > 5) && tuplas.length != 1) {
                throw criarErro();
            }

            for (String tupla : tuplas) {
                String[] valores = tupla.split(":", -1);
                if (valores.length != aridades[indice]) {
                    throw criarErro();
                }

                for (String valor : valores) {
                    if (valor.isEmpty() || !valor.matches(PADRAO_NUMERO)) {
                        throw criarErro();
                    }
                }
                if (indice == 0 && !valores[0].matches("[0-9]{1,5}")) {
                    throw criarErro();
                }
                if (indice >= 2 && indice <= 6 && !valores[0].matches("[0-9]{1,5}")) {
                    throw criarErro();
                }
            }
        }

        Map<String, String> classificado = new LinkedHashMap<>();
        for (String par : secoes[8].split("##", -1)) {
            int doisPontos = par.indexOf(':');
            if (doisPontos < 1) {
                throw criarErro();
            }

            String chave = par.substring(0, doisPontos), valor = par.substring(doisPontos + 1), tipo =
                    CAMPOS_DO_LOG.get(chave);
            if (tipo == null || classificado.containsKey(chave) || !isValido(tipo, valor)) {
                throw criarErro();
            }
            classificado.put(chave, tipo);
        }
        if (!classificado.keySet().equals(CAMPOS_DO_LOG.keySet())) {
            throw criarErro();
        }

        return Collections.unmodifiableMap(classificado);
    }

    private static boolean isValido(String tipo, String valor) {
        return switch (tipo) {
            case "NUMBER" -> valor.isEmpty() || valor.matches(PADRAO_NUMERO);
            case "BOOLEAN" -> valor.equals("true") || valor.equals("false");
            case "VERSION" -> valor.matches("[0-9]+p[0-9]+b[0-9]+-[0-9]+");
            case "BUSINESS_DATE", "RISK_DATE" -> validaData(valor);
            case "DURATION" -> valor.matches("[0-9]+ milliseconds");
            case "PROCESS_CODES" -> valor.matches("[0-9]+(?:, [0-9]+)*");
            case "NEURAL_CLASS" -> valor.equals("ALTA");
            case "PERSON_TYPE" -> valor.equals("F") || valor.equals("J");
            case "RISK_POSTAL_CODE" -> valor.matches("[0-9]{8}");
            case "FIPE" -> valor.matches("[0-9]{6}-[0-9]");
            case "STATE" -> Set
                    .of("AC", "AL", "AP", "AM", "BA", "CE", "DF", "ES", "GO", "MA", "MT", "MS", "MG", "PA", "PB", "PR",
                            "PE", "PI", "RJ", "RN", "RS", "RO", "RR", "SC", "SP", "SE", "TO")
                    .contains(valor);
            case "PROVIDER_CATEGORY" -> valor.equals("G");
            case "MONEY_BRL" -> valor.matches(PADRAO_NUMERO + " BRL");
            default -> false;
        };
    }

    private static boolean validaData(String valor) {
        try {
            return valor.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && LocalDate.parse(valor) != null;
        } catch (Exception excecao) {
            return false;
        }
    }

    private static IllegalArgumentException criarErro() {
        return new IllegalArgumentException(
                "Registro90 fragmentado contem estrutura/campo sem classificacao; revise antes de sanitizar");
    }
}
