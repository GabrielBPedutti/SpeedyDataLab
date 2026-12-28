package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioArchiveTest {

    String archive(Map<String, String> entries) throws Exception {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    @Test
    void inventoriesSupportingFilesWithoutLoadingOrExcludingThem() throws Exception {
        var result = new ScenarioArchive(new Catalog())
                .inspect(new ScenarioArchive.Request(archive(Map.of("Passo 01/AC_idacorretora.xml", "<xmlEntrada/>",
                        "notas.txt", "anotacao privada", "arquivo.zip", "PK"))));
        assertEquals(3, result.entries().size());
        assertFalse(result.manifest());
        assertEquals(1, result.entries().stream().filter(ScenarioArchive.Entry::suggested).count());
        assertTrue(result.entries().stream().filter(e -> e.path().equals("notas.txt")).allMatch(e -> !e.suggested()));
    }

    @Test
    void selectionRequiresExplicitExclusionAndRejectsUnknownIndexes() throws Exception {
        String zip = archive(Map.of("notas.txt", "anotacao privada"));
        var importer = new ScenarioImport(new Catalog());
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(null, zip, "SA", 1L, null, List.of(1), false)));
        assertThrows(IllegalArgumentException.class,
                () -> importer.load(new ScenarioImport.Request(null, zip, "SA", 1L, null, List.of(2), true)));
    }
}
