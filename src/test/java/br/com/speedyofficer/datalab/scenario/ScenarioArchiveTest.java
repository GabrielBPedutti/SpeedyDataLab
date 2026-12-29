package br.com.speedyofficer.datalab.scenario;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioArchiveTest {

    String archive(Map<String, String> entradas) throws Exception {
        var bytesDeSaida = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytesDeSaida)) {
            for (var itemDoMapa : entradas.entrySet()) {
                zip.putNextEntry(new ZipEntry(itemDoMapa.getKey()));
                zip.write(itemDoMapa.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }

        return Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray());
    }

    @Test
    void inventoriesSupportingFilesWithoutLoadingOrExcludingThem() throws Exception {
        var resultado = new ScenarioArchive(new Catalog())
                .inspect(new ScenarioArchive.Request(archive(Map.of("Passo 01/AC_idacorretora.xml", "<xmlEntrada/>",
                        "notas.txt", "anotacao privada", "arquivo.zip", "PK"))));
        assertEquals(3, resultado.entries().size());
        assertFalse(resultado.manifest());
        assertEquals(1, resultado.entries().stream().filter(ScenarioArchive.Entry::suggested).count());
        assertTrue(resultado.entries().stream().filter(entrada -> entrada.path().equals("notas.txt"))
                .allMatch(entrada -> !entrada.suggested()));
    }

    @Test
    void selectionRequiresExplicitExclusionAndRejectsUnknownIndexes() throws Exception {
        String zip = archive(Map.of("notas.txt", "anotacao privada"));
        var importador = new ScenarioImport(new Catalog());
        assertThrows(IllegalArgumentException.class,
                () -> importador.load(new ScenarioImport.Request(null, zip, "SA", 1L, null, List.of(1), false)));
        assertThrows(IllegalArgumentException.class,
                () -> importador.load(new ScenarioImport.Request(null, zip, "SA", 1L, null, List.of(2), true)));
    }
}
