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
            String changed = TextShape.replace(original, 1589);
            assertNotEquals(original, changed);
            assertEquals(original.length(), changed.length());
            for (int i = 0; i < original.length(); i++) {
                char a = original.charAt(i), b = changed.charAt(i);
                if (a > 127 || !Character.isLetterOrDigit(a)) {
                    assertEquals(a, b);
                } else {
                    assertEquals(Character.isUpperCase(a), Character.isUpperCase(b));
                    assertEquals(Character.isDigit(a), Character.isDigit(b));
                }
            }
            for (String encoding : List.of("UTF-8", "windows-1252")) {
                var charset = Charset.forName(encoding);
                if (charset.newEncoder().canEncode(original)) {
                    assertEquals(original.getBytes(charset).length, changed.getBytes(charset).length);
                }
            }
        }
    }

    @Test
    void cityNamesAreReplacedButTheirCodesRemainOperational() throws Exception {
        assertEquals("ADDRESS", FieldPolicies.policy("municipioCorrespondencia"));
        assertEquals("ADDRESS", FieldPolicies.policy("PROPOSTA_CIDADE"));
        assertEquals("PRESERVE", FieldPolicies.policy("codigoMunicipio"));
        assertFalse(FieldPolicies.cityName("CodCidade"));
        String xml = "<dados><NomeContato>Célia</NomeContato><municipioCorrespondencia>São José</municipioCorrespondencia><EmailContato>ana.silva@teste.com.br</EmailContato></dados>";
        var input = new Sanitizer.Input("XML", null, null, "windows-1252",
                Base64.getEncoder().encodeToString(xml.getBytes(Charset.forName("windows-1252"))));
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(input, input), null));
        byte[] first = Base64.getDecoder().decode(result.files().get(0).contentBase64());
        assertArrayEquals(first, Base64.getDecoder().decode(result.files().get(1).contentBase64()));
        String changed = new String(first, Charset.forName("windows-1252"));
        assertFalse(changed.contains("Célia"));
        assertFalse(changed.contains("São José"));
        assertTrue(changed.contains(" Teste "));
        assertTrue(changed.contains("@teste.invalid"));
    }
}
