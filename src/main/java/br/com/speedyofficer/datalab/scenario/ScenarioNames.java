package br.com.speedyofficer.datalab.scenario;

import java.util.Locale;
import java.util.regex.Pattern;

import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.error;

final class ScenarioNames {

    private ScenarioNames() {
    }

    static Integer ordinal(String name) {
        String path = name == null ? "" : name.replace('\\', '/');
        var marker = Pattern.compile("(?i)(?:^|[/ _-])passo[ _-]*(\\d+)(?=$|[/ _.-])").matcher(path);
        Integer declared = null;
        while (marker.find()) {
            int number = Integer.parseInt(marker.group(1));
            if (declared != null && declared != number) {
                throw error("Marcadores de passo contraditorios");
            }
            declared = number;
        }
        if (declared != null) {
            return declared;
        }
        String leaf = path.substring(path.lastIndexOf('/') + 1);
        var legacy = Pattern.compile("^(\\d+)-(?:emissao|cotacao|crivo|vistoria)\\.").matcher(leaf);
        if (legacy.find()) {
            return Integer.valueOf(legacy.group(1));
        }
        var suffix = Pattern.compile(
                "^(?:Envio_Emissao_Proposta_Std_Auto_\\d+|hdi2std_(?:DOC|COBR_P2|COMISS_C4|DEV)_\\d+)_(\\d{2})\\.txt$",
                Pattern.CASE_INSENSITIVE).matcher(leaf);
        return suffix.find() ? Integer.valueOf(suffix.group(1)) : null;
    }

    static String filenameMovement(String name) {
        String n = name == null ? "" : name.toUpperCase(Locale.ROOT);
        return n.contains("COBR_P2") ? "PARCELA"
                : n.contains("COMISS_C4") ? "COMISSAO" : n.contains("_DEV_") ? "RECUSA" : null;
    }
}
