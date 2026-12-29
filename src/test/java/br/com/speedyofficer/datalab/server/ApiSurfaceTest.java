package br.com.speedyofficer.datalab.server;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.execution.CampaignEngine;
import br.com.speedyofficer.datalab.execution.ExecutionEngine;
import br.com.speedyofficer.datalab.files.FileSanitization;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.storage.ExecutionHistory;

import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurationSupport;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiSurfaceTest {

    @Test
    void fileAndZipInspectionsExposeEncodingAndDiagnostic() throws Exception {
        for (Class<?> tipo : Set.of(FileSanitization.Inspection.class, ZipSanitizer.Entry.class)) {
            assertEquals(String.class, tipo.getMethod("encoding").getReturnType());
            assertEquals(String.class, tipo.getMethod("diagnostic").getReturnType());
        }
    }

    @Test
    void preservesPublicRoutes() {
        Set<String> rotas = new TreeSet<>();
        var bancoDeDados = mock(JdbcTemplate.class);

        try (var contexto = new AnnotationConfigWebApplicationContext()) {
            contexto.setServletContext(new MockServletContext());
            contexto.register(WebMvcConfigurationSupport.class);
            contexto.scan(CatalogController.class.getPackageName(), ExecutionHistory.class.getPackageName());
            contexto.addBeanFactoryPostProcessor(fabrica -> {
                fabrica.registerSingleton("catalog", new Catalog());
                fabrica.registerSingleton("store", mock(BundleStore.class));
                fabrica.registerSingleton("runner", mock(ExecutionEngine.class));
                fabrica.registerSingleton("campaigns", mock(CampaignEngine.class));
                fabrica.registerSingleton("jdbcTemplate", bancoDeDados);
            });
            contexto.refresh();

            assertNotNull(contexto.getBean(ApiExceptionHandler.class));
            var mapeamento = contexto.getBean(RequestMappingHandlerMapping.class);
            mapeamento.getHandlerMethods().forEach((rota, manipulador) -> {
                var metodos = rota.getMethodsCondition().getMethods();
                assertEquals(1, metodos.size(), manipulador.toString());

                for (String caminho : rota.getPatternValues()) {
                    String chave = metodos.iterator().next() + " " + caminho;
                    assertTrue(rotas.add(chave), "Rota duplicada: " + chave);
                }
            });
        }
        verifyNoInteractions(bancoDeDados);

        assertEquals(Set.of(
                "GET /api/catalog",
                "GET /api/environments",
                "GET /api/generation/fields",
                "POST /api/generation/import",
                "POST /api/generation/import-scenario",
                "POST /api/generation/workspace",
                "POST /api/generation/workspace/zip-review",
                "POST /api/generation/workspace/export",
                "POST /api/generation/workspace/context",
                "POST /api/generation/import-scenario/inspect",
                "GET /api/sanitize/catalog",
                "POST /api/sanitize",
                "POST /api/sanitize/file/inspect",
                "POST /api/sanitize/file",
                "POST /api/sanitize/zip/inspect",
                "POST /api/sanitize/zip",
                "POST /api/generate",
                "GET /api/bundles/{id}",
                "GET /api/bundles/{id}/export",
                "POST /api/validate",
                "POST /api/run",
                "POST /api/campaigns",
                "GET /api/campaigns/{id}",
                "POST /api/campaigns/{id}/cancel",
                "POST /api/bundles/{id}/reduce",
                "GET /api/history"), rotas);
    }
}
