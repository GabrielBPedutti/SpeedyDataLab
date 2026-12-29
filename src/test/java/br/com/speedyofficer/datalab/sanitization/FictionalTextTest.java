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
        var arquivo = new Sanitizer.Input("XML", null, null, "UTF-8",
                Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8)));
        var resultado = new Sanitizer(new Catalog()).sanitize(new Sanitizer.Request(List.of(arquivo, arquivo), null));
        assertEquals(resultado.files().get(0).contentBase64(), resultado.files().get(1).contentBase64());
        String alterado = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        String[] partes = alterado.split("<NomeContato>")[1].split("</NomeContato>")[0].split(" ");
        assertEquals(3, partes.length);
        assertEquals("Teste", partes[1]);
        assertTrue(alterado.contains("<EmailContato>" + (partes[0] + "." + partes[2]).toLowerCase(Locale.ROOT)));
        assertTrue(alterado.contains("@teste.invalid</EmailContato>"));
    }

    @Test
    void compactNamesAndEmailsRespectLimits() {
        for (int limite = 1; limite < 50; limite++) {
            String nome = FictionalText.substituirValor("NAME", "Nome", "NOME FICTICIO", limite, 17, 22);
            assertTrue(nome.length() <= limite);
            assertEquals(nome.toUpperCase(Locale.ROOT), nome);
            if (limite >= 8) {
                String email = FictionalText.substituirValor("EMAIL", "Email", "teste@exemplo.invalid", limite, 17, 22);
                assertTrue(email.length() <= limite);
                assertTrue(email.endsWith("@teste.invalid") || email.endsWith("@t.test"));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> FictionalText.substituirValor("EMAIL", "Email", "x", 7,
                17, 22));
    }

    @Test
    void generatedAddressesUseReadableWords() {
        assertTrue(FictionalText.substituirValor("ADDRESS", "Logradouro", "Exemplo", 60, 22,
                44).matches("(Rua|Avenida) .*"));
        assertTrue(FictionalText.substituirValor("ADDRESS", "Complemento", "Exemplo", 25, 22, 44).startsWith("Apto "));
    }
}
