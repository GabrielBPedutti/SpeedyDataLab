package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.net.URI;
import java.util.*;
import java.text.Normalizer;
import com.fasterxml.jackson.databind.JsonNode;

final class AchdiPolicies {

    // Some HDI responses contain a misdecoded label inside an otherwise valid UTF-8 envelope.
    private static final String PREFIXO_LEGADO_DE_VALIDADE = new String(
            "Cotação válida até ".getBytes(java.nio.charset.StandardCharsets.UTF_8),
            java.nio.charset.StandardCharsets.ISO_8859_1);
    private static final Set<String> ROTULOS_DE_PAGAMENTO = Set.of("Boleto", "Cartão de Crédito", "Débito em Conta");
    private static final List<String> LITERAIS_FIXOS = new ArrayList<>();
    static {
        try (var entrada = AchdiPolicies.class.getResourceAsStream("/catalog/sanitizer-achdi-message-literals.json")) {
            for (JsonNode noJson : Catalog.JSON.readTree(entrada).path("literals")) {
                LITERAIS_FIXOS.add(noJson.asText());
            }
        } catch (Exception excecao) {
            throw new IllegalStateException(excecao);
        }
    }

    private static String normalizarParaComparacao(String valor) {
        return Normalizer.normalize(valor, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9]", " ")
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private static boolean correspondeAoLiteral(String valor, String esperado) {
        if (valor.equals(esperado)) {
            return true;
        }

        String danificado = esperado.replaceAll("[^\\x00-\\x7F]", "\uFFFD");
        return valor.equals(danificado)
                || valor.equals(new String(danificado.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        java.nio.charset.StandardCharsets.ISO_8859_1));
    }

    static boolean isValorAceito(String acao, String valor) {
        if (valor.isBlank()) {
            return true;
        }

        return switch (acao) {
            case "ACHDI_PAYMENT_LABEL" -> ROTULOS_DE_PAGAMENTO.contains(valor);
            case "ACHDI_PROPOSAL_PAYMENT" -> ROTULOS_DE_PAGAMENTO.contains(valor) || valor.equals("Cartão de crédito");
            case "ACHDI_PROPOSAL_PLAN" -> ROTULOS_DE_PAGAMENTO.contains(valor)
                    || valor.matches("(?:Débito em Conta|Cartão de crédito)- Plano (?:[1-9]|1[0-2]) x");
            case "ACHDI_ORIGIN_LABEL" -> correspondeAoLiteral(valor, "Cota\u00e7\u00e3o On-Line");
            case "ACHDI_DIFFERENTIALS" -> correspondeAoLiteral(valor,
                    "HDI Bate-pronto: maior agilidade no atendimento de sinistro. Rede de oficinas referenciadas com garantia de serviço e desconto na Franquia.");
            case "ACHDI_REFERENCES" -> valor.matches(
                    " calc_santander:[0-9]+; agrup_santander:[A-Za-z0-9]+; calc_seguradora:[0-9]+; id_spd:[0-9]+;");
            case "ACHDI_OFFER_MESSAGE" -> valor.equals("A oferta foi registrada com sucesso.");
            case "ACHDI_CALLBACK" -> valor.length() <= 300 && correspondeAUrl(valor, null);
            case "ACHDI_OFFER_URL" -> correspondeAUrl(valor, "svc.aucmjv.com.br");
            case "ACHDI_COVERAGE_MESSAGE" -> correspondeACobertura(valor);
            default -> false;
        };
    }

    static boolean isMensagemSoapAceita(String contrato, String caminho, String valor) {
        if ("ACHDI-SOAP-CalcularCotacaoSantanderResponse".equals(contrato)
                && caminho.equals("Envelope.Body.CalcularCotacaoSantanderResponse.dsSaida.Documento.ErroMsg.MsgDescricao")) {
            if (valor.startsWith(PREFIXO_LEGADO_DE_VALIDADE)) {
                return PartnerMessagePolicy.isMensagemDeNegocio("Cotação válida até "
                        + valor.substring(PREFIXO_LEGADO_DE_VALIDADE.length()));
            }

            String padraoValor = "[0-9]{1,3}(?:\\.[0-9]{3}){0,2},[0-9]{2}";
            return valor.matches("Ajuste de IS da Cobertura Adicional "
                    + "(?:Faróis, Lanternas, Retrov, Auxiliar|(?:0?[1-9]|[1-9][0-9]) Dias CR Automático"
                    + "|Guincho Sem Limite KM)"
                    + "  \\([0-9]{4}\\)\\. De +" + padraoValor + " Para +" + padraoValor);
        }

        return "ACHDI-SOAP-ConfPropostaSantanderResponse".equals(contrato)
                && caminho.equals("Envelope.Body.ConfPropostaSantanderResponse.dsSaida.Documento.ErroMsg.MsgDescricao")
                && correspondeAMensagemDeProposta(valor);
    }

    private static boolean correspondeAMensagemDeProposta(String valor) {
        return valor.equals("Documento Off-Line com Divergencia nos dados de Vistoria Previa (Nao Necessita)")
                || valor.equals("Os seguintes problemas foram encontrados na efetivação da proposta: ")
                || valor.matches("Item [0-9]{6} Sujeito a solicitação de Vistoria Prévia após confirmação "
                        + "dos dados da apólice anterior  ")
                || valor.matches("Apólice anterior do item [0-9]{6} deve ser informada no caso de renovação "
                        + "\\[AJP[0-9]{3}\\]");
    }

    static boolean isMensagemDeNegocioDoParceiro(String valor) {
        if (valor.matches(
                "Horário da transmissão: [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} - Proposta foi transmitida para a Seguradora ")) {
            try {
                int inicio = "Horário da transmissão: ".length();
                java.time.LocalDateTime.parse(valor.substring(inicio, inicio + 19),
                        java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                                .withResolverStyle(java.time.format.ResolverStyle.STRICT));
                return true;
            } catch (java.time.DateTimeException excecao) {
                return false;
            }
        }
        if (correspondeAoLiteral(valor, "As altera\u00e7\u00f5es foram realizadas!")) {
            return true;
        }
        if (valor.matches("Renavan: - Renavam do item [0-9]{6} - Numero do RENAVAM esta incorreto\\.") || valor.matches(
                "Decodificador nao conseguiu validar chassi/placa do documento sera criticado na proposta\\. \\([0-9]{6}\\)")) {
            return true;
        }
        if (correspondeAoLiteral(valor, "Cota\u00e7\u00e3o sem an\u00e1lise, sujeita a aprova\u00e7\u00e3o da CIA.")) {
            return true;
        }

        return valor.matches(
                "Ajuste de IS da Cobertura Adicional (?:HDI Auto Vidros  \\([0-9]{4}\\)|Guincho [0-9]{1,4}KM  \\([0-9]{4}\\)|[0-9]{1,2} Dias CR Manual  \\([0-9]{4}\\))\\. De +[0-9.,]+ Para +[0-9.,]+");
    }

    private static boolean correspondeAUrl(String valor, String host) {
        try {
            URI uri = URI.create(valor);
            return Set.of("http", "https").contains(uri.getScheme()) && uri.getHost() != null
                    && (host == null || host.equals(uri.getHost())) && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null
                    && uri.getRawPath().matches("/[A-Za-z0-9/._-]*");
        } catch (Exception excecao) {
            return false;
        }
    }

    private static boolean correspondeACobertura(String valor) {
        if (!valor.startsWith("DETALHES DA SEGURADORA/n")) {
            return false;
        }

        for (String parte : valor.split("/n", -1)) {
            String segmento = parte.trim();
            if (segmento.isEmpty()) {
                continue;
            }
            if (LITERAIS_FIXOS.stream().anyMatch(texto -> correspondeAoLiteral(segmento, texto))) {
                continue;
            }
            if (!segmento.matches("[A-Za-zÀ-ÿ0-9\\s\\p{Punct}\uFFFD]*")) {
                return false;
            }

            String normalizado = normalizarParaComparacao(segmento);
            if (normalizado.matches(
                    "rcf v|app|servi os de assist ncia|servicos de assistencia|detalhes da seguradora|hdi seguros|cota o seguradora [0-9]+|cotacao seguradora [0-9]+|cobertura indeniza o m xima lmi valor por cobertura|cobertura indenizacao maxima lmi valor por cobertura|servi os valor do servi o|servicos valor do servico|franquia valor da franquia")) {
                continue;
            }
            if (normalizado.matches(
                    "casco (?:fipe [0-9 ]+ r [0-9 ]+|(?:facultativa|basica|reduzida|majorada) [0-9 ]+ r [0-9 ]+)")
                    || normalizado.matches(
                            "(?:rcf v dm|rcf v dc|rcf v danos morais|app invalidez|app morte) r [0-9 ]+ r [0-9 ]+")) {
                continue;
            }
            if (normalizado.matches("(?:premio r|valor l quido r|valor liquido r|valor total r|iof) [0-9 ]+")) {
                continue;
            }
            if (normalizado.matches(
                    "remunera o do corretor [0-9 ]+ sobre o valor l quido informado nesta proposta|remuneracao do corretor [0-9 ]+ sobre o valor liquido informado nesta proposta")) {
                continue;
            }
            if (normalizado.matches("assist ncia (?:guincho [0-9]+km|[0-9]+ dias cr manual|danos morais e est ticos)")
                    || normalizado.matches(
                            "assistencia (?:guincho [0-9]+km|[0-9]+ dias cr manual|danos morais e esteticos)")) {
                continue;
            }
            if (normalizado.matches(
                    "assist(?:encia| ncia) vidros com franquia de r [0-9 ]+ vidro traseiro com franquia de r [0-9 ]+ vidro lateral com franquia de r [0-9 ]+ maquina de vidros com franquia de r [0-9 ]+")) {
                continue;
            }

            return false;
        }

        return true;
    }
}
