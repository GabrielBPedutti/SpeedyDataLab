package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FillerSanitizerTest {

    @Test
    void preservesUnknownFillerLiterallyAndReportsItsPresence() {
        String prefixo = "43" + "000123456789";
        String preenchimento = "TESTE 2026-10-08 dado desconhecido";
        String linha = prefixo + preenchimento + " ".repeat(286 - preenchimento.length()) + "\r\n";
        var resultado = sanitizar(linha);
        assertArrayEquals(linha.getBytes(Charset.forName("windows-1252")),
                Base64.getDecoder().decode(resultado.files().get(0).contentBase64()));
        assertTrue(resultado.files().get(0).edits().isEmpty());
        assertTrue(resultado.report().stream().anyMatch(alteracao ->
                alteracao.reason().equals("NONEMPTY_FILLER_PRESERVED")));
        assertTrue(resultado.warnings().stream().anyMatch(aviso -> aviso.contains("filler")));
    }

    @Test
    void zeroNulAndWhitespacePaddingAreRetainedWithoutUnknownContentWarning() {
        String linha = "43" + "000123456789" + "\0".repeat(80) + "0".repeat(100) + " ".repeat(106) + "\r\n";
        var resultado = sanitizar(linha);
        assertEquals(linha, new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                Charset.forName("windows-1252")));
        assertFalse(resultado.warnings().stream().anyMatch(aviso -> aviso.contains("filler")));
    }

    private Sanitizer.Result sanitizar(String linha) {
        return new Sanitizer(new Catalog())
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input("BATCH", null, "santander-emissao-propostas",
                                        "windows-1252",
                                        Base64.getEncoder()
                                                .encodeToString(linha.getBytes(Charset.forName("windows-1252"))))),
                                null));
    }
}
