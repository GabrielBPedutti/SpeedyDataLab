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

    private String row(String code, int size) {
        return code + " ".repeat(size - 2);
    }

    private FileSanitization.Request file(String text, Charset encoding) {
        return new FileSanitization.Request("privado.txt", Base64.getEncoder().encodeToString(text.getBytes(encoding)),
                null, null);
    }

    @Test
    void truncatedCeIsExplainedButNeverApproved() throws Exception {
        String ce = "CE06572" + "VÁLOR PRIVADO" + " ".repeat(544 - 7 - "VÁLOR PRIVADO".length());
        String text = String.join("\r\n", header, row("CL", 728), ce, row("C3", 104), row("IE", 244), row("ME", 99),
                row("TR", 24));
        var request = file(text, Charset.forName("windows-1252"));
        var entry = service.inspect(request);
        assertEquals("UNSUPPORTED", entry.format());
        assertNull(entry.encoding());
        assertNull(entry.layout());
        assertTrue(entry.candidates().isEmpty());
        String diagnostic = entry.diagnostic();
        for (String token : List.of("HDI", "Propostas recusadas", "6 de 7", "Linha 3", "CE", "544", "545", "546")) {
            assertTrue(diagnostic.contains(token), token);
        }
        assertFalse(diagnostic.contains("PRIVADO"));
        assertFalse(diagnostic.contains(request.name()));
        assertEquals(diagnostic,
                assertThrows(IllegalArgumentException.class, () -> service.sanitize(request)).getMessage());
        var helper = new ZipFixture();
        String zip = helper.zip(Map.of("original.txt", Base64.getDecoder().decode(request.contentBase64())));
        assertEquals(diagnostic,
                helper.tool.inspect(new ZipSanitizer.InspectRequest(zip)).entries().get(0).diagnostic());
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> helper.tool.sanitize(new ZipSanitizer.Request(zip, null, null, null, false))).getMessage()
                .contains(diagnostic));
    }

    @Test
    void hdiCePreservesSequenceAndOptionalRenewal() {
        var charset = Charset.forName("windows-1252");
        for (String renewal : List.of("", "S", "N")) {
            char[] ce = ("CE06572" + " ".repeat(538) + renewal).toCharArray();
            "00052998224725".getChars(0, 14, ce, 35);
            "0000000003".getChars(0, 10, ce, 391);
            String text = String.join("\r\n", header, row("CL", 728), new String(ce), row("C3", 104), row("IE", 244),
                    row("ME", 99), row("TR", 24));
            var request = file(text, charset);
            assertEquals(PositionalVariants.HDI_REFUSALS, service.inspect(request).layout());
            var result = service.sanitize(request).files().get(0);
            String output = new String(Base64.getDecoder().decode(result.contentBase64()), charset);
            int cpf = text.indexOf("00052998224725");
            assertNotEquals(text.substring(cpf, cpf + 14), output.substring(cpf, cpf + 14));
            assertEquals(text.substring(0, cpf), output.substring(0, cpf));
            assertEquals(text.substring(cpf + 14), output.substring(cpf + 14));
        }
    }

    @Test
    void rejectsUnknownCeWidthsAndInsurerConflicts() {
        for (String ce : List.of("CE06572" + " ".repeat(540), "CE06572" + " ".repeat(549), "CE01589" + " ".repeat(538),
                "CE01589" + " ".repeat(539), row("CE", 545))) {
            var request = file(String.join("\n", header, row("CL", 728), ce, row("TR", 24)), StandardCharsets.UTF_8);
            assertEquals("UNSUPPORTED", service.inspect(request).format());
            assertThrows(IllegalArgumentException.class, () -> service.sanitize(request));
        }
    }

    @Test
    void commissionIsIdentifiedFromItsBodyEvenWhenHeaderAndTrailerDiffer() {
        String text = header + "0".repeat(14) + "\n" + row("C4", 137) + "\n" + row("TR", 24);
        String msg = service.inspect(file(text, StandardCharsets.UTF_8)).diagnostic();
        for (String token : List.of("Comissão", "1 de 3", "HE", "81", "67")) {
            assertTrue(msg.contains(token));
        }
    }

    @Test
    void unknownRecordIsNeverEchoedAndBlankLinesKeepTheirNumber() {
        String text = header + "\n\nXXDADO PRIVADO\n" + row("CE", 556) + "\n" + row("TR", 24);
        String message = BatchDiagnostic.explain(catalog, text);
        assertTrue(message.contains("Linha 3"));
        assertFalse(message.contains("XX"));
        assertFalse(message.contains("PRIVADO"));
        assertNull(BatchDiagnostic.explain(catalog, "texto livre"));
    }

    @Test
    void noContractGuessedForForeignHeaderOrConflictingInsurer() {
        assertTrue(BatchDiagnostic.explain(catalog, header.replace("6572", "1589") + "\n" + row("CE", 545))
                .startsWith("SantanderAuto (SA)"));
        var conflict = BatchDiagnostic.explain(catalog, header + "\nCT01589" + " ".repeat(902));
        assertTrue(conflict.contains("diverge"));
        assertFalse(conflict.contains("01589"));
    }

    @Test
    void invalidJsonAndUnmappedJsonHaveDifferentSafeMessages() {
        var invalid = service.inspect(file("{\"privado\":", StandardCharsets.UTF_8));
        var unmapped = service.inspect(file("{\"privado\":\"valor\"}", StandardCharsets.UTF_8));
        assertTrue(invalid.diagnostic().contains("sintaxe"));
        assertTrue(unmapped.diagnostic().contains("contrato"));
        assertFalse(invalid.diagnostic().contains("privado"));
        assertFalse(unmapped.diagnostic().contains("privado"));
    }

    @Test
    void neverPromotesUnknownSantanderReturn() {
        String text = String.join("\n", row("01", 330), row("05", 330), row("15", 330));
        var entry = service.inspect(file(text, StandardCharsets.UTF_8));
        assertNull(entry.layout());
        assertTrue(entry.diagnostic().contains("330"));
        assertTrue(entry.diagnostic().contains("não confirmado"));
    }
}
