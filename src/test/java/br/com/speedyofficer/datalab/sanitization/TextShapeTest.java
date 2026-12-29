package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.TextShape;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TextShapeTest {

    @Test
    void preservesLengthAccentsCaseAndSeparators() {
        for (String original : List.of("Célia", "JOÃO DA SILVA", "São José-d'Ávila, 123", "A\u0301lvaro",
                "ana.silva+12@teste.com.br")) {
            String alterado = TextShape.replace(original, 1589);
            assertNotEquals(original, alterado);
            assertEquals(original.length(), alterado.length());

            for (int indice = 0; indice < original.length(); indice++) {
                char caractereOriginal = original.charAt(indice), caractereSubstituido = alterado.charAt(indice);
                if (caractereOriginal > 127 || !Character.isLetterOrDigit(caractereOriginal)) {
                    assertEquals(caractereOriginal, caractereSubstituido);
                } else {
                    assertEquals(Character.isUpperCase(caractereOriginal), Character.isUpperCase(caractereSubstituido));
                    assertEquals(Character.isDigit(caractereOriginal), Character.isDigit(caractereSubstituido));
                }
            }

            for (String codificacao : List.of("UTF-8", "windows-1252")) {
                var charsetDoTexto = Charset.forName(codificacao);
                if (charsetDoTexto.newEncoder().canEncode(original)) {
                    assertEquals(original.getBytes(charsetDoTexto).length, alterado.getBytes(charsetDoTexto).length);
                }
            }
        }
    }

    @Test
    void cityNamesAreReplacedButTheirCodesRemainOperational() throws Exception {
        assertEquals("ADDRESS", FieldPolicies.obterPolitica("municipioCorrespondencia"));
        assertEquals("ADDRESS", FieldPolicies.obterPolitica("PROPOSTA_CIDADE"));
        assertEquals("PRESERVE", FieldPolicies.obterPolitica("codigoMunicipio"));
        assertFalse(FieldPolicies.isNomeDeCidade("CodCidade"));
        String xml = "<dados><NomeContato>Célia</NomeContato><municipioCorrespondencia>São José</municipioCorrespondencia><EmailContato>ana.silva@teste.com.br</EmailContato></dados>";
        var entrada = new Sanitizer.Input("XML", null, null, "windows-1252",
                Base64.getEncoder().encodeToString(xml.getBytes(Charset.forName("windows-1252"))));
        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(entrada, entrada), null));
        byte[] primeiro = Base64.getDecoder().decode(resultado.files().get(0).contentBase64());
        assertArrayEquals(primeiro, Base64.getDecoder().decode(resultado.files().get(1).contentBase64()));
        String alterado = new String(primeiro, Charset.forName("windows-1252"));
        assertFalse(alterado.contains("Célia"));
        assertFalse(alterado.contains("São José"));
        assertTrue(alterado.contains(" Teste "));
        assertTrue(alterado.contains("@teste.invalid"));
    }
}
