package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.RenewalDetails;

import java.util.*;

/** Movement codes read by the active Delphi processing branches, not a Cartesian product. */
final class WorkspaceMovementRules {

    private WorkspaceMovementRules() {
    }

    static String value(Map<String, String> fields, String... keys) {
        for (String key : keys) {
            for (var e : fields.entrySet()) {
                if (WorkspaceFieldPresentation.normal(e.getKey()).equals(key) && e.getValue() != null
                        && !e.getValue().isBlank()) {
                    return e.getValue();
                }
            }
        }
        for (String key : keys) {
            for (var e : fields.entrySet()) {
                if (WorkspaceFieldPresentation.normal(e.getKey()).startsWith(key) && e.getValue() != null
                        && !e.getValue().isBlank()) {
                    return e.getValue();
                }
            }
        }
        return "";
    }

    static String batch(String product, String layout, String record, Map<String, String> fields) {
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
            return record.equals("05") ? "COMISSAO" : record.equals("15") ? "PARCELA" : "ARQUIVO";
        }
        if (layout.endsWith("Parcela") || layout.equals("hdi-baixa-parcelas-1589")) {
            return "PARCELA";
        }
        if (layout.endsWith("Comissao") || layout.equals("hdi-comissao-1589")) {
            return "COMISSAO";
        }
        String code = value(fields, product.equals("ACAllianz") ? "codigooperacaoorigem" : "codigodotipodecontrato",
                "tipocontrato").trim().replaceFirst("^0+(?!$)", "");
        if (product.equals("ACAllianz")) {
            return switch (code) {
                case "1" -> "EMISSAO";
                case "9", "10", "11" -> "ENDOSSO";
                case "12" -> "CANCELAMENTO";
                case "15" -> "RENOVACAO";
                default -> "ARQUIVO";
            };
        }
        return switch (code) {
            case "1" -> "EMISSAO";
            case "2" -> "RENOVACAO";
            case "3", "6" -> "ENDOSSO";
            case "5" -> "CANCELAMENTO";
            default -> "ARQUIVO";
        };
    }
}
