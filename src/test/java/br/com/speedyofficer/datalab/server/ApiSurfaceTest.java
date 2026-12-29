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
        for (Class<?> type : Set.of(FileSanitization.Inspection.class, ZipSanitizer.Entry.class)) {
            assertEquals(String.class, type.getMethod("encoding").getReturnType());
            assertEquals(String.class, type.getMethod("diagnostic").getReturnType());
        }
    }

    @Test
    void preservesPublicRoutes() {
        Set<String> routes = new TreeSet<>();
        var database = mock(JdbcTemplate.class);
        try (var context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(WebMvcConfigurationSupport.class);
            context.scan(CatalogController.class.getPackageName(), ExecutionHistory.class.getPackageName());
            context.addBeanFactoryPostProcessor(factory -> {
                factory.registerSingleton("catalog", new Catalog());
                factory.registerSingleton("store", mock(BundleStore.class));
                factory.registerSingleton("runner", mock(ExecutionEngine.class));
                factory.registerSingleton("campaigns", mock(CampaignEngine.class));
                factory.registerSingleton("jdbcTemplate", database);
            });
            context.refresh();

            assertNotNull(context.getBean(ApiExceptionHandler.class));
            var mapping = context.getBean(RequestMappingHandlerMapping.class);
            mapping.getHandlerMethods().forEach((route, handler) -> {
                var methods = route.getMethodsCondition().getMethods();
                assertEquals(1, methods.size(), handler.toString());
                for (String path : route.getPatternValues()) {
                    String key = methods.iterator().next() + " " + path;
                    assertTrue(routes.add(key), "Rota duplicada: " + key);
                }
            });
        }
        verifyNoInteractions(database);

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
                "GET /api/history"), routes);
    }
}
