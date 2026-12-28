package br.com.speedyofficer.datalab.sanitization;

import java.util.regex.*;

/** Closed message grammar: arbitrary partner prose is never preserved. */
final class PartnerMessagePolicy {

    private static final Pattern VEHICLE = Pattern.compile(
            "^Chassi: - Item [0-9]{6} - Existe um documento com a mesma Placa/Chassi:([A-Za-z]{3}-?[0-9][A-Za-z0-9][0-9]{2})/([A-HJ-NPR-Za-hj-npr-z0-9]{17}) na mesma vigência\\. \\([0-9]{2}\\.[0-9]{3}\\.[0-9]{3}\\.[A-Z]\\.[0-9]{6}\\.[0-9]{6} : [0-9]{6}\\) \\[AJP016\\]$");

    static Matcher vehicle(String text) {
        Matcher m = VEHICLE.matcher(text);
        return m.matches() ? m : null;
    }

    static boolean business(String text) {
        return text.equals("Proposta finalizada com sucesso.") || text.matches(
                "Hor[\u00e1\uFFFD]rio da transmiss[\u00e3\uFFFD]o: [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} - Proposta foi transmitida para a Seguradora ")
                || text.equals("Proposta efetivada sem pré análise de subscrição, sujeita a aprovação da Cia.")
                || text.equals("As alterações foram realizadas!")
                || text.matches("Premio enviado divergente da somatoria\\.?")
                || text.equals("TAG Documento, Carteira não cadastrada")
                || text.matches("Bonus Ajustado de \\((?:vazio|[0-9]{2})\\) para [0-9]{2}\\.")
                || text.matches("Ajuste de RCF (?:DM|DP)\\. De +[0-9.,]+ para +[0-9.,]+ \\(valor minimo\\)\\.")
                || text.matches("Cotação válida até [0-9]{2}/[0-9]{2}/[0-9]{4} \\(AJC36\\)\\.")
                || text.matches(
                        "Ajuste de IS da Cobertura Adicional (?:Pequenos Reparos Serviço  \\(0980\\)|Proteção Pneus e Rodas  \\(0981\\))\\. De +[0-9.,]+ Para +[0-9.,]+")
                || text.matches(
                        "Proposta efetuada com Sucesso! \\(Documento:[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}\\.[A-Z]\\.[0-9]{6}\\.[0-9]{6}\\)")
                || text.matches("Falha ao tentar Decodificar Placa/Chassi sera criticado na proposta \\([0-9]{6}\\)");
    }
}
