package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.identity.Synthetic;

import java.util.*;

/** Business presentation; byte positions and raw values remain in the workspace contract. */
final class WorkspaceFieldPresentation {

    private WorkspaceFieldPresentation() {
    }

    static String normalizarNomeDoCampo(String nome) {
        return Synthetic.normalized(nome).replaceAll("[^a-z0-9]", "").replaceFirst("[0-9]{2}$", "");
    }

    static boolean isVisivel(String nome, String caminho) {
        String nomeNormalizado = normalizarNomeDoCampo(nome);
        return !normalizarNomeDoCampo(caminho).contains("autenticacao")
                && !nomeNormalizado.matches(".*(?:filler|ignorar|autenticacao|password|senha|token).*")
                && !Set.of("fill", "login", "usuario", "username", "tiporegistro", "tipoderegistro", "webservice",
                        "url", "xmlentrada", "xmlsaida").contains(nomeNormalizado)
                && !nomeNormalizado.contains("sequencial") && !(nomeNormalizado.contains("quantidade")
                    && nomeNormalizado.contains("registro"));
    }

    static boolean isEditavel(String nome) {
        String nomeNormalizado = normalizarNomeDoCampo(nome);
        return isVisivel(nome, "") && (!nomeNormalizado.contains("susep") || nomeNormalizado.contains("corretor"))
                && !Set.of("codigoseguradora", "codigodaseguradora").contains(nomeNormalizado);
    }

    static String obterAssunto(String nome, String caminho) {
        String nomeNormalizado = normalizarNomeDoCampo(nome), caminhoNormalizado = normalizarNomeDoCampo(caminho);
        String registro = caminho.matches(".*\\.(?:CL|CT|IT|CD|CC|CR|P2|C4)\\..*")
                ? caminho.replaceFirst(".*\\.(CL|CT|IT|CD|CC|CR|P2|C4)\\..*", "$1")
                : "";
        if (nomeNormalizado.contains("corretor") || nomeNormalizado.contains("comissao") || caminhoNormalizado
                .contains("registro28") || registro.equals("C4")) {
            return "Corretor";
        }
        if (nomeNormalizado.contains("condutor") || nomeNormalizado.contains("motorista") || caminhoNormalizado
                .contains("registro26") || registro.equals("CD")) {
            return "Condutores";
        }
        if (nomeNormalizado.contains("cobertura") || nomeNormalizado.contains("franquia") || nomeNormalizado
                .contains("importanciasegurada")
                || caminhoNormalizado.contains("registro50") || registro.equals("CC")) {
            return "Coberturas";
        }
        if (nomeNormalizado.contains("parcela") || nomeNormalizado.contains("pagamento") || nomeNormalizado
                .contains("vencimento") || nomeNormalizado.contains("premio")
                || nomeNormalizado.contains("iof") || nomeNormalizado.contains("banco") || nomeNormalizado
                    .contains("agencia") || nomeNormalizado.contains("conta")
                || nomeNormalizado.contains("cartao") || Set.of("CR", "P2").contains(registro)) {
            return "Pagamento";
        }
        if (nomeNormalizado.contains("placa") || nomeNormalizado.contains("chassi") || nomeNormalizado
                .contains("fipe") || nomeNormalizado.contains("veiculo")
                || nomeNormalizado.contains("modelo") || nomeNormalizado.contains("fabricacao") || nomeNormalizado
                    .contains("combustivel")
                || nomeNormalizado.contains("garagem") || caminhoNormalizado.contains("registro20")
                    || caminhoNormalizado.contains("registro21")
                || caminhoNormalizado.contains("registro22") || registro.equals("IT")) {
            return "Veículo";
        }
        if (nomeNormalizado.contains("nome") || nomeNormalizado.contains("documento") || nomeNormalizado
                .contains("cpf") || nomeNormalizado.contains("cnpj")
                || nomeNormalizado.contains("cgc") || nomeNormalizado.contains("pessoa") || nomeNormalizado
                    .contains("endereco") || nomeNormalizado.contains("logradouro")
                || nomeNormalizado.contains("bairro") || nomeNormalizado.contains("cep") || nomeNormalizado
                    .contains("cidade") || nomeNormalizado.contains("municipio")
                || nomeNormalizado.contains("telefone") || nomeNormalizado.contains("email") || nomeNormalizado
                    .contains("nascimento") || caminhoNormalizado.contains("registro13")
                || caminhoNormalizado.contains("registro10") || caminhoNormalizado.contains("registro11")
                    || registro.equals("CL")) {
            return "Segurado";
        }
        if (nomeNormalizado.contains("proposta") || nomeNormalizado.contains("apolice") || nomeNormalizado
                .contains("endosso") || nomeNormalizado.contains("vigencia")
                || nomeNormalizado.contains("contrato") || nomeNormalizado.contains("sucursal")
                    || nomeNormalizado.equals("carteira") || registro.equals("CT")) {
            return "Proposta";
        }

        return "Outros campos";
    }

    static String obterRotulo(String nome) {
        String nomeNormalizado = normalizarNomeDoCampo(nome);
        Map<String, String> rotulos = Map.ofEntries(Map.entry("numeroplacaauto", "Placa"),
                Map.entry("numerodaplaca", "Placa"), Map.entry("placa", "Placa"), Map.entry("numerochassi", "Chassi"),
                Map.entry("chassi", "Chassi"), Map.entry("numerodaproposta", "Número da proposta"),
                Map.entry("numeroproposta", "Número da proposta"), Map.entry("numerodaapolice", "Número da apólice"),
                Map.entry("numeroapolice", "Número da apólice"), Map.entry("numeroapoliceanterior", "Apólice anterior"),
                Map.entry("anomodelo", "Ano do modelo"), Map.entry("anofabricacao", "Ano de fabricação"),
                Map.entry("numerododocumento", "Documento"), Map.entry("numerodocumento", "Documento"));
        if (rotulos.containsKey(nomeNormalizado)) {
            return rotulos.get(nomeNormalizado);
        }

        String valor = nome.replaceFirst("[0-9]{2}$", "")
                .replaceAll("([a-zà-ú])([A-Z])", "$1 $2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1 $2")
                .replace('_', ' ')
                .strip();
        valor = valor.replaceAll("(?i)\\bnumero\\b", "Número")
                .replaceAll("(?i)\\bapolice\\b", "Apólice")
                .replaceAll("(?i)\\bcomissao\\b", "Comissão")
                .replaceAll("(?i)\\bendereco\\b", "Endereço")
                .replaceAll("(?i)\\bveiculo\\b", "Veículo")
                .replaceAll("(?i)\\bcodigo\\b", "Código");
        return valor.isEmpty() ? nome : Character.toUpperCase(valor.charAt(0)) + valor.substring(1);
    }
}
