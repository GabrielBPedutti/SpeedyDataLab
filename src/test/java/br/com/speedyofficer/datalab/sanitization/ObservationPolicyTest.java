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

    Sanitizer.Input input(String formato, String contrato, String layout, String texto) {
        return new Sanitizer.Input(formato, contrato, layout, "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
    }

    String output(Sanitizer.Output arquivo) {
        return new String(Base64.getDecoder().decode(arquivo.contentBase64()), StandardCharsets.UTF_8);
    }

    String line() {
        char[] caracteres = new char[300];
        Arrays.fill(caracteres, ' ');
        "10".getChars(0, 2, caracteres, 0);
        "000123456789".getChars(0, 12, caracteres, 2);
        "1".getChars(0, 1, caracteres, 14);
        "000052998224725".getChars(0, 15, caracteres, 15);
        "Pessoa Original".getChars(0, 15, caracteres, 30);
        "Rua Original".getChars(0, 12, caracteres, 70);
        return new String(caracteres);
    }

    String observation(String linha) {
        return "Erro ao ler seção \"10\". Mensagem: CPF/CNPJ do segurado nao informado.. Conteudo Linha: \"" + linha
                + "\"";
    }

    @Test
    void embeddedLineEqualsSanitizedBatchAndKeepsReferenceAndWidth() {
        String original = line();
        var resultado = tool.sanitize(new Sanitizer.Request(
                List.of(input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas", observation(original)),
                        input("BATCH", null, "santander-emissao-propostas", original + "\r\n")),
                null));
        String texto = output(resultado.files().get(0)), batch = output(resultado.files().get(1));
        assertTrue(
                texto.endsWith("\"" + batch.stripTrailing() + " ".repeat(300 - batch.stripTrailing().length()) + "\""));
        var embutido = ObservationPolicy.embedded(texto);
        assertEquals(batch.substring(0, 300), embutido.line());
        assertEquals(300, embutido.line().length());
        assertEquals("000123456789", embutido.line().substring(2, 14));
        assertFalse(texto.contains("Pessoa Original"));
        assertFalse(texto.contains("52998224725"));
        assertTrue(TaxDocument.validCpf(embutido.line().substring(15, 30).trim().substring(4)));
        assertTrue(texto.startsWith("Erro ao ler seção"));
    }

    @Test
    void missingLayoutWrongWidthAndConflictingRecordAreBlocked() {
        for (var entrada : List.of(input("TEXT", ObservationPolicy.CONTRACT, null, observation(line())),
                input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas",
                        observation(line().substring(1))),
                input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas",
                        observation("11" + line().substring(2))),
                input("TEXT", ObservationPolicy.CONTRACT, "ACSA-TProcesso", observation(line())))) {
            assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new Sanitizer.Request(List.of(entrada),
                    null)));
        }
    }

    @Test
    void unstructuredRecordIsBlocked() {
        String texto = "Erro ao ler seção \"13\". Mensagem: falha. Conteudo Linha: \"13" + " ".repeat(312) + "\"";
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(input("TEXT", ObservationPolicy.CONTRACT, "santander-emissao-propostas", texto)),
                        null)));
    }

    @Test
    void knownTechnicalObservationIsPreservedAndUnknownIsRemoved() {
        String diagnostico = "Falha gerando endosso na base MCS. E: Invalid column name 'COD_CLIENTE'. Passo: 40. (Houve um erro na atualização da Proposta. Passo: 765.)";
        var resultado = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, diagnostico)), null));
        assertEquals(diagnostico, output(resultado.files().get(0)));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new Sanitizer.Request(
                        List.of(input("TEXT", ObservationPolicy.CONTRACT, null, "Proposta Transmitida senha=segredo")),
                        null)));
    }

    @Test
    void validationValueUsesSameReplacementAsJsonAndReportsOriginalLength() throws Exception {
        String nome = "Pessoa Original Com Nome Longo Sintetico Para Teste";
        String mensagem = "O valor " + nome
                + " enviado no campo Nome ou razão social excede a quantidade máxima (40) permitida de caracteres";
        var resultado = tool
                .sanitize(new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, mensagem),
                        input("JSON", "CotacaoRequest", null, "{\"NomeSegurado\":\"" + nome + "\"}")), null));
        assertFalse(output(resultado.files().get(0)).contains(nome));
        assertTrue(resultado.report().stream().anyMatch(alteracao ->
                alteracao.reason().equals("ORIGINAL_VALUE_LENGTH_" + nome.length())));
        assertTrue(output(resultado.files().get(0))
                .contains(Catalog.JSON.readTree(output(resultado.files().get(1))).path("NomeSegurado").asText()));
    }

    @Test
    void invalidOversizedCpfIsRemovedInsteadOfRandomDigits() {
        String mensagem = "O valor 5299822472552998224725 enviado no campo Número do CPF ou CGC excede a quantidade máxima (15) permitida de caracteres";
        var resultado = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, mensagem)), null));
        assertTrue(output(resultado.files().get(0)).contains("[documento invalido removido]"));
        assertFalse(output(resultado.files().get(0)).contains("52998224725"));
    }

    @Test
    void realJavaEnvelopeSanitizesMultipleFieldsAndDropsExceptionCauses() {
        String mensagem = "Um ou mais campos tem valores inválidos ou diferentes da regra estabelecida. Mensagem interna: . O valor Nome Original Muito Comprido Para Teste Sintetico enviado no campo Nome ou razão social excede a quantidade máxima (40) permitida de caracteres. O valor email-original@example.invalid enviado no campo E-mail pessoal excede a quantidade máxima (70) permitida de caracteres, por: br.com.speedyofficer.libs.exception.ValidacaoEntradaException";
        var resultado = tool.sanitize(
                new Sanitizer.Request(List.of(input("TEXT", ObservationPolicy.CONTRACT, null, mensagem)), null));
        String texto = output(resultado.files().get(0));
        assertFalse(texto.contains("Nome Original"));
        assertFalse(texto.contains("email-original"));
        assertTrue(texto.endsWith(", por: br.com.speedyofficer.libs.exception.ValidacaoEntradaException"));
        assertEquals(mensagem.length(), texto.length());
        assertEquals(2,
                resultado.report()
                        .stream()
                        .filter(alteracao -> alteracao.reason().equals("OBSERVATION_VALIDATION_VALUE_SANITIZED"))
                        .count());
    }
}
