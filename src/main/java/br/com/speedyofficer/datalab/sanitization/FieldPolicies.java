package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.identity.Synthetic;

/** Shared classification of contract and layout field names. */
final class FieldPolicies {

    private FieldPolicies() {
    }

    static String canonical(String name) {
        return Synthetic.normalized(name).replaceFirst("\\d+$", "");
    }

    static String policy(String name) {
        return BuiltinPolicies.action(canonical(name));
    }

    static boolean cityName(String name) {
        String n = canonical(name);
        return !n.startsWith("cod")
                && (n.equals("cidade") || n.startsWith("municipio") || n.endsWith("cidade") || n.endsWith("municipio"));
    }

    static boolean retainedSensitive(String name) {
        String n = canonical(name);
        return n.contains("cep") || n.contains("nascimento") || n.contains("placa") || n.contains("chassi")
                || n.contains("apolice") || n.contains("proposta") || n.contains("agencia") || n.contains("matricula")
                || n.contains("localderisco") || n.contains("imovelsegurado") || n.contains("ddd")
                || n.contains("cnpjsusep") || n.equals("cnpjfopa");
    }
}
