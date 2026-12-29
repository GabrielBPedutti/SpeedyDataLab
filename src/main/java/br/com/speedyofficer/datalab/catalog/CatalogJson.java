package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Compartilha a configuração de leitura dos contratos e layouts do catálogo. */
final class CatalogJson {

    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private CatalogJson() {
    }
}
