package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class AddressReplayTest {

    @Test
    void syntheticAddressesCanBeSanitizedAgain() throws Exception {
        var fixture = new LiteralSanitizerTest();
        String original = "{\"Documento\":{\"Cliente\":{\"Bairro\":\"Original\",\"Complemento\":\"Original\",\"Endereco\":\"Original\"}}}";
        var first = fixture.sanitize(original, "JSON", "SA-HDI-PropostaRequest", "UTF-8");
        String firstText = new String(fixture.bytes(first), StandardCharsets.UTF_8);
        var second = fixture.sanitize(firstText, "JSON", "SA-HDI-PropostaRequest", "UTF-8");
        var firstCliente = Catalog.JSON.readTree(firstText).path("Documento").path("Cliente");
        var secondCliente = Catalog.JSON.readTree(fixture.bytes(second)).path("Documento").path("Cliente");
        for (String field : new String[] { "Bairro", "Complemento", "Endereco" }) {
            assertNotEquals("Original", firstCliente.path(field).asText());
            assertNotEquals(firstCliente.path(field).asText(), secondCliente.path(field).asText());
        }
        assertNotEquals(firstText, new String(fixture.bytes(second), StandardCharsets.UTF_8));
    }
}
