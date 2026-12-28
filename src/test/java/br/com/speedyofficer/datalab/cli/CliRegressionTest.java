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
        var output = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (var capture = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            Cli.main(new String[] { "catalog" });
        } finally {
            System.setOut(previous);
        }

        var inventory = Catalog.JSON.readTree(output.toByteArray());
        assertTrue(inventory.path("products").isArray());
        assertFalse(inventory.path("products").isEmpty());
        assertEquals(new Catalog().inventory(), inventory);
    }

    @Test
    void rejectsUnknownCommands() {
        var error = assertThrows(IllegalArgumentException.class, () -> Cli.main(new String[] { "unknown" }));
        assertEquals("Comando desconhecido", error.getMessage());
    }
}
