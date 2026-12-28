package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FillerSanitizerTest {

    @Test
    void preservesUnknownFillerLiterallyAndReportsItsPresence() {
        String prefix = "43" + "000123456789";
        String filler = "TESTE 2026-10-08 dado desconhecido";
        String row = prefix + filler + " ".repeat(286 - filler.length()) + "\r\n";
        var result = sanitize(row);
        assertArrayEquals(row.getBytes(Charset.forName("windows-1252")),
                Base64.getDecoder().decode(result.files().get(0).contentBase64()));
        assertTrue(result.files().get(0).edits().isEmpty());
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("NONEMPTY_FILLER_PRESERVED")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("filler")));
    }

    @Test
    void zeroNulAndWhitespacePaddingAreRetainedWithoutUnknownContentWarning() {
        String row = "43" + "000123456789" + "\0".repeat(80) + "0".repeat(100) + " ".repeat(106) + "\r\n";
        var result = sanitize(row);
        assertEquals(row, new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                Charset.forName("windows-1252")));
        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("filler")));
    }

    private Sanitizer.Result sanitize(String row) {
        return new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("BATCH", null, "santander-emissao-propostas",
                                        "windows-1252",
                                        Base64.getEncoder()
                                                .encodeToString(row.getBytes(Charset.forName("windows-1252"))))),
                                null));
    }
}
