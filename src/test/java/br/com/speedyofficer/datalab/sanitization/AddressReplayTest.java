package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class AddressReplayTest {

    @Test
    void syntheticAddressesCanBeSanitizedAgain() throws Exception {
        var dadosFicticios = new LiteralSanitizerTest();
        String original = "{\"Documento\":{\"Cliente\":{\"Bairro\":\"Original\",\"Complemento\":\"Original\",\"Endereco\":\"Original\"}}}";
        var primeiro = dadosFicticios.sanitize(original, "JSON", "SA-HDI-PropostaRequest", "UTF-8");
        String primeiroTexto = new String(dadosFicticios.bytes(primeiro), StandardCharsets.UTF_8);
        var segundo = dadosFicticios.sanitize(primeiroTexto, "JSON", "SA-HDI-PropostaRequest", "UTF-8");
        var primeiroCliente = Catalog.JSON.readTree(primeiroTexto).path("Documento").path("Cliente");
        var segundoCliente = Catalog.JSON.readTree(dadosFicticios.bytes(segundo)).path("Documento").path("Cliente");

        for (String campo : new String[] { "Bairro", "Complemento", "Endereco" }) {
            assertNotEquals("Original", primeiroCliente.path(campo).asText());
            assertNotEquals(primeiroCliente.path(campo).asText(), segundoCliente.path(campo).asText());
        }
        assertNotEquals(primeiroTexto, new String(dadosFicticios.bytes(segundo), StandardCharsets.UTF_8));
    }
}
