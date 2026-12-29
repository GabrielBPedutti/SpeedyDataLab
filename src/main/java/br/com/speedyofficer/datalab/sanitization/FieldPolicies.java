package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.identity.Synthetic;

/** Shared classification of contract and layout field names. */
final class FieldPolicies {

    private FieldPolicies() {
    }

    static String normalizarNome(String nome) {
        return Synthetic.normalized(nome).replaceFirst("\\d+$", "");
    }

    static String obterPolitica(String nome) {
        return BuiltinPolicies.obterAcao(normalizarNome(nome));
    }

    static boolean isNomeDeCidade(String nome) {
        String nomeCanonico = normalizarNome(nome);
        return !nomeCanonico.startsWith("cod")
                && (nomeCanonico.equals("cidade") || nomeCanonico.startsWith("municipio")
                    || nomeCanonico.endsWith("cidade") || nomeCanonico.endsWith("municipio"));
    }

    static boolean isDadoSensivelPreservado(String nome) {
        String nomeCanonico = normalizarNome(nome);
        return nomeCanonico.contains("cep") || nomeCanonico.contains("nascimento") || nomeCanonico.contains("placa")
                || nomeCanonico.contains("chassi")
                || nomeCanonico.contains("apolice") || nomeCanonico.contains("proposta") || nomeCanonico
                    .contains("agencia") || nomeCanonico.contains("matricula")
                || nomeCanonico.contains("localderisco") || nomeCanonico.contains("imovelsegurado") || nomeCanonico
                    .contains("ddd")
                || nomeCanonico.contains("cnpjsusep") || nomeCanonico.equals("cnpjfopa");
    }
}
