package br.com.speedyofficer.datalab.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;

final class CatalogJson {

    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private CatalogJson() {
    }
}
