package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.TaxDocument;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ObservationPolicyTest {

    final Catalog catalog = new Catalog();
    final Sanitizer tool = new Sanitizer(catalog);

    Sanitizer.Input input(String format, String contract, String layout, String text) {
        return new Sanitizer.Input(format, contract, layout, "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    }

    String output(Sanitizer.Output file) {
        return new String(Base64.getDecoder().decode(file.contentBase64()), StandardCharsets.UTF_8);
    }

    String line() {
        char[] chars = new char[300];
        Arrays.fill(chars, ' ');
        "10".getChars(0, 2, chars, 0);
        "000123456789".getChars(0, 12, chars, 2);
        "1".getChars(0, 1, chars, 14);
        "000052998224725".getChars(0, 15, chars, 15);
        "Pessoa Original".getChars(0, 15, chars, 30);
        "Rua Original".getChars(0, 12, chars, 70);
        return new String(chars);
    }

    String observation(String line) {
        return "Erro ao ler seção \"10\". Mensagem: CPF/CNPJ do segurado nao informado.. Conteudo Linha: \"" + line
                + "\"";
    }

    @Test
    void embeddedLineEqualsSanitizedBatchAndKeepsReferenceAndWidth() {
        String original = line();
        var result = tool.sanitize(new Sanitizer.Request(
                List.of(input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas", observation(original)),
                        input("BATCH", null, "santander-emissao-propostas", original + "\r\n")),
                null));
        String text = output(result.files().get(0)), batch = output(result.files().get(1));
        assertTrue(
                text.endsWith("\"" + batch.stripTrailing() + " ".repeat(300 - batch.stripTrailing().length()) + "\""));
        var embedded = ObservationPolicy.embedded(text);
        assertEquals(batch.substring(0, 300), embedded.line());
        assertEquals(300, embedded.line().length());
        assertEquals("000123456789", embedded.line().substring(2, 14));
        assertFalse(text.contains("Pessoa Original"));
        assertFalse(text.contains("52998224725"));
        assertTrue(TaxDocument.validCpf(embedded.line().substring(15, 30).trim().substring(4)));
        assertTrue(text.startsWith("Erro ao ler seção"));
    }

    @Test
    void missingLayoutWrongWidthAndConflictingRecordAreBlocked() {
        for (var in : List.of(input("TEXT", ObservationPolicy.CONTRACT, null, observation(line())),
                input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas",
                        observation(line().substring(1))),
                input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas",
                        observation("11" + line().substring(2))),
                input("TEXT", ObservationPolicy.CONTRACT, "ACSA-TProcesso", observation(line())))) {
            assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(List.of(in), null)));
        }
    }

    @Test
    void unstructuredRecordIsBlocked() {
        String text = "Erro ao ler seção \"13\". Mensagem: falha. Conteudo Linha: \"13" + " ".repeat(312) + "\"";
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas", text)),
                        null)));
    }

    @Test
    void knownTechnicalObservationIsPreservedAndUnknownIsRemoved() {
        String diagnostic = "Falha gerando endosso na base MCS. E: Invalid column name 'COD_CLIENTE'. Passo: 40. (Houve um erro na atualização da Proposta. Passo: 765.)";
        var result = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, diagnostic)), null));
        assertEquals(diagnostic, output(result.files().get(0)));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(input("TEXT", ObservationPolicy.CONTRACT, null, "Proposta Transmitida senha=segredo")),
                        null)));
    }

    @Test
    void validationValueUsesSameReplacementAsJsonAndReportsOriginalLength() throws Exception {
        String name = "Pessoa Original Com Nome Longo Sintetico Para Teste";
        String message = "O valor " + name
                + " enviado no campo Nome ou razão social excede a quantidade máxima (40) permitida de caracteres";
        var result = tool
                .sanitize(new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, message),
                        input("JSON", "CotacaoRequest", null, "{\"NomeSegurado\":\"" + name + "\"}")), null));
        assertFalse(output(result.files().get(0)).contains(name));
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("ORIGINAL_VALUE_LENGTH_" + name.length())));
        assertTrue(output(result.files().get(0))
                .contains(Catalog.JSON.readTree(output(result.files().get(1))).path("NomeSegurado").asText()));
    }

    @Test
    void invalidOversizedCpfIsRemovedInsteadOfRandomDigits() {
        String message = "O valor 5299822472552998224725 enviado no campo Número do CPF ou CGC excede a quantidade máxima (15) permitida de caracteres";
        var result = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, message)), null));
        assertTrue(output(result.files().get(0)).contains("[documento invalido removido]"));
        assertFalse(output(result.files().get(0)).contains("52998224725"));
    }

    @Test
    void realJavaEnvelopeSanitizesMultipleFieldsAndDropsExceptionCauses() {
        String message = "Um ou mais campos tem valores inválidos ou diferentes da regra estabelecida. Mensagem interna: . O valor Nome Original Muito Comprido Para Teste Sintetico enviado no campo Nome ou razão social excede a quantidade máxima (40) permitida de caracteres. O valor email-original@example.invalid enviado no campo E-mail pessoal excede a quantidade máxima (70) permitida de caracteres, por: br.com.speedyofficer.libs.exception.ValidacaoEntradaException";
        var result = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, message)), null));
        String text = output(result.files().get(0));
        assertFalse(text.contains("Nome Original"));
        assertFalse(text.contains("email-original"));
        assertTrue(text.endsWith(", por: br.com.speedyofficer.libs.exception.ValidacaoEntradaException"));
        assertEquals(message.length(), text.length());
        assertEquals(2,
                result.report()
                        .stream()
                        .filter(c -> c.reason().equals("OBSERVATION_VALIDATION_VALUE_SANITIZED"))
                        .count());
    }
}
