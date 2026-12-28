package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;

import java.nio.charset.Charset;
import java.util.Base64;
import java.util.Locale;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HdiBatchRegressionTest {

    private static final String LAYOUT = "ACHDI-TProcessamentoTipado6572PropostasRecusadas";
    private static final String CPF = "52998224725";
    private static final Charset ENCODING = Charset.forName("windows-1252");

    private record Field(int start, int end) {
        int width() {
            return end - start;
        }
    }

    private Field documentField(Catalog catalog, String code) {
        for (var record : catalog.layout(LAYOUT).path("registros")) {
            if (!code.equals(record.path("codigo").asText())) {
                continue;
            }
            for (var field : record.path("campos")) {
                String name = field.path("nome").asText().toLowerCase(Locale.ROOT);
                int start = field.path("inicio").asInt() - 1;
                int end = field.path("fim").asInt();
                if ((name.contains("cpf") || name.contains("cgc") || name.contains("cnpj"))
                        && end - start >= CPF.length() && end - start <= 14) {
                    return new Field(start, end);
                }
            }
        }
        throw new AssertionError("Campo de documento ausente em " + code);
    }

    private String withDocument(String line, Field field) {
        String value = "0".repeat(field.width() - CPF.length()) + CPF;
        return line.substring(0, field.start()) + value + line.substring(field.end());
    }

    private String row(String code, int width) {
        return code + " ".repeat(width - code.length());
    }

    private boolean validCpf(String value) {
        if (!value.matches("[0-9]{11}") || value.chars().distinct().count() < 2) {
            return false;
        }
        for (int length = 9; length <= 10; length++) {
            int sum = 0;
            for (int i = 0; i < length; i++) {
                sum += (value.charAt(i) - '0') * (length + 1 - i);
            }
            int remainder = sum % 11;
            int digit = remainder < 2 ? 0 : 11 - remainder;
            if (value.charAt(length) - '0' != digit) {
                return false;
            }
        }
        return true;
    }

    @Test
    void repeatedCpfIsConsistentAndOnlyDocumentColumnsChange() {
        Catalog catalog = new Catalog();
        FileSanitization service = new FileSanitization(catalog);
        Field cl = documentField(catalog, "CL");
        Field ce = documentField(catalog, "CE");
        String header = "HE" + " ".repeat(8) + "0000006572" + " ".repeat(47);
        String client = withDocument(row("CL", 728), cl);

        for (int width : List.of(545, 546)) {
            String proposal = withDocument("CE06572" + " ".repeat(width - 7), ce);
            for (boolean finalTerminator : List.of(false, true)) {
                String source = String.join("\r\n", header, client, proposal, row("C3", 104),
                        row("IE", 244), row("ME", 99), row("TR", 24)) + (finalTerminator ? "\r\n" : "");
                var request = new FileSanitization.Request("lote.txt",
                        Base64.getEncoder().encodeToString(source.getBytes(ENCODING)), null, LAYOUT);
                var file = service.sanitize(request).files().get(0);
                String output = new String(Base64.getDecoder().decode(file.contentBase64()), ENCODING);
                String[] lines = output.split("\r\n", -1);
                String clientDocument = lines[1].substring(cl.start(), cl.end());
                String proposalDocument = lines[2].substring(ce.start(), ce.end());
                String newCpf = clientDocument.substring(clientDocument.length() - 11);
                assertTrue(validCpf(newCpf));
                assertNotEquals(CPF, newCpf);
                assertEquals("0".repeat(cl.width() - 11) + newCpf, clientDocument);
                assertEquals("0".repeat(ce.width() - 11) + newCpf, proposalDocument);

                // Both document columns contain the same CPF. All other bytes must remain literal.
                String expected = source.replace(CPF, newCpf);
                assertArrayEquals(expected.getBytes(ENCODING), Base64.getDecoder().decode(file.contentBase64()));
                assertEquals(finalTerminator, output.endsWith("\r\n"));
            }
        }
    }
}
