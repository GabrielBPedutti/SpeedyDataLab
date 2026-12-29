package br.com.speedyofficer.datalab.sanitization;

import java.util.regex.*;

/** Closed message grammar: arbitrary partner prose is never preserved. */
final class PartnerMessagePolicy {

    private static final Pattern PADRAO_VEICULO = Pattern.compile(
            "^Chassi: - Item [0-9]{6} - Existe um documento com a mesma Placa/Chassi:([A-Za-z]{3}-?[0-9][A-Za-z0-9][0-9]{2})/([A-HJ-NPR-Za-hj-npr-z0-9]{17}) na mesma vigência\\. \\([0-9]{2}\\.[0-9]{3}\\.[0-9]{3}\\.[A-Z]\\.[0-9]{6}\\.[0-9]{6} : [0-9]{6}\\) \\[AJP016\\]$");

    static Matcher buscarMensagemDeVeiculo(String texto) {
        Matcher correspondencia = PADRAO_VEICULO.matcher(texto);
        return correspondencia.matches() ? correspondencia : null;
    }

    static boolean isMensagemDeNegocio(String texto) {
        return texto.equals("Proposta finalizada com sucesso.") || texto.matches(
                "Hor[\u00e1\uFFFD]rio da transmiss[\u00e3\uFFFD]o: [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} - Proposta foi transmitida para a Seguradora ")
                || texto.equals("Proposta efetivada sem pré análise de subscrição, sujeita a aprovação da Cia.")
                || texto.equals("As alterações foram realizadas!")
                || texto.matches("Premio enviado divergente da somatoria\\.?")
                || texto.equals("TAG Documento, Carteira não cadastrada")
                || texto.matches("Bonus Ajustado de \\((?:vazio|[0-9]{2})\\) para [0-9]{2}\\.")
                || texto.matches("Ajuste de RCF (?:DM|DP)\\. De +[0-9.,]+ para +[0-9.,]+ \\(valor minimo\\)\\.")
                || texto.matches("Cotação válida até [0-9]{2}/[0-9]{2}/[0-9]{4} \\(AJC36\\)\\.")
                || texto.matches(
                        "Ajuste de IS da Cobertura Adicional (?:Pequenos Reparos Serviço  \\(0980\\)|Proteção Pneus e Rodas  \\(0981\\))\\. De +[0-9.,]+ Para +[0-9.,]+")
                || texto.matches(
                        "Proposta efetuada com Sucesso! \\(Documento:[0-9]{2}\\.[0-9]{3}\\.[0-9]{3}\\.[A-Z]\\.[0-9]{6}\\.[0-9]{6}\\)")
                || texto.matches("Falha ao tentar Decodificar Placa/Chassi sera criticado na proposta \\([0-9]{6}\\)");
    }
}
