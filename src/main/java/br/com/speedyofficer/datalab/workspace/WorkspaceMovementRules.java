package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.RenewalDetails;

import java.util.*;

/** Movement codes read by the active Delphi processing branches, not a Cartesian product. */
final class WorkspaceMovementRules {

    private WorkspaceMovementRules() {
    }

    static String obterValor(Map<String, String> campos, String... chaves) {
        for (String chave : chaves) {
            for (var itemDoMapa : campos.entrySet()) {
                if (WorkspaceFieldPresentation.normalizarNomeDoCampo(itemDoMapa.getKey()).equals(chave)
                        && itemDoMapa.getValue() != null
                        && !itemDoMapa.getValue().isBlank()) {
                    return itemDoMapa.getValue();
                }
            }
        }

        for (String chave : chaves) {
            for (var itemDoMapa : campos.entrySet()) {
                if (WorkspaceFieldPresentation.normalizarNomeDoCampo(itemDoMapa.getKey()).startsWith(chave)
                        && itemDoMapa.getValue() != null
                        && !itemDoMapa.getValue().isBlank()) {
                    return itemDoMapa.getValue();
                }
            }
        }

        return "";
    }

    static String identificarMovimentoBatch(String produto, String layout, String registro, Map<String, String> campos) {
        if (RenewalDetails.supports(layout) || RenewalDetails.automatic(layout)) {
            return "RENOVACAO";
        }
        if (layout.endsWith("RenovacaoAutomatica")) {
            return "ARQUIVO";
        }
        if (layout.endsWith("-TProcesso") || layout.equals("santander-emissao-propostas")) {
            return "EMISSAO";
        }
        if (layout.endsWith("PropostasRecusadas") || layout.equals("hdi-recusa-propostas-1589")) {
            return "RECUSA";
        }
        if (layout.endsWith("ParcelaComissao")) {
            return registro.equals("05") ? "COMISSAO" : registro.equals("15") ? "PARCELA" : "ARQUIVO";
        }
        if (layout.endsWith("Parcela") || layout.equals("hdi-baixa-parcelas-1589")) {
            return "PARCELA";
        }
        if (layout.endsWith("Comissao") || layout.equals("hdi-comissao-1589")) {
            return "COMISSAO";
        }

        String codigo = obterValor(campos, produto.equals("ACAllianz") ? "codigooperacaoorigem" : "codigodotipodecontrato",
                "tipocontrato").trim().replaceFirst("^0+(?!$)", "");
        if (produto.equals("ACAllianz")) {
            return switch (codigo) {
                case "1" -> "EMISSAO";
                case "9", "10", "11" -> "ENDOSSO";
                case "12" -> "CANCELAMENTO";
                case "15" -> "RENOVACAO";
                default -> "ARQUIVO";
            };
        }

        return switch (codigo) {
            case "1" -> "EMISSAO";
            case "2" -> "RENOVACAO";
            case "3", "6" -> "ENDOSSO";
            case "5" -> "CANCELAMENTO";
            default -> "ARQUIVO";
        };
    }
}
