package br.com.speedyofficer.datalab.cli;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.junit.jupiter.api.Assertions.*;

class CliRegressionTest {

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void catalogCommandPrintsTheCompleteInventoryAsJson() throws Exception {
        var saida = new ByteArrayOutputStream();
        PrintStream anterior = System.out;

        try (var captura = new PrintStream(saida, true, StandardCharsets.UTF_8)) {
            System.setOut(captura);
            Cli.main(new String[] { "catalog" });
        } finally {
            System.setOut(anterior);
        }

        var inventario = Catalog.JSON.readTree(saida.toByteArray());
        assertTrue(inventario.path("products").isArray());
        assertFalse(inventario.path("products").isEmpty());
        assertEquals(new Catalog().inventory(), inventario);
    }

    @Test
    void rejectsUnknownCommands() {
        var erro = assertThrows(IllegalArgumentException.class, () -> Cli.main(new String[] { "unknown" }));
        assertEquals("Comando desconhecido", erro.getMessage());
    }
}
