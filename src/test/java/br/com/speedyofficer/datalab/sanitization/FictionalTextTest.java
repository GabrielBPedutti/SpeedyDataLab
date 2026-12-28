package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

class FictionalTextTest {

    @Test
    void sameIdentityAcrossEmailAndName() {
        String xml = "<dados><NomeContato>João Santos</NomeContato><EmailContato>joao.santos@example.invalid</EmailContato></dados>";
        var file = new Sanitizer.Input("XML", null, null, "UTF-8",
                Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8)));
        var result = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(file, file), null));
        assertEquals(result.files().get(0).contentBase64(), result.files().get(1).contentBase64());
        String changed = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        String[] parts = changed.split("<NomeContato>")[1].split("</NomeContato>")[0].split(" ");
        assertEquals(3, parts.length);
        assertEquals("Teste", parts[1]);
        assertTrue(changed.contains("<EmailContato>" + (parts[0] + "." + parts[2]).toLowerCase(Locale.ROOT)));
        assertTrue(changed.contains("@teste.invalid</EmailContato>"));
    }

    @Test
    void compactNamesAndEmailsRespectLimits() {
        for (int limit = 1; limit < 50; limit++) {
            String name = FictionalText.replace("NAME", "Nome", "NOME FICTICIO", limit, 17, 22);
            assertTrue(name.length() <= limit);
            assertEquals(name.toUpperCase(Locale.ROOT), name);
            if (limit >= 8) {
                String email = FictionalText.replace("EMAIL", "Email", "teste@exemplo.invalid", limit, 17, 22);
                assertTrue(email.length() <= limit);
                assertTrue(email.endsWith("@teste.invalid") || email.endsWith("@t.test"));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> FictionalText.replace("EMAIL", "Email", "x", 7, 17, 22));
    }

    @Test
    void generatedAddressesUseReadableWords() {
        assertTrue(FictionalText.replace("ADDRESS", "Logradouro", "Exemplo", 60, 22, 44).matches("(Rua|Avenida) .*"));
        assertTrue(FictionalText.replace("ADDRESS", "Complemento", "Exemplo", 25, 22, 44).startsWith("Apto "));
    }
}
