package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.net.URI;
import java.util.*;
import java.text.Normalizer;
import com.fasterxml.jackson.databind.JsonNode;

final class AchdiPolicies {

    private static final List<String> FIXED = new ArrayList<>();
    static {
        try (var in = AchdiPolicies.class.getResourceAsStream("/catalog/sanitizer-achdi-message-literals.json")) {
            for (JsonNode n : Catalog.JSON.readTree(in).path("literals")) {
                FIXED.add(n.asText());
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String comparable(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9]", " ")
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private static boolean literal(String value, String expected) {
        if (value.equals(expected)) {
            return true;
        }
        String damaged = expected.replaceAll("[^\\x00-\\x7F]", "\uFFFD");
        return value.equals(damaged)
                || value.equals(new String(damaged.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        java.nio.charset.StandardCharsets.ISO_8859_1));
    }

    static boolean accepted(String action, String value) {
        if (value.isBlank()) {
            return true;
        }
        return switch (action) {
            case "ACHDI_PAYMENT_LABEL" -> Set.of("Boleto", "Cartão de Crédito", "Débito em Conta").contains(value);
            case "ACHDI_ORIGIN_LABEL" -> literal(value, "Cota\u00e7\u00e3o On-Line");
            case "ACHDI_DIFFERENTIALS" -> literal(value,
                    "HDI Bate-pronto: maior agilidade no atendimento de sinistro. Rede de oficinas referenciadas com garantia de serviço e desconto na Franquia.");
            case "ACHDI_REFERENCES" -> value.matches(
                    " calc_santander:[0-9]+; agrup_santander:[A-Za-z0-9]+; calc_seguradora:[0-9]+; id_spd:[0-9]+;");
            case "ACHDI_OFFER_MESSAGE" -> value.equals("A oferta foi registrada com sucesso.");
            case "ACHDI_CALLBACK" -> value.length() <= 300 && url(value, null);
            case "ACHDI_OFFER_URL" -> url(value, "svc.aucmjv.com.br");
            case "ACHDI_COVERAGE_MESSAGE" -> coverage(value);
            default -> false;
        };
    }

    static boolean partnerBusiness(String value) {
        if (value.matches(
                "Horário da transmissão: [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} - Proposta foi transmitida para a Seguradora ")) {
            try {
                int start = "Horário da transmissão: ".length();
                java.time.LocalDateTime.parse(value.substring(start, start + 19),
                        java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                                .withResolverStyle(java.time.format.ResolverStyle.STRICT));
                return true;
            } catch (java.time.DateTimeException e) {
                return false;
            }
        }
        if (literal(value, "As altera\u00e7\u00f5es foram realizadas!")) {
            return true;
        }
        if (value.matches("Renavan: - Renavam do item [0-9]{6} - Numero do RENAVAM esta incorreto\\.") || value.matches(
                "Decodificador nao conseguiu validar chassi/placa do documento sera criticado na proposta\\. \\([0-9]{6}\\)")) {
            return true;
        }
        if (literal(value, "Cota\u00e7\u00e3o sem an\u00e1lise, sujeita a aprova\u00e7\u00e3o da CIA.")) {
            return true;
        }
        return value.matches(
                "Ajuste de IS da Cobertura Adicional (?:HDI Auto Vidros  \\([0-9]{4}\\)|Guincho [0-9]{1,4}KM  \\([0-9]{4}\\)|[0-9]{1,2} Dias CR Manual  \\([0-9]{4}\\))\\. De +[0-9.,]+ Para +[0-9.,]+");
    }

    private static boolean url(String value, String host) {
        try {
            URI uri = URI.create(value);
            return Set.of("http", "https").contains(uri.getScheme()) && uri.getHost() != null
                    && (host == null || host.equals(uri.getHost())) && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null
                    && uri.getRawPath().matches("/[A-Za-z0-9/._-]*");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean coverage(String value) {
        if (!value.startsWith("DETALHES DA SEGURADORA/n")) {
            return false;
        }
        for (String part : value.split("/n", -1)) {
            String segment = part.trim();
            if (segment.isEmpty()) {
                continue;
            }
            if (FIXED.stream().anyMatch(s -> literal(segment, s))) {
                continue;
            }
            if (!segment.matches("[A-Za-zÀ-ÿ0-9\\s\\p{Punct}\uFFFD]*")) {
                return false;
            }
            String normalized = comparable(segment);
            if (normalized.matches(
                    "rcf v|app|servi os de assist ncia|servicos de assistencia|detalhes da seguradora|hdi seguros|cota o seguradora [0-9]+|cotacao seguradora [0-9]+|cobertura indeniza o m xima lmi valor por cobertura|cobertura indenizacao maxima lmi valor por cobertura|servi os valor do servi o|servicos valor do servico|franquia valor da franquia")) {
                continue;
            }
            if (normalized.matches(
                    "casco (?:fipe [0-9 ]+ r [0-9 ]+|(?:facultativa|basica|reduzida|majorada) [0-9 ]+ r [0-9 ]+)")
                    || normalized.matches(
                            "(?:rcf v dm|rcf v dc|rcf v danos morais|app invalidez|app morte) r [0-9 ]+ r [0-9 ]+")) {
                continue;
            }
            if (normalized.matches("(?:premio r|valor l quido r|valor liquido r|valor total r|iof) [0-9 ]+")) {
                continue;
            }
            if (normalized.matches(
                    "remunera o do corretor [0-9 ]+ sobre o valor l quido informado nesta proposta|remuneracao do corretor [0-9 ]+ sobre o valor liquido informado nesta proposta")) {
                continue;
            }
            if (normalized.matches("assist ncia (?:guincho [0-9]+km|[0-9]+ dias cr manual|danos morais e est ticos)")
                    || normalized.matches(
                            "assistencia (?:guincho [0-9]+km|[0-9]+ dias cr manual|danos morais e esteticos)")) {
                continue;
            }
            if (normalized.matches(
                    "assist(?:encia| ncia) vidros com franquia de r [0-9 ]+ vidro traseiro com franquia de r [0-9 ]+ vidro lateral com franquia de r [0-9 ]+ maquina de vidros com franquia de r [0-9 ]+")) {
                continue;
            }
            return false;
        }
        return true;
    }
}
