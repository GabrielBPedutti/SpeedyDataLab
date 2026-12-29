package br.com.speedyofficer.datalab.scenario;

import java.util.Locale;
import java.util.regex.Pattern;

import static br.com.speedyofficer.datalab.scenario.ScenarioErrors.erroDeValidacao;

final class ScenarioNames {

    private ScenarioNames() {
    }

    static Integer obterOrdemNoNome(String nome) {
        String caminho = nome == null ? "" : nome.replace('\\', '/');
        var marcador = Pattern.compile("(?i)(?:^|[/ _-])passo[ _-]*(\\d+)(?=$|[/ _.-])").matcher(caminho);
        Integer declarado = null;

        while (marcador.find()) {
            int numero = Integer.parseInt(marcador.group(1));
            if (declarado != null && declarado != numero) {
                throw erroDeValidacao("Marcadores de passo contraditorios");
            }
            declarado = numero;
        }
        if (declarado != null) {
            return declarado;
        }

        String folha = caminho.substring(caminho.lastIndexOf('/') + 1);
        var legado = Pattern.compile("^(\\d+)-(?:emissao|cotacao|crivo|vistoria)\\.").matcher(folha);
        if (legado.find()) {
            return Integer.valueOf(legado.group(1));
        }

        var sufixo = Pattern.compile(
                "^(?:Envio_Emissao_Proposta_Std_Auto_\\d+|hdi2std_(?:DOC|COBR_P2|COMISS_C4|DEV)_\\d+)_(\\d{2})\\.txt$",
                Pattern.CASE_INSENSITIVE).matcher(folha);
        return sufixo.find() ? Integer.valueOf(sufixo.group(1)) : null;
    }

    static String identificarMovimentoPeloNome(String nome) {
        String nomeEmMaiusculas = nome == null ? "" : nome.toUpperCase(Locale.ROOT);
        return nomeEmMaiusculas.contains("COBR_P2") ? "PARCELA"
                : nomeEmMaiusculas.contains("COMISS_C4") ? "COMISSAO" : nomeEmMaiusculas.contains("_DEV_")
                    ? "RECUSA" : null;
    }
}
