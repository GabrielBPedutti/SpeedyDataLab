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

    Sanitizer.Result sanitize(String original, String formato, String contrato, String codificacao) {
        return tool
                .sanitize(new Sanitizer.Request(
                        List.of(new Sanitizer.Input(formato, contrato, null, codificacao,
                                Base64.getEncoder().encodeToString(original.getBytes(Charset.forName(codificacao))))),
                        null));
    }

    byte[] bytes(Sanitizer.Result resultado) {
        return Base64.getDecoder().decode(resultado.files().get(0).contentBase64());
    }

    void outside(byte[] original, byte[] resultado, List<Sanitizer.Edit> edicoes) {
        int deslocamentoOriginal = 0, deslocamentoNovo = 0;
        for (var edicao : edicoes) {
            assertArrayEquals(Arrays.copyOfRange(original, deslocamentoOriginal, edicao.startByte()),
                    Arrays.copyOfRange(resultado, deslocamentoNovo, deslocamentoNovo
                            + edicao.startByte() - deslocamentoOriginal));
            deslocamentoNovo += edicao.startByte() - deslocamentoOriginal + edicao.replacementBytes();
            deslocamentoOriginal = edicao.endByte();
        }
        assertArrayEquals(Arrays.copyOfRange(original, deslocamentoOriginal, original.length),
                Arrays.copyOfRange(resultado, deslocamentoNovo, resultado.length));
    }

    @Test
    void jsonIdentityPreservesNumbersWhitespaceBomAndEscapes() {
        String texto = "\uFEFF{\r\n \"cotacoes\" : {\"Documento\": {\"PerDescpv\":0.0,\"ValorAlicadoConta\":-0.00,\"ValorMaxConta\":1e+03,\"LocalChamada\":\"WEB\\u0053ERVICE\"}}}\r\n";
        var resultado = sanitize(texto, "JSON", "SA-HDI-CotacaoResponse", "UTF-8");
        assertArrayEquals(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado));
        assertTrue(resultado.files().get(0).edits().isEmpty());
    }

    @Test
    void jsonChangesOnlyPersonalTokensAndPreservesOperationalCredentials() {
        String texto = "{\"Autenticacao\":{\"CpfCnpj\":\"11222333000181\",\"Senha\":\"pa\\u0064rao\"},\r\n\"Documento\":{\"Cliente\":{\"NomeCliente\":\"Pessoa Á Sintetica\",\"CPFCNPJ\":\"52998224725\"}},\"LogWebservice\":[{\"Observacao\":\"30;;;;;1:0,00:0,00\"}]}\n";
        for (String codificacao : List.of("UTF-8", "windows-1252", "ISO-8859-1")) {
            var resultado = sanitize(texto, "JSON", "SA-HDI-Request", codificacao);
            String saida = new String(bytes(resultado), Charset.forName(codificacao));
            assertTrue(saida.contains("pa\\u0064rao"));
            assertTrue(saida.contains("11222333000181"));
            assertFalse(saida.contains("Pessoa Á Sintetica"));
            outside(texto.getBytes(Charset.forName(codificacao)), bytes(resultado), resultado.files().get(0).edits());
            int inicio = texto.indexOf("Pessoa"), fim = texto.indexOf("\"", inicio), cpf = texto.indexOf("52998224725");

            for (var edicao : resultado.files().get(0).edits()) {
                int inicioNome = texto.substring(0, inicio).getBytes(Charset.forName(codificacao)).length,
                        fimNome = texto.substring(0, fim).getBytes(Charset.forName(codificacao)).length,
                        inicioCpf = texto.substring(0, cpf).getBytes(Charset.forName(codificacao)).length;
                assertTrue(edicao.startByte() >= inicioNome && edicao.endByte() <= fimNome
                        || edicao.startByte() >= inicioCpf && edicao.endByte() <= inicioCpf + 11);
            }
        }
    }

    @Test
    void xmlIdentityKeepsDeclarationEmptyTagsCdataCommentsAndPi() {
        String texto = "\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n<xmlEntrada><!-- Proposta Transmitida --><numeroProposta05><![CDATA[0001\r\n]]></numeroProposta05><nomeRazaoSocial10></nomeRazaoSocial10><emailPessoal11/></xmlEntrada>\r\n";
        var resultado = sanitize(texto, "XML", null, "UTF-8");
        assertArrayEquals(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado));
    }

    @Test
    void xmlSensitiveCdataAndEntitiesKeepOtherBytes() {
        String texto = "<?xml version='1.0'?><xmlEntrada><nomeRazaoSocial10><![CDATA[Pessoa Original]]></nomeRazaoSocial10><numeroProposta05>00&#49;2</numeroProposta05><emailPessoal11></emailPessoal11></xmlEntrada>\r\n";
        var resultado = sanitize(texto, "XML", null, "UTF-8");
        String saida = new String(bytes(resultado), StandardCharsets.UTF_8);
        assertTrue(saida.contains("<![CDATA["));
        assertTrue(saida.contains("00&#49;2"));
        assertTrue(saida.contains("<emailPessoal11></emailPessoal11>"));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());
    }

    @Test
    void embeddedEscapedXmlChangesOnlyPersonalLeaf() {
        String texto = "<xmlEntrada>&#60;xmlEntrada&#62;&lt;nomeRazaoSocial10&gt;Pessoa Original&lt;/nomeRazaoSocial10&gt;&lt;numeroProposta05&gt;0012&lt;/numeroProposta05&gt;&#60;/xmlEntrada&#62;</xmlEntrada>";
        var resultado = sanitize(texto, "XML", null, "UTF-8");
        String saida = new String(bytes(resultado), StandardCharsets.UTF_8);
        assertTrue(saida.startsWith("<xmlEntrada>&#60;xmlEntrada&#62;"));
        assertTrue(saida.endsWith("&#60;/xmlEntrada&#62;</xmlEntrada>"));
        assertTrue(saida.contains("0012"));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());
    }

    @Test
    void urlAuthorityOnlyAndUnknownOriginsRequireReview() {
        String texto = " https://wshomolog.hdi.com.br:8443/ws/p.pub:ZoomModelo/Port?operacao=cotacao&formato=json#soap\r\n";
        var resultado = sanitize(texto, "TEXT", "URL-Redacted", "UTF-8");
        assertEquals(texto.replace("wshomolog.hdi.com.br", "wshdi"), new String(bytes(resultado), StandardCharsets.UTF_8));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());

        for (String url : List.of("https://unknown.test/path", "https://api.hdi.com.br/path?token=secret",
                "https://user:pass@api.hdi.com.br/path")) {
            assertThrows(IllegalArgumentException.class, () -> sanitize(url, "TEXT", "URL-Redacted", "UTF-8"));
        }
    }

    @Test
    void sensitiveVehicleMessageKeepsEscapedBusinessText() throws Exception {
        String valor = "Chassi: - Item 000001 - Existe um documento com a mesma Placa/Chassi:ABC1D23/1M8GDM9AXKP042788 na mesma vigência. (04.007.904.P.000123.000000 : 000001) [AJP016]";
        String escapado = Catalog.JSON.writeValueAsString(valor)
                .replace("vigência", "vig\\u00eancia")
                .replace("/", "\\/");
        String texto = "{\"propostas\":{\"Documento\":{\"ErroMsg\":[{\"MsgDescricao\":" + escapado + "}]}}}";
        var resultado = sanitize(texto, "JSON", "SA-HDI-PropostaResponse", "UTF-8");
        String saida = new String(bytes(resultado), StandardCharsets.UTF_8);
        assertTrue(saida.contains("vig\\u00eancia"));
        assertTrue(saida.contains("Placa\\/Chassi:"));
        assertTrue(saida.contains("000123.000000"));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());
    }

    @Test
    void zipPreservesEntryBytesAndRebasesBomEdits() throws Exception {
        String texto = "\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroProposta05>0012</numeroProposta05></xmlEntrada>\r\n";
        var fluxo = new ByteArrayOutputStream();

        try (var saidaZip = new ZipOutputStream(fluxo)) {
            saidaZip.putNextEntry(new ZipEntry("original.xml"));
            saidaZip.write(texto.getBytes(StandardCharsets.UTF_8));
            saidaZip.closeEntry();
        }

        var zip = new ZipSanitizer(new Catalog());
        String conteudo = Base64.getEncoder().encodeToString(fluxo.toByteArray());
        zip.inspect(new ZipSanitizer.InspectRequest(conteudo));
        var resultado = zip.sanitize(new ZipSanitizer.Request(conteudo,
                List.of(new ZipSanitizer.Choice(1, "XML", null, null, null, false)), null, null, false));
        try (var entradaZip = new ZipInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(resultado.contentBase64())))) {
            assertNotNull(entradaZip.getNextEntry());
            byte[] saida = entradaZip.readAllBytes();
            assertTrue(new String(saida, StandardCharsets.UTF_8)
                    .startsWith("\uFEFF<?xml version='1.0' encoding='UTF-8'?>\r\n"));
            outside(texto.getBytes(StandardCharsets.UTF_8), saida, resultado.edits());
        }
    }

    @Test
    void batchPreservesColumnsBytesAndMixedTerminators() {
        char[] linha = new char[300];
        Arrays.fill(linha, ' ');
        "10".getChars(0, 2, linha, 0);
        "000123456789".getChars(0, 12, linha, 2);
        linha[14] = '1';
        "000052998224725".getChars(0, 15, linha, 15);
        "Pessoa Á Original".getChars(0, 17, linha, 30);
        String texto = new String(linha) + "\r\n" + new String(linha) + "\r" + new String(linha);
        Charset codificacao = Charset.forName("windows-1252");
        var entrada = new Sanitizer.Input("BATCH", null, "santander-emissao-propostas", codificacao.name(),
                Base64.getEncoder().encodeToString(texto.getBytes(codificacao)));
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(entrada), null));
        outside(texto.getBytes(codificacao), bytes(resultado), resultado.files().get(0).edits());
        assertEquals(texto.getBytes(codificacao).length, bytes(resultado).length);
        String saida = new String(bytes(resultado), codificacao);
        assertEquals("\r\n", saida.substring(300, 302));
        assertEquals('\r', saida.charAt(602));

        for (var edicao : resultado.files().get(0).edits()) {
            int coluna = edicao.startByte() < 300 ? edicao.startByte()
                    : edicao.startByte() < 602 ? edicao.startByte() - 302 : edicao.startByte() - 603;
            assertTrue(coluna >= 15 && coluna < 70);
        }
    }

    @Test
    void contextualOverrideDoesNotPreserveOtherOccurrences() throws Exception {
        String texto = "{\"Documento\":{\"Cliente\":{\"NomeCliente\":\"Pessoa Sintetica\",\"CPFCNPJ\":\"52998224725\"}}}";
        var entrada = new Sanitizer.Input("JSON", "SA-HDI-Request", null, "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(entrada), null, null,
                List.of("SA-HDI-Request:Documento.Cliente.NomeCliente")));
        String saida = new String(bytes(resultado), StandardCharsets.UTF_8);
        assertTrue(saida.contains("Pessoa Sintetica"));
        assertFalse(saida.contains("52998224725"));
        assertTrue(resultado.report().stream().anyMatch(alteracao -> alteracao.reason().equals("OPERATOR_PATH_OVERRIDE")));
        assertThrows(IllegalArgumentException.class, () -> tool
                .sanitize(new Sanitizer.Request(List.of(entrada), null, null, List.of("SA-HDI-Request:CampoNovo"))));
    }

    @Test
    void annotationsNeedPolicyAndPatcherItselfNeverDeletesThem() throws Exception {
        String xml = "<?xml version='1.0'?><?fixture technical?><xmlEntrada><!-- unknown personal prose --><nomeRazaoSocial10/></xmlEntrada>";
        assertEquals(xml, LiteralPatcher.xml(xml, ExportContracts.parse(xml)));
        assertThrows(IllegalArgumentException.class, () -> sanitize(xml, "XML", null, "UTF-8"));
    }

    @Test
    void cardKeepsBinPaddingAndValidCheckDigit() {
        Catalog catalogo = new Catalog();
        var layout = catalogo.layout("hdi-apolice-1589");
        com.fasterxml.jackson.databind.JsonNode registro = null;

        for (var registroCatalogo : layout.path("registros")) {
            if (registroCatalogo.path("codigo").asText().equals("CT")) {
                registro = registroCatalogo;
            }
        }

        int largura = 0;
        for (var campoCatalogo : registro.path("campos")) {
            largura = Math.max(largura, campoCatalogo.path("fim").asInt());
        }
        char[] dados = new char[largura];
        Arrays.fill(dados, ' ');
        "CT".getChars(0, 2, dados, 0);
        String origem = "4111111111111111";
        origem.getChars(0, 16, dados, 489);
        String texto = new String(dados);
        var entrada = new Sanitizer.Input("BATCH", null, "hdi-apolice-1589", "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(entrada), null));
        String saida = new String(bytes(resultado), StandardCharsets.UTF_8);
        assertEquals("  ", saida.substring(487, 489));
        String pan = saida.substring(489, 505);
        assertEquals(origem.substring(0, 8), pan.substring(0, 8));
        assertNotEquals(origem, pan);
        int soma = 0;

        for (int indiceCaractere = pan.length() - 1, somaPonderada
                = 0; indiceCaractere >= 0; indiceCaractere--, somaPonderada++) {
            int digito = pan.charAt(indiceCaractere) - '0';
            if (somaPonderada % 2 == 1) {
                digito *= 2;
                if (digito > 9) {
                    digito -= 9;
                }
            }
            soma += digito;
        }
        assertEquals(0, soma % 10);
        assertEquals("  ", saida.substring(505, 507));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());
    }

    @Test
    void manualBatchBomRemainsAtSamePosition() {
        char[] linha = new char[300];
        Arrays.fill(linha, ' ');
        "10".getChars(0, 2, linha, 0);
        "000123456789".getChars(0, 12, linha, 2);
        linha[14] = '1';
        "000052998224725".getChars(0, 15, linha, 15);
        String texto = "\uFEFF" + new String(linha) + "\r\n";
        var entrada = new Sanitizer.Input("BATCH", null, "santander-emissao-propostas", "UTF-8",
                Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)));
        var resultado = tool.sanitize(new Sanitizer.Request(List.of(entrada), null));
        assertTrue(new String(bytes(resultado), StandardCharsets.UTF_8).startsWith("\uFEFF10"));
        outside(texto.getBytes(StandardCharsets.UTF_8), bytes(resultado), resultado.files().get(0).edits());
    }
}
