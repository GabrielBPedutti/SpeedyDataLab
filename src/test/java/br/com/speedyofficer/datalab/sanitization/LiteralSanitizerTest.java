package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class LiteralSanitizerTest {

    final Sanitizer tool = new Sanitizer(new Catalog());

    Sanitizer.Result sanitize(String original, String format, String contract, String encoding) {
        return tool
                .sanitize(new Sanitizer.Request(
                        List.of(new Sanitizer.Input(format, contract, null, encoding,
                                Base64.getEncoder().encodeToString(original.getBytes(Charset.forName(encoding))))),
                        null));
    }

    byte[] bytes(Sanitizer.Result result) {
        return Base64.getDecoder().decode(result.files().get(0).contentBase64());
    }

    void outside(byte[] original, byte[] result, List<Sanitizer.Edit> edits) {
        int oldOffset = 0, newOffset = 0;
        for (var edit : edits) {
            assertArrayEquals(Arrays.copyOfRange(original, oldOffset, edit.startByte()),
                    Arrays.copyOfRange(result, newOffset, newOffset + edit.startByte() - oldOffset));
            newOffset += edit.startByte() - oldOffset + edit.replacementBytes();
            oldOffset = edit.endByte();
        }
        assertArrayEquals(Arrays.copyOfRange(original, oldOffset, original.length),
                Arrays.copyOfRange(result, newOffset, result.length));
    }

    @Test
    void jsonIdentityPreservesNumbersWhitespaceBomAndEscapes() {
        String text = "\uFEFF{\r\n \"cotacoes\" : {\"Documento\": {\"PerDescpv\":0.0,\"ValorAlicadoConta\":-0.00,\"ValorMaxConta\":1e+03,\"LocalChamada\":\"WEB\\u0053ERVICE\"}}}\r\n";
        var result = sanitize(text, "JSON", "SA-HDI-CotacaoResponse", "UTF-8");
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), bytes(result));
        assertTrue(result.files().get(0).edits().isEmpty());
    }

    @Test
    void jsonChangesOnlyPersonalTokensAndPreservesOperationalCredentials() {
        String text = "{\"Autenticacao\":{\"CpfCnpj\":\"11222333000181\",\"Senha\":\"pa\\u0064rao\"},\r\n\"Documento\":{\"Cliente\":{\"NomeCliente\":\"Pessoa Á Sintetica\",\"CPFCNPJ\":\"52998224725\"}},\"LogWebservice\":[{\"Observacao\":\"30;;;;;1:0,00:0,00\"}]}\n";
        for (String encoding : List.of("UTF-8", "windows-1252", "ISO-8859-1")) {
            var result = sanitize(text, "JSON", "SA-HDI-Request", encoding);
            String output = new String(bytes(result), Charset.forName(encoding));
            assertTrue(output.contains("pa\\u0064rao"));
            assertTrue(output.contains("11222333000181"));
            assertFalse(output.contains("Pessoa Á Sintetica"));
            outside(text.getBytes(Charset.forName(encoding)), bytes(result), result.files().get(0).edits());
            int start = text.indexOf("Pessoa"), end = text.indexOf("\"", start), cpf = text.indexOf("52998224725");
            for (var e : result.files().get(0).edits()) {
                int nameStart = text.substring(0, start).getBytes(Charset.forName(encoding)).length,
                        nameEnd = text.substring(0, end).getBytes(Charset.forName(encoding)).length,
                        cpfStart = text.substring(0, cpf).getBytes(Charset.forName(encoding)).length;
                assertTrue(e.startByte() >= nameStart && e.endByte() <= nameEnd
                        || e.startByte() >= cpfStart && e.endByte() <= cpfStart + 11);
            }
        }
    }

    @Test
    void xmlIdentityKeepsDeclarationEmptyTagsCdataCommentsAndPi() {
        String text = "\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n<xmlEntrada><!-- Proposta Transmitida --><numeroProposta05><![CDATA[0001\r\n]]></numeroProposta05><nomeRazaoSocial10></nomeRazaoSocial10><emailPessoal11/></xmlEntrada>\r\n";
        var result = sanitize(text, "XML", null, "UTF-8");
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), bytes(result));
    }

    @Test
    void xmlSensitiveCdataAndEntitiesKeepOtherBytes() {
        String text = "<?xml version='1.0'?><xmlEntrada><nomeRazaoSocial10><![CDATA[Pessoa Original]]></nomeRazaoSocial10><numeroProposta05>00&#49;2</numeroProposta05><emailPessoal11></emailPessoal11></xmlEntrada>\r\n";
        var result = sanitize(text, "XML", null, "UTF-8");
        String output = new String(bytes(result), StandardCharsets.UTF_8);
        assertTrue(output.contains("<![CDATA["));
        assertTrue(output.contains("00&#49;2"));
        assertTrue(output.contains("<emailPessoal11></emailPessoal11>"));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
    }

    @Test
    void embeddedEscapedXmlChangesOnlyPersonalLeaf() {
        String text = "<xmlEntrada>&#60;xmlEntrada&#62;&lt;nomeRazaoSocial10&gt;Pessoa Original&lt;/nomeRazaoSocial10&gt;&lt;numeroProposta05&gt;0012&lt;/numeroProposta05&gt;&#60;/xmlEntrada&#62;</xmlEntrada>";
        var result = sanitize(text, "XML", null, "UTF-8");
        String output = new String(bytes(result), StandardCharsets.UTF_8);
        assertTrue(output.startsWith("<xmlEntrada>&#60;xmlEntrada&#62;"));
        assertTrue(output.endsWith("&#60;/xmlEntrada&#62;</xmlEntrada>"));
        assertTrue(output.contains("0012"));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
    }

    @Test
    void urlAuthorityOnlyAndUnknownOriginsRequireReview() {
        String text = " https://wshomolog.hdi.com.br:8443/ws/p.pub:ZoomModelo/Port?operacao=cotacao&formato=json#soap\r\n";
        var result = sanitize(text, "TEXT", "URL-Redacted", "UTF-8");
        assertEquals(text.replace("wshomolog.hdi.com.br", "wshdi"), new String(bytes(result), StandardCharsets.UTF_8));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
        for (String url : List.of("https://unknown.test/path", "https://api.hdi.com.br/path?token=secret",
                "https://user:pass@api.hdi.com.br/path")) {
            assertThrows(IllegalArgumentException.class, () -> sanitize(url, "TEXT", "URL-Redacted", "UTF-8"));
        }
    }

    @Test
    void sensitiveVehicleMessageKeepsEscapedBusinessText() throws Exception {
        String value = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:ABC1D23/1M8GDM9AXKP042788 na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        String escaped = Catalog.JSON.writeValueAsString(value)
                .replace("vigência", "vig\\u00eancia")
                .replace("/", "\\/");
        String text = "{\"propostas\":{\"Documento\":{\"ErroMsg\":[{\"MsgDescricao\":" + escaped + "}]}}}";
        var result = sanitize(text, "JSON", "SA-HDI-PropostaResponse", "UTF-8");
        String output = new String(bytes(result), StandardCharsets.UTF_8);
        assertTrue(output.contains("vig\\u00eancia"));
        assertTrue(output.contains("Placa\\/Chassi:"));
        assertTrue(output.contains("000123.000000"));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
    }

    @Test
    void zipPreservesEntryBytesAndRebasesBomEdits() throws Exception {
        String text = "\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroProposta05>0012</numeroProposta05></xmlEntrada>\r\n";
        var stream = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(stream)) {
            z.putNextEntry(new ZipEntry("original.xml"));
            z.write(text.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        var zip = new ZipSanitizer(new Catalog());
        String content = Base64.getEncoder().encodeToString(stream.toByteArray());
        zip.inspect(new ZipSanitizer.InspectRequest(content));
        var result = zip.sanitize(new ZipSanitizer.Request(content,
                List.of(new ZipSanitizer.Choice(1, "XML", null, null, null, false)), null, null, false));
        try (var z = new ZipInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(result.contentBase64())))) {
            assertNotNull(z.getNextEntry());
            byte[] output = z.readAllBytes();
            assertTrue(new String(output, StandardCharsets.UTF_8)
                    .startsWith("\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n"));
            outside(text.getBytes(StandardCharsets.UTF_8), output, result.edits());
        }
    }

    @Test
    void batchPreservesColumnsBytesAndMixedTerminators() {
        char[] row = new char[300];
        Arrays.fill(row, ' ');
        "10".getChars(0, 2, row, 0);
        "000123456789".getChars(0, 12, row, 2);
        row[14] = '1';
        "000052998224725".getChars(0, 15, row, 15);
        "Pessoa Á Original".getChars(0, 17, row, 30);
        String text = new String(row) + "\r\n" + new String(row) + "\r" + new String(row);
        Charset charset = Charset.forName("windows-1252");
        var input = new Sanitizer.Input("BATCH", null, "santander-emissao-propostas", charset.name(),
                Base64.getEncoder().encodeToString(text.getBytes(charset)));
        var result = tool.sanitize(new Sanitizer.Request(List.of(input), null));
        outside(text.getBytes(charset), bytes(result), result.files().get(0).edits());
        assertEquals(text.getBytes(charset).length, bytes(result).length);
        String output = new String(bytes(result), charset);
        assertEquals("\r\n", output.substring(300, 302));
        assertEquals('\r', output.charAt(602));
        for (var e : result.files().get(0).edits()) {
            int col = e.startByte() < 300 ? e.startByte()
                    : e.startByte() < 602 ? e.startByte() - 302 : e.startByte() - 603;
            assertTrue(col >= 15 && col < 70);
        }
    }

    @Test
    void contextualOverrideDoesNotPreserveOtherOccurrences() throws Exception {
        String text = "{\"Documento\":{\"Cliente\":{\"NomeCliente\":\"Pessoa Sintetica\",\"CPFCNPJ\":\"52998224725\"}}}";
        var input = new Sanitizer.Input("JSON", "SA-HDI-Request", null, "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        var result = tool.sanitize(new Sanitizer.Request(List.of(input), null, null,
                List.of("SA-HDI-Request:Documento.Cliente.NomeCliente")));
        String output = new String(bytes(result), StandardCharsets.UTF_8);
        assertTrue(output.contains("Pessoa Sintetica"));
        assertFalse(output.contains("52998224725"));
        assertTrue(result.report().stream().anyMatch(c -> c.reason().equals("OPERATOR_PATH_OVERRIDE")));
        assertThrows(IllegalArgumentException.class, () -> tool
                .sanitize(new Sanitizer.Request(List.of(input), null, null, List.of("SA-HDI-Request:CampoNovo"))));
    }

    @Test
    void annotationsNeedPolicyAndPatcherItselfNeverDeletesThem() throws Exception {
        String xml = "<?xml version='1.0'?><?fixture technical?><xmlEntrada><!-- unknown personal prose --><nomeRazaoSocial10/></xmlEntrada>";
        assertEquals(xml, LiteralPatcher.xml(xml, ExportContracts.parse(xml)));
        assertThrows(IllegalArgumentException.class, () -> sanitize(xml, "XML", null, "UTF-8"));
    }

    @Test
    void cardKeepsBinPaddingAndValidCheckDigit() {
        Catalog catalog = new Catalog();
        var layout = catalog.layout("hdi-apolice-1589");
        com.fasterxml.jackson.databind.JsonNode record = null;
        for (var r : layout.path("registros")) {
            if (r.path("codigo").asText().equals("CT")) {
                record = r;
            }
        }
        int width = 0;
        for (var f : record.path("campos")) {
            width = Math.max(width, f.path("fim").asInt());
        }
        char[] data = new char[width];
        Arrays.fill(data, ' ');
        "CT".getChars(0, 2, data, 0);
        String source = "4111111111111111";
        source.getChars(0, 16, data, 489);
        String text = new String(data);
        var input = new Sanitizer.Input("BATCH", null, "hdi-apolice-1589", "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        var result = tool.sanitize(new Sanitizer.Request(List.of(input), null));
        String output = new String(bytes(result), StandardCharsets.UTF_8);
        assertEquals("  ", output.substring(487, 489));
        String pan = output.substring(489, 505);
        assertEquals(source.substring(0, 8), pan.substring(0, 8));
        assertNotEquals(source, pan);
        int sum = 0;
        for (int i = pan.length() - 1, n = 0; i >= 0; i--, n++) {
            int d = pan.charAt(i) - '0';
            if (n % 2 == 1) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
        }
        assertEquals(0, sum % 10);
        assertEquals("  ", output.substring(505, 507));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
    }

    @Test
    void manualBatchBomRemainsAtSamePosition() {
        char[] row = new char[300];
        Arrays.fill(row, ' ');
        "10".getChars(0, 2, row, 0);
        "000123456789".getChars(0, 12, row, 2);
        row[14] = '1';
        "000052998224725".getChars(0, 15, row, 15);
        String text = "\uFEFF" + new String(row) + "\r\n";
        var input = new Sanitizer.Input("BATCH", null, "santander-emissao-propostas", "UTF-8",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        var result = tool.sanitize(new Sanitizer.Request(List.of(input), null));
        assertTrue(new String(bytes(result), StandardCharsets.UTF_8).startsWith("\uFEFF10"));
        outside(text.getBytes(StandardCharsets.UTF_8), bytes(result), result.files().get(0).edits());
    }
}
