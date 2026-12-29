package br.com.speedyofficer.datalab.sanitization;

import java.util.regex.*;
import java.util.*;

/** Only recognized diagnostic envelopes may retain text. Unknown prose is never copied. */
public final class ObservationPolicy {

    public static final String CONTRACT = "RVL-Observacao";
    private static final Pattern PADRAO_LINHA = Pattern.compile(
            "^Erro ao ler se[cç][aã]o\\s+\"([0-9]{2})\"\\. Mensagem: ([\\s\\S]*?)\\. Conteudo Linha: \"([^\\r\\n]*)\"$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PADRAO_VALOR = Pattern.compile(
            "^(?:\\. )?O valor ([\\s\\S]*) enviado no campo ([^\\r\\n]+) excede a quantidade m[aá]xima \\(([0-9]+)\\) permitida de caracteres$",
            Pattern.CASE_INSENSITIVE);

    public record Embedded(String record, String diagnostic, String line) {
    }

    public record InvalidValue(String value, String field, String limit) {
    }

    public static Embedded embedded(String text) {
        var correspondencia = PADRAO_LINHA.matcher(text);
        return correspondencia.matches() ? new Embedded(correspondencia.group(1), correspondencia.group(2),
                correspondencia.group(3)) : null;
    }

    public static InvalidValue invalidValue(String text) {
        var correspondencia = PADRAO_VALOR.matcher(text);
        return correspondencia.matches() ? new InvalidValue(correspondencia.group(1), correspondencia.group(2),
                correspondencia.group(3)) : null;
    }

    public static List<String> validationMessages(String text) {
        String prefixo = "Um ou mais campos tem valores inválidos ou diferentes da regra estabelecida. Mensagem interna: ",
                sufixo = ", por: br.com.speedyofficer.libs.exception.ValidacaoEntradaException";
        if (!text.startsWith(prefixo) || !text.endsWith(sufixo)) {
            return null;
        }

        String interno = text.substring(prefixo.length(), text.length() - sufixo.length());
        int causas = interno.indexOf(". Originado em: ");
        if (causas >= 0) {
            interno = interno.substring(0, causas);
        }
        if (interno.startsWith(". ")) {
            interno = interno.substring(2);
        }

        String[] partes = interno.split("\\. (?=O valor )", -1);
        if (partes.length > 100) {
            throw new IllegalArgumentException("Observacao excede100 mensagens de validacao");
        }

        return List.of(partes);
    }

    public static boolean recognized(String text) {
        return PartnerMessagePolicy.buscarMensagemDeVeiculo(text) != null || embedded(text) != null
                || invalidValue(text) != null
                || validationMessages(text) != null || technical(text);
    }

    public static boolean technical(String text) {
        text = text.strip();
        return text.matches("(?i)202\\s*\u2014\\s*Accepted") || text.matches("(?i)Accepted\\s*\u2014\\s*202")
                || text.equals("Gerado a partir da apólice.") || text.matches("(?i)Accepted[\\s\uFFFD\u00a7-]*202")
                || text.equals("OK 200")
                || text.matches("Número de Proposta do Corretor atualizado de [0-9]+ para [0-9]+ com SUCESSO!")
                || text.matches(
                        "NUMERO DE CORRETOR \\([0-9]+\\) ALTERADO DO ORIGINAL NO DIA [0-9]{2}/[0-9]{2}/[0-9]{2} às [0-9]{2}:[0-9]{2}:[0-9]{2}\\. POR SOLICITACAO DA HDI, UMA NOVA VERSÃO DA PROPOSTA DEVE SER EMITIDA")
                || text.matches("(?i)Proposta (Transmitida|Cancelada)")
                || text.equals("CPF/CNPJ do segurado nao informado.")
                || text.equals("CPF/CNPJ do segurado não informado.") || text.matches(
                        "Falha gerando endosso na base MCS\\. E: Invalid column name 'COD_CLIENTE'\\. Passo: [0-9]{1,6}\\. \\(Houve um erro na atualiza[cç][aã]o da Proposta\\. Passo: [0-9]{1,6}\\.\\)");
    }
}
