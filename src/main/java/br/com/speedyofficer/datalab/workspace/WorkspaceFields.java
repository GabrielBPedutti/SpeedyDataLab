package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.identity.Synthetic;

import java.util.Set;

final class WorkspaceFields {

    private WorkspaceFields() {
    }

    static String semantic(String name) {
        String n = normal(name);
        if (Set.of("placa", "numeroplacaauto", "numerodaplaca", "placadoveiculo").contains(n)) {
            return "plate";
        }
        if (Set.of("chassi", "chassis", "numerochassi", "numerodochassi", "numerodochassis", "chassidoveiculo")
                .contains(n)) {
            return "chassis";
        }
        if (Set.of("numerocpfcgc", "numerodocpfoucgc", "numerodocpfcnpjdocliente", "cpfcnpjdocliente", "cpfcnpj",
                "cgccpf").contains(n)) {
            return "document";
        }
        if (Set.of("nomerazaosocial", "nomesegurado", "nomedocliente", "nomecliente", "nomedosegurado").contains(n)) {
            return "name";
        }
        if (Set.of("numeroproposta", "numerodaproposta", "codigodaproposta").contains(n)) {
            return "proposal";
        }
        if (Set.of("tipopessoa", "tipodepessoa", "tipopessoasegurado", "codigotipopessoa",
                "tipodepessoaidentificaseoclienteepessoajuridicafisica").contains(n)) {
            return "personType";
        }
        return "";
    }

    static String normal(String name) {
        return Synthetic.normalized(name).replaceAll("[^a-z0-9]", "").replaceFirst("[0-9]+$", "");
    }

    static boolean editable(String name) {
        String n = normal(name);
        return !n.contains("filler") && !n.equals("fill") && !n.startsWith("ignor") && !n.contains("tiporegistro")
                && !n.contains("tipoderegistro") && !n.contains("quantidadederegistro") && !n.contains("sequencial")
                && !n.contains("susep") && !n.equals("codigoseguradora") && !n.equals("codigodaseguradora");
    }

    static String movementLabel(String movement) {
        return switch (movement) {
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
