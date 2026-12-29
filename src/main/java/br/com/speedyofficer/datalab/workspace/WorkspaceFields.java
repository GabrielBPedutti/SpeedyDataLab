package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.identity.Synthetic;

import java.util.Set;

final class WorkspaceFields {

    private WorkspaceFields() {
    }

    static String obterSemantica(String nome) {
        String nomeNormalizado = normalizarNomeDoCampo(nome);
        if (Set.of("placa", "numeroplacaauto", "numerodaplaca", "placadoveiculo").contains(nomeNormalizado)) {
            return "plate";
        }
        if (Set.of("chassi", "chassis", "numerochassi", "numerodochassi", "numerodochassis", "chassidoveiculo")
                .contains(nomeNormalizado)) {
            return "chassis";
        }
        if (Set.of("numerocpfcgc", "numerodocpfoucgc", "numerodocpfcnpjdocliente", "cpfcnpjdocliente", "cpfcnpj",
                "cgccpf").contains(nomeNormalizado)) {
            return "document";
        }
        if (Set.of("nomerazaosocial", "nomesegurado", "nomedocliente", "nomecliente", "nomedosegurado")
                .contains(nomeNormalizado)) {
            return "name";
        }
        if (Set.of("numeroproposta", "numerodaproposta", "codigodaproposta").contains(nomeNormalizado)) {
            return "proposal";
        }
        if (Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa",
                "tipodepessoaidentificaseoclienteepessoajuridicafisica").contains(nomeNormalizado)) {
            return "personType";
        }

        return "";
    }

    static String normalizarNomeDoCampo(String nome) {
        return Synthetic.normalized(nome).replaceAll("[^a-z0-9]", "").replaceFirst("[0-9]+$", "");
    }

    static boolean isEditavel(String nome) {
        String nomeNormalizado = normalizarNomeDoCampo(nome);
        return !nomeNormalizado.contains("filler") && !nomeNormalizado.equals("fill")
                && !nomeNormalizado.startsWith("ignor") && !nomeNormalizado.contains("tiporegistro")
                && !nomeNormalizado.contains("tipoderegistro") && !nomeNormalizado.contains("quantidadederegistro")
                    && !nomeNormalizado.contains("sequencial")
                && !nomeNormalizado.contains("susep") && !nomeNormalizado.equals("codigoseguradora")
                    && !nomeNormalizado.equals("codigodaseguradora");
    }

    static String obterRotuloMovimento(String movimento) {
        return switch (movimento) {
            case "EMISSAO" -> "Emissão";
            case "COTACAO" -> "Cotação";
            case "ENDOSSO" -> "Endosso";
            case "RENOVACAO" -> "Renovação";
            case "CANCELAMENTO" -> "Cancelamento";
            case "PARCELA" -> "Parcela";
            case "COMISSAO" -> "Comissão";
            case "PARCELA_COMISSAO" -> "Parcela / comissão";
            case "RECUSA" -> "Recusa";
            case "CRIVO" -> "Crivo";
            case "VISTORIA" -> "Vistoria";
            case "RESPOSTA" -> "Resposta";
            default -> "Arquivo";
        };
    }
}
