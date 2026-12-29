package br.com.speedyofficer.datalab.sanitization;

import java.util.*;
import java.util.regex.*;

/** Transport authorities are configured by the product, never resolved or called here. */
final class TransportUrl {

    private static final Map<String, String> SERVIDORES_PERMITIDOS = Map.of("wshomolog.hdi.com.br", "wshdi",
            "ws.hdi.com.br", "wshdi",
            "api-sandbox.hdi.com.br", "apihdi", "api.hdi.com.br", "apihdi", "ac2019", "ac2019",
            "testador.multitabelas.com.br", "testador.multitabelas.com.br");

    static Map<String, String> obterNomesAlternativos() {
        return SERVIDORES_PERMITIDOS;
    }

    static String sanitizar(String original) {
        Matcher correspondencia = Pattern.compile("^(\\s*)(https?://)([^/\\s?#]+)([^\\s]*)(\\s*)$",
                Pattern.CASE_INSENSITIVE)
                .matcher(original);
        if (!correspondencia.matches()) {
            throw new IllegalArgumentException("URL de transporte exige contrato de autoridade");
        }

        String autoridade = correspondencia.group(3);
        if (autoridade.contains("@")) {
            throw new IllegalArgumentException("URL com credenciais exige politica propria");
        }

        Matcher host = Pattern.compile("^([^:]+)(:[0-9]{1,5})?$").matcher(autoridade);
        if (!host.matches()) {
            throw new IllegalArgumentException("Autoridade URL sem politica");
        }

        String nomeHost = host.group(1);
        String normalizado = nomeHost.toLowerCase(Locale.ROOT);
        String apelido = SERVIDORES_PERMITIDOS.containsValue(normalizado) ? nomeHost
                : SERVIDORES_PERMITIDOS.get(normalizado);
        if (apelido == null) {
            throw new IllegalArgumentException(
                    "Domínio da URL sem regra de substituição. Confira o mapeamento de domínios antes de exportar.");
        }

        String sufixo = correspondencia.group(4);
        int inicioConsulta = sufixo.indexOf('?');
        if (inicioConsulta >= 0) {
            String consulta = sufixo.substring(inicioConsulta + 1).split("#", 2)[0];
            if (!consulta.matches(
                    "(?i)(?:operacao|formato|servico)=[A-Za-z_-]+(?:&(?:operacao|formato|servico)=[A-Za-z_-]+)*")) {
                throw new IllegalArgumentException("Query URL sem politica; pode conter identificadores/tokens");
            }
        }

        int fragmento = sufixo.indexOf('#');
        if (fragmento >= 0 && !sufixo.substring(fragmento + 1).matches("(?i)soap|rest|cotacao|proposta")) {
            throw new IllegalArgumentException("Fragmento URL sem politica");
        }

        return original.substring(0, correspondencia.start(3)) + apelido + (host.group(2) == null ? "" : host.group(2))
                + original.substring(correspondencia.end(3));
    }
}
