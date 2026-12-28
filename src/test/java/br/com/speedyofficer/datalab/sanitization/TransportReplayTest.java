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
        for (String authority : List.of("wshomolog.hdi.com.br", "ws.hdi.com.br", "api-sandbox.hdi.com.br",
                "api.hdi.com.br")) {
            String input = " https://" + authority + ":8443/ws/Port?operacao=cotacao&formato=json#soap\r\n";
            String sanitized = TransportUrl.sanitize(input);
            assertEquals(sanitized, TransportUrl.sanitize(sanitized));
        }
        assertEquals("https://WsHdi/Port", TransportUrl.sanitize("https://WsHdi/Port"));
    }

    @Test
    void approvedAchdiHostsRemainByteIdentical() {
        for (String host : List.of("ac2019", "testador.multitabelas.com.br")) {
            String input = " https://" + host + ":8443/ws/Port?operacao=cotacao\r\n";
            assertEquals(input, TransportUrl.sanitize(input));
            assertEquals(input, TransportUrl.sanitize(TransportUrl.sanitize(input)));
        }
    }

    @Test
    void aliasesStillRequireSafeComponents() {
        for (String input : List.of("https://wshdi/path?token=secret", "https://apihdi/path#secret",
                "https://user:pass@wshdi/path", "https://wshdi.other.test/path")) {
            assertThrows(IllegalArgumentException.class, () -> TransportUrl.sanitize(input));
        }
    }

    @Test
    void sanitizedZipCanBeInputAgainWithoutChangingTransportBytes() throws Exception {
        var fixture = new ZipFixture();
        String original = fixture.zip(
                Map.of("url.xml", "https://api.hdi.com.br/Port?operacao=cotacao\r\n".getBytes(StandardCharsets.UTF_8)));
        fixture.tool.inspect(new ZipSanitizer.InspectRequest(original));
        var first = fixture.tool.sanitize(new ZipSanitizer.Request(original, null, null, null, true));
        fixture.tool.inspect(new ZipSanitizer.InspectRequest(first.contentBase64()));
        var second = fixture.tool.sanitize(new ZipSanitizer.Request(first.contentBase64(), null, null, null, true));
        var before = fixture.unzip(first.contentBase64());
        var after = fixture.unzip(second.contentBase64());
        assertEquals(before.keySet(), after.keySet());
        assertArrayEquals(before.get("url.xml"), after.get("url.xml"));
        assertFalse(second.partial());
    }
}
