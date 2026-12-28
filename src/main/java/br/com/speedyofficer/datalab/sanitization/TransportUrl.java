package br.com.speedyofficer.datalab.sanitization;

import java.util.*;
import java.util.regex.*;

/** Transport authorities are configured by the product, never resolved or called here. */
final class TransportUrl {

    private static final Map<String, String> HOSTS = Map.of("wshomolog.hdi.com.br", "wshdi", "ws.hdi.com.br", "wshdi",
            "api-sandbox.hdi.com.br", "apihdi", "api.hdi.com.br", "apihdi", "ac2019", "ac2019",
            "testador.multitabelas.com.br", "testador.multitabelas.com.br");

    static Map<String, String> aliases() {
        return HOSTS;
    }

    static String sanitize(String original) {
        Matcher m = Pattern.compile("^(\\s*)(https?://)([^/\\s?#]+)([^\\s]*)(\\s*)$", Pattern.CASE_INSENSITIVE)
                .matcher(original);
        if (!m.matches()) {
            throw new IllegalArgumentException("URL de transporte exige contrato de autoridade");
        }
        String authority = m.group(3);
        if (authority.contains("@")) {
            throw new IllegalArgumentException("URL com credenciais exige politica propria");
        }
        Matcher host = Pattern.compile("^([^:]+)(:[0-9]{1,5})?$").matcher(authority);
        if (!host.matches()) {
            throw new IllegalArgumentException("Autoridade URL sem politica");
        }
        String hostname = host.group(1);
        String normalized = hostname.toLowerCase(Locale.ROOT);
        String alias = HOSTS.containsValue(normalized) ? hostname : HOSTS.get(normalized);
        if (alias == null) {
            throw new IllegalArgumentException(
                    "Domínio da URL sem regra de substituição. Confira o mapeamento de domínios antes de exportar.");
        }
        String suffix = m.group(4);
        int query = suffix.indexOf('?');
        if (query >= 0) {
            String q = suffix.substring(query + 1).split("#", 2)[0];
            if (!q.matches(
                    "(?i)(?:operacao|formato|servico)=[A-Za-z_-]+(?:&(?:operacao|formato|servico)=[A-Za-z_-]+)*")) {
                throw new IllegalArgumentException("Query URL sem politica; pode conter identificadores/tokens");
            }
        }
        int fragment = suffix.indexOf('#');
        if (fragment >= 0 && !suffix.substring(fragment + 1).matches("(?i)soap|rest|cotacao|proposta")) {
            throw new IllegalArgumentException("Fragmento URL sem politica");
        }
        return original.substring(0, m.start(3)) + alias + (host.group(2) == null ? "" : host.group(2))
                + original.substring(m.end(3));
    }
}
