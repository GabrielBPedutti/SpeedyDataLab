package br.com.speedyofficer.datalab.payload;

import java.util.*;

public final class CoBrokerFields {

    private CoBrokerFields() {
    }

    public static final Set<String> NAMES = Set.of("CNPJCorretorDemais28", "CNPJCorretorSantander28",
            "codCorretorSusepDemais28", "codCorretorSusepSantander28", "percentualComissao28",
            "percentualComissaoDemais28", "percentualComissaoSantander28", "indicadorCorretorPrincipal28",
            "tipoCorretor28");

    /** Reconhece somente as chaves XML de personalização de corretoras. */
    public static boolean key(String key) {
        return key.startsWith("xml.") && NAMES.contains(key.substring(4));
    }
}
