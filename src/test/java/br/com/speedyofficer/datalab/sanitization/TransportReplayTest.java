package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TransportReplayTest {

    @Test
    void generatedAliasesRemainLiteralOnReplay() {
        for (String autoridade : List.of("wshomolog.hdi.com.br", "ws.hdi.com.br", "api-sandbox.hdi.com.br",
                "api.hdi.com.br")) {
            String entrada = " https://" + autoridade + ":8443/ws/Port?operacao=cotacao&formato=json#soap\r\n";
            String sanitizado = TransportUrl.sanitizar(entrada);
            assertEquals(sanitizado, TransportUrl.sanitizar(sanitizado));
        }
        assertEquals("https://WsHdi/Port", TransportUrl.sanitizar("https://WsHdi/Port"));
    }

    @Test
    void approvedAchdiHostsRemainByteIdentical() {
        for (String host : List.of("ac2019", "testador.multitabelas.com.br")) {
            String entrada = " https://" + host + ":8443/ws/Port?operacao=cotacao\r\n";
            assertEquals(entrada, TransportUrl.sanitizar(entrada));
            assertEquals(entrada, TransportUrl.sanitizar(TransportUrl.sanitizar(entrada)));
        }
    }

    @Test
    void aliasesStillRequireSafeComponents() {
        for (String entrada : List.of("https://wshdi/path?token=secret", "https://apihdi/path#secret",
                "https://user:pass@wshdi/path", "https://wshdi.other.test/path")) {
            assertThrows(IllegalArgumentException.class, () -> TransportUrl.sanitizar(entrada));
        }
    }

    @Test
    void sanitizedZipCanBeInputAgainWithoutChangingTransportBytes() throws Exception {
        var dadosFicticios = new ZipFixture();
        String original = dadosFicticios.zip(
                Map.of("url.xml", "https://api.hdi.com.br/Port?operacao=cotacao\r\n".getBytes(StandardCharsets.UTF_8)));
        dadosFicticios.tool.inspect(new ZipSanitizer.InspectRequest(original));
        var primeiro = dadosFicticios.tool.sanitize(new ZipSanitizer.Request(original, null, null, null, true));
        dadosFicticios.tool.inspect(new ZipSanitizer.InspectRequest(primeiro.contentBase64()));
        var segundo = dadosFicticios.tool.sanitize(new ZipSanitizer.Request(primeiro.contentBase64(), null, null,
                null, true));
        var antes = dadosFicticios.unzip(primeiro.contentBase64());
        var depois = dadosFicticios.unzip(segundo.contentBase64());
        assertEquals(antes.keySet(), depois.keySet());
        assertArrayEquals(antes.get("url.xml"), depois.get("url.xml"));
        assertFalse(segundo.partial());
    }
}
