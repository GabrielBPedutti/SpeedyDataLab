package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.identity.Synthetic;

import java.util.*;

/** Business presentation; byte positions and raw values remain in the workspace contract. */
final class WorkspaceFieldPresentation {

    private WorkspaceFieldPresentation() {
    }

    static String normal(String name) {
        return Synthetic.normalized(name).replaceAll("[^a-z0-9]", "").replaceFirst("[0-9]{2}$", "");
    }

    static boolean visible(String name, String path) {
        String n = normal(name);
        return !normal(path).contains("autenticacao")
                && !n.matches(".*(?:filler|ignorar|autenticacao|password|senha|token).*")
                && !Set.of("fill", "login", "usuario", "username", "tiporegistro", "tipoderegistro", "webservice",
                        "url", "xmlentrada", "xmlsaida").contains(n)
                && !n.contains("sequencial") && !(n.contains("quantidade") && n.contains("registro"));
    }

    static boolean editable(String name) {
        String n = normal(name);
        return visible(name, "") && (!n.contains("susep") || n.contains("corretor"))
                && !Set.of("codigoseguradora", "codigodaseguradora").contains(n);
    }

    static String subject(String name, String path) {
        String n = normal(name), p = normal(path);
        String record = path.matches(".*\\.(?:CL|CT|IT|CD|CC|CR|P2|C4)\\..*")
                ? path.replaceFirst(".*\\.(CL|CT|IT|CD|CC|CR|P2|C4)\\..*", "$1")
                : "";
        if (n.contains("corretor") || n.contains("comissao") || p.contains("registro28") || record.equals("C4")) {
            return "Corretor";
        }
        if (n.contains("condutor") || n.contains("motorista") || p.contains("registro26") || record.equals("CD")) {
            return "Condutores";
        }
        if (n.contains("cobertura") || n.contains("franquia") || n.contains("importanciasegurada")
                || p.contains("registro50") || record.equals("CC")) {
            return "Coberturas";
        }
        if (n.contains("parcela") || n.contains("pagamento") || n.contains("vencimento") || n.contains("premio")
                || n.contains("iof") || n.contains("banco") || n.contains("agencia") || n.contains("conta")
                || n.contains("cartao") || Set.of("CR", "P2").contains(record)) {
            return "Pagamento";
        }
        if (n.contains("placa") || n.contains("chassi") || n.contains("fipe") || n.contains("veiculo")
                || n.contains("modelo") || n.contains("fabricacao") || n.contains("combustivel")
                || n.contains("garagem") || p.contains("registro20") || p.contains("registro21")
                || p.contains("registro22") || record.equals("IT")) {
            return "Veículo";
        }
        if (n.contains("nome") || n.contains("documento") || n.contains("cpf") || n.contains("cnpj")
                || n.contains("cgc") || n.contains("pessoa") || n.contains("endereco") || n.contains("logradouro")
                || n.contains("bairro") || n.contains("cep") || n.contains("cidade") || n.contains("municipio")
                || n.contains("telefone") || n.contains("email") || n.contains("nascimento") || p.contains("registro13")
                || p.contains("registro10") || p.contains("registro11") || record.equals("CL")) {
            return "Segurado";
        }
        if (n.contains("proposta") || n.contains("apolice") || n.contains("endosso") || n.contains("vigencia")
                || n.contains("contrato") || n.contains("sucursal") || n.equals("carteira") || record.equals("CT")) {
            return "Proposta";
        }
        return "Outros campos";
    }

    static String label(String name) {
        String n = normal(name);
        Map<String, String> labels = Map.ofEntries(Map.entry("numeroplacaauto", "Placa"),
                Map.entry("numerodaplaca", "Placa"), Map.entry("placa", "Placa"), Map.entry("numerochassi", "Chassi"),
                Map.entry("chassi", "Chassi"), Map.entry("numerodaproposta", "Número da proposta"),
                Map.entry("numeroproposta", "Número da proposta"), Map.entry("numerodaapolice", "Número da apólice"),
                Map.entry("numeroapolice", "Número da apólice"), Map.entry("numeroapoliceanterior", "Apólice anterior"),
                Map.entry("anomodelo", "Ano do modelo"), Map.entry("anofabricacao", "Ano de fabricação"),
                Map.entry("numerododocumento", "Documento"), Map.entry("numerodocumento", "Documento"));
        if (labels.containsKey(n)) {
            return labels.get(n);
        }
        String value = name.replaceFirst("[0-9]{2}$", "")
                .replaceAll("([a-zà-ú])([A-Z])", "$1 $2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1 $2")
                .replace('_', ' ')
                .strip();
        value = value.replaceAll("(?i)\\bnumero\\b", "Número")
                .replaceAll("(?i)\\bapolice\\b", "Apólice")
                .replaceAll("(?i)\\bcomissao\\b", "Comissão")
                .replaceAll("(?i)\\bendereco\\b", "Endereço")
                .replaceAll("(?i)\\bveiculo\\b", "Veículo")
                .replaceAll("(?i)\\bcodigo\\b", "Código");
        return value.isEmpty() ? name : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }
}
