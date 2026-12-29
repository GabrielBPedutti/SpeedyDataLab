package br.com.speedyofficer.datalab.catalog;

import br.com.speedyofficer.datalab.files.FileSanitization;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.support.ZipFixture;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BatchDiagnosticTest {

    private final Catalog catalog = new Catalog();
    private final FileSanitization service = new FileSanitization(catalog);
    private final String header = "HE" + " ".repeat(8) + "0000006572" + " ".repeat(47);

    private String montarLinha(String codigo, int tamanho) {
        return codigo + " ".repeat(tamanho - 2);
    }

    private FileSanitization.Request montarArquivo(String texto, Charset codificacao) {
        return new FileSanitization.Request("privado.txt", Base64.getEncoder().encodeToString(texto.getBytes(codificacao)),
                null, null);
    }

    @Test
    void truncatedCeIsExplainedButNeverApproved() throws Exception {
        String registroCe = "CE06572" + "VÁLOR PRIVADO" + " ".repeat(544 - 7 - "VÁLOR PRIVADO".length());
        String texto = String.join("\r\n", header, montarLinha("CL", 728), registroCe, montarLinha("C3", 104),
                montarLinha("IE", 244), montarLinha("ME", 99),
                montarLinha("TR", 24));
        var requisicao = montarArquivo(texto, Charset.forName("windows-1252"));
        var entrada = service.inspect(requisicao);
        assertEquals("UNSUPPORTED", entrada.format());
        assertNull(entrada.encoding());
        assertNull(entrada.layout());
        assertTrue(entrada.candidates().isEmpty());
        String diagnostico = entrada.diagnostic();

        for (String token : List.of("HDI", "Propostas recusadas", "6 de 7", "Linha 3", "CE", "544", "545", "546")) {
            assertTrue(diagnostico.contains(token), token);
        }
        assertFalse(diagnostico.contains("PRIVADO"));
        assertFalse(diagnostico.contains(requisicao.name()));
        assertEquals(diagnostico,
                assertThrows(IllegalArgumentException.class, () -> service.sanitize(requisicao)).getMessage());
        var auxiliar = new ZipFixture();
        String zip = auxiliar.zip(Map.of("original.txt", Base64.getDecoder().decode(requisicao.contentBase64())));
        assertEquals(diagnostico,
                auxiliar.tool.inspect(new ZipSanitizer.InspectRequest(zip)).entries().get(0).diagnostic());
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> auxiliar.tool.sanitize(new ZipSanitizer.Request(zip, null, null, null, false))).getMessage()
                .contains(diagnostico));
    }

    @Test
    void hdiCePreservesSequenceAndOptionalRenewal() {
        var codificacao = Charset.forName("windows-1252");
        for (String renovacao : List.of("", "S", "N")) {
            char[] registroCe = ("CE06572" + " ".repeat(538) + renovacao).toCharArray();
            "00052998224725".getChars(0, 14, registroCe, 35);
            "0000000003".getChars(0, 10, registroCe, 391);
            String texto = String.join("\r\n", header, montarLinha("CL", 728), new String(registroCe),
                    montarLinha("C3", 104), montarLinha("IE", 244),
                    montarLinha("ME", 99), montarLinha("TR", 24));
            var requisicao = montarArquivo(texto, codificacao);
            assertEquals(PositionalVariants.HDI_REFUSALS, service.inspect(requisicao).layout());
            var resultado = service.sanitize(requisicao).files().get(0);
            String saida = new String(Base64.getDecoder().decode(resultado.contentBase64()), codificacao);
            int cpf = texto.indexOf("00052998224725");
            assertNotEquals(texto.substring(cpf, cpf + 14), saida.substring(cpf, cpf + 14));
            assertEquals(texto.substring(0, cpf), saida.substring(0, cpf));
            assertEquals(texto.substring(cpf + 14), saida.substring(cpf + 14));
        }
    }

    @Test
    void rejectsUnknownCeWidthsAndInsurerConflicts() {
        for (String registroCe : List.of("CE06572" + " ".repeat(540), "CE06572" + " ".repeat(549), "CE01589"
                + " ".repeat(538),
                "CE01589" + " ".repeat(539), montarLinha("CE", 545))) {
            var requisicao = montarArquivo(String.join("\n", header, montarLinha("CL", 728), registroCe,
                    montarLinha("TR", 24)), StandardCharsets.UTF_8);
            assertEquals("UNSUPPORTED", service.inspect(requisicao).format());
            assertThrows(IllegalArgumentException.class, () -> service.sanitize(requisicao));
        }
    }

    @Test
    void commissionIsIdentifiedFromItsBodyEvenWhenHeaderAndTrailerDiffer() {
        String texto = header + "0".repeat(14) + "\n" + montarLinha("C4", 137) + "\n" + montarLinha("TR", 24);
        String mensagem = service.inspect(montarArquivo(texto, StandardCharsets.UTF_8)).diagnostic();

        for (String token : List.of("Comissão", "1 de 3", "HE", "81", "67")) {
            assertTrue(mensagem.contains(token));
        }
    }

    @Test
    void unknownRecordIsNeverEchoedAndBlankLinesKeepTheirNumber() {
        String texto = header + "\n\nXXDADO PRIVADO\n" + montarLinha("CE", 556) + "\n" + montarLinha("TR", 24);
        String mensagem = BatchDiagnostic.explain(catalog, texto);
        assertTrue(mensagem.contains("Linha 3"));
        assertFalse(mensagem.contains("XX"));
        assertFalse(mensagem.contains("PRIVADO"));
        assertNull(BatchDiagnostic.explain(catalog, "texto livre"));
    }

    @Test
    void noContractGuessedForForeignHeaderOrConflictingInsurer() {
        assertTrue(BatchDiagnostic.explain(catalog, header.replace("6572", "1589") + "\n" + montarLinha("CE", 545))
                .startsWith("SantanderAuto (SA)"));
        var conflito = BatchDiagnostic.explain(catalog, header + "\nCT01589" + " ".repeat(902));
        assertTrue(conflito.contains("diverge"));
        assertFalse(conflito.contains("01589"));
    }

    @Test
    void invalidJsonAndUnmappedJsonHaveDifferentSafeMessages() {
        var invalido = service.inspect(montarArquivo("{\"privado\":", StandardCharsets.UTF_8));
        var semMapeamento = service.inspect(montarArquivo("{\"privado\":\"valor\"}", StandardCharsets.UTF_8));
        assertTrue(invalido.diagnostic().contains("sintaxe"));
        assertTrue(semMapeamento.diagnostic().contains("contrato"));
        assertFalse(invalido.diagnostic().contains("privado"));
        assertFalse(semMapeamento.diagnostic().contains("privado"));
    }

    @Test
    void neverPromotesUnknownSantanderReturn() {
        String texto = String.join("\n", montarLinha("01", 330), montarLinha("05", 330), montarLinha("15", 330));
        var entrada = service.inspect(montarArquivo(texto, StandardCharsets.UTF_8));
        assertNull(entrada.layout());
        assertTrue(entrada.diagnostic().contains("330"));
        assertTrue(entrada.diagnostic().contains("não confirmado"));
    }
}
