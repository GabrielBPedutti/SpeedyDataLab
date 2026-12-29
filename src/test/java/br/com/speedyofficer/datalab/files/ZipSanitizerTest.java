package br.com.speedyofficer.datalab.files;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.TaxDocument;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.sanitization.ObservationPolicy;
import br.com.speedyofficer.datalab.support.ZipFixture;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class ZipSanitizerTest extends ZipFixture {

    private static final String CONFIRMATION = "<Envelope><Body><ConfPropostaSantanderResponse><dsSaida>"
            + "<Documento>\r\n<NumeroDocumento>000001</NumeroDocumento>"
            + "<Automovel><CONDUTORES><Nome>Pessoa Fictícia</Nome></CONDUTORES></Automovel>"
            + "<Parcelas><DescCobrancaParc>Cartão de crédito</DescCobrancaParc>"
            + "<DescTipoPagto>Cartão de crédito- Plano 12 x</DescTipoPagto></Parcelas>"
            + "<ErroMsg><MsgDescricao>Documento Off-Line com Divergencia nos dados de Vistoria Previa (Nao Necessita)"
            + "</MsgDescricao></ErroMsg>\r\n</Documento></dsSaida></ConfPropostaSantanderResponse></Body></Envelope>";

    @Test
    void linkedQuotationAndConfirmationKeepReferencesAndShareDocumentReplacement() throws Exception {
        String documento = "<NumeroDocumento>000001</NumeroDocumento><NumCotacaoExterno>000002</NumCotacaoExterno>"
                + "<Cliente><CPFCNPJ>52998224725</CPFCNPJ></Cliente>";
        String cotacao = "<Envelope><Body><CalcularCotacaoSantanderResponse><dsSaida><Documento>\r\n"
                + documento + "<ErroMsg><MsgDescricao>Ajuste de IS da Cobertura Adicional Guincho Sem Limite KM"
                + "  (0001). De   0,00 Para  1.000,00</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></CalcularCotacaoSantanderResponse></Body></Envelope>";
        String confirmacao = CONFIRMATION.replace("<NumeroDocumento>000001</NumeroDocumento>", documento);
        String arquivoCompactado = zip(Map.of("calculo.xml", utf8(cotacao), "proposta.xml", utf8(confirmacao)));
        var inspecao = tool.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado));
        assertEquals(2, inspecao.entries().size());
        var resultado = tool.sanitize(new ZipSanitizer.Request(arquivoCompactado, null, null, null, true));
        assertFalse(resultado.partial());
        var arquivos = unzip(resultado.contentBase64());
        String sanitizado = new String(arquivos.get("calculo.xml"), StandardCharsets.UTF_8);
        String cpf = sanitizado.substring(sanitizado.indexOf("<CPFCNPJ>") + "<CPFCNPJ>".length(),
                sanitizado.indexOf("</CPFCNPJ>"));
        assertNotEquals("52998224725", cpf);
        assertTrue(cpf.matches("[0-9]{11}"));
        assertEquals(cotacao.replace("52998224725", cpf), sanitizado);
        assertTrue(new String(arquivos.get("proposta.xml"), StandardCharsets.UTF_8)
                .contains(documento.replace("52998224725", cpf)));
    }

    @Test
    void confirmationPreservesPaymentAndNoticesOutsideNameEdit() throws Exception {
        String arquivoCompactado = zip(Map.of("resposta.xml", utf8(CONFIRMATION)));
        var entrada = tool.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado)).entries().get(0);
        assertEquals("ACHDI-SOAP-ConfPropostaSantanderResponse", entrada.contract());
        var resultado = tool.sanitize(new ZipSanitizer.Request(arquivoCompactado, null, null, null, true));
        assertFalse(resultado.partial());
        String saida = new String(unzip(resultado.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8);
        assertFalse(saida.contains("Pessoa Fictícia"));
        assertEquals(CONFIRMATION, saida.replaceFirst("<Nome>[^<]+</Nome>", "<Nome>Pessoa Fictícia</Nome>"));
        int inicio = utf8(CONFIRMATION.substring(0, CONFIRMATION.indexOf("Pessoa Fictícia"))).length;
        int fim = inicio + utf8("Pessoa Fictícia").length;
        assertFalse(resultado.edits().isEmpty());

        for (var edicao : resultado.edits()) {
            assertTrue(edicao.startByte() >= inicio && edicao.endByte() <= fim);
        }
    }

    @Test
    void confirmationBlocksAttachmentsUnknownTextAndUnclassifiedFields() throws Exception {
        for (String corpo : List.of(
                CONFIRMATION.replace("<Parcelas>", "<PDF>JVBERi0xLjQ=</PDF><Parcelas>"),
                CONFIRMATION.replace("<Nome>", "<DataNasc>01/01/1980</DataNasc><Nome>"),
                CONFIRMATION.replace("Plano 12 x", "Plano 13 x"),
                CONFIRMATION.replace("Plano 12 x", "Plano 1 x Pessoa Fictícia"),
                CONFIRMATION.replace("(Nao Necessita)", "(Nao Necessita) Pessoa Fictícia"),
                CONFIRMATION.replace("<Parcelas>", "<CampoNovo>texto</CampoNovo><Parcelas>"))) {
            String arquivoCompactado = zip(Map.of("resposta.xml", utf8(corpo)));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(arquivoCompactado, null, null, null, true)));
        }
    }

    @Test
    void conflictingConfirmationEncodingReportsOriginAndBlocksExport() throws Exception {
        String corpo = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + CONFIRMATION;
        String arquivoCompactado = zip(Map.of("resposta.xml", corpo.getBytes(Charset.forName("windows-1252"))));
        var entrada = tool.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado)).entries().get(0);
        assertNull(entrada.encoding());
        assertTrue(entrada.diagnostic().contains("codificação declarada"));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(arquivoCompactado, null, null, null, true)));
    }

    @Test
    void recognizesJavaQuotationFieldsAndSanitizesSocialNameWithoutChangingDiscounts() throws Exception {
        String entrada = "{\"nomeSeguradora\":\"SA\",\"PostBackUrl\":\"\",\"NomeSegurado\":\"Pessoa Original\",\"NomeSocialSegurado\":\"Pessoa Social\",\"DescontoContaCorrentePercentual\":12,\"DescontoContaCorrentePremio\":1500}";
        String arquivoCompactado = zip(Map.of("cotacao.json", utf8(entrada)));
        var detectado = tool.inspect(new ZipSanitizer.InspectRequest(arquivoCompactado)).entries().get(0);
        assertEquals("ACHDI-CotacaoRequest", detectado.contract());
        var resultado = tool.sanitize(new ZipSanitizer.Request(arquivoCompactado, null, null, null, true, null, true));
        var conteudo = Catalog.JSON.readTree(unzip(resultado.contentBase64()).get("cotacao.json"));
        assertFalse(conteudo.path("NomeSocialSegurado").asText().equals("Pessoa Social"));
        assertEquals(12, conteudo.path("DescontoContaCorrentePercentual").asInt());
        assertEquals(1500, conteudo.path("DescontoContaCorrentePremio").asInt());
        assertEquals("SANITIZED", resultado.entries().get(0).action());
    }

    @Test
    void prefersCompleteProposalContractOverLegacyRootFieldMatch() throws Exception {
        String entrada = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"52998224725\",\"TipoContrato05\":\"1\",\"TipoPessoa10\":\"1\",\"NomeSocialSegurado10\":\"Pessoa Social\",\"TelefoneContato22\":999999999}";
        var detectado = tool.inspect(new ZipSanitizer.InspectRequest(zip(Map.of("proposta.json", utf8(entrada)))))
                .entries()
                .get(0);
        assertEquals("AC-PropostaRequest", detectado.contract());
        assertEquals(List.of("AC-PropostaRequest"), detectado.candidates());
        var resultado = tool.sanitize(new ZipSanitizer.Request(zip(Map.of("proposta.json", utf8(entrada))), null,
                null, null,
                true, null, true));
        var conteudo = Catalog.JSON.readTree(unzip(resultado.contentBase64()).get("proposta.json"));
        assertTrue(conteudo.path("TelefoneContato22").isIntegralNumber());
        assertEquals(9, conteudo.path("TelefoneContato22").asText().length());
        assertNotEquals(999999999, conteudo.path("TelefoneContato22").asLong());
    }

    @Test
    void resolvesParcelLayoutByInsurerHeaderAndKeepsOtherInsurersAmbiguous() throws Exception {
        var layout = catalog.layout("SA-TProcessamentoTipado1589Parcela");
        var linhas = new ArrayList<String>();

        for (String codigo : List.of("HE", "P2", "TR")) {
            var registro = java.util.stream.StreamSupport.stream(layout.path("registros").spliterator(), false)
                    .filter(registroCatalogo -> registroCatalogo.path("codigo").asText().equals(codigo))
                    .findFirst()
                    .orElseThrow();
            int largura = java.util.stream.StreamSupport.stream(registro.path("campos").spliterator(), false)
                    .mapToInt(campoCatalogo -> campoCatalogo.path("fim").asInt())
                    .max()
                    .orElseThrow();
            String linha = codigo + "0".repeat(largura - 2);
            if (codigo.equals("HE")) {
                linha = linha.substring(0, 10) + "0000001589" + linha.substring(20);
            }
            linhas.add(linha);
        }

        String corpo = String.join("\r\n", linhas);
        var detectado = tool.inspect(new ZipSanitizer.InspectRequest(zip(Map.of("parcelas.txt", utf8(corpo)))))
                .entries()
                .get(0);
        assertEquals("SA-TProcessamentoTipado1589Parcela", detectado.layout());
        var entrada = tool.inspect(new ZipSanitizer.InspectRequest(
                zip(Map.of("parcelas.txt", utf8(corpo.replace("0000001589", "0000006572")))))).entries().get(0);
        assertEquals("ACHDI-TProcessamentoTipado6572Parcela", entrada.layout());
        var outro = tool.inspect(new ZipSanitizer.InspectRequest(
                zip(Map.of("parcelas.txt", utf8(corpo.replace("0000001589", "0000009999")))))).entries().get(0);
        assertNull(outro.layout());
        assertTrue(outro.candidates().size() > 1);
    }

    @Test
    void rejectsUnsupportedAndPolicyRejectedFilesEvenWithLegacyFlag() throws Exception {
        var arquivos = new LinkedHashMap<String, byte[]>();
        arquivos.put("pasta/proposta.xml", utf8(
                "<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>"));
        arquivos.put("pasta/desconhecido.bin", new byte[] { 0, -1, 2 });
        arquivos.put("pasta/sem-politica.xml",
                utf8("<xmlEntrada><campoDesconhecido>Original</campoDesconhecido></xmlEntrada>"));
        for (boolean legado : List.of(true, false)) {
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(zip(arquivos), null, null, null, true, null, legado)));
            var desconhecido = Map.of("unknown.xml", arquivos.get("pasta/sem-politica.xml"));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(zip(desconhecido), null, null, null, true, null,
                            legado)));
        }
    }

    @Test
    void legacyWindows1252RequiresKnownSoapAndNoContradictoryDeclaration() throws Exception {
        String corpo = "<Envelope><Body><ConfPropostaSantander><dsEntrada><Documento><ParcelasCartao><NomPortador>José Original</NomPortador></ParcelasCartao></Documento></dsEntrada></ConfPropostaSantander></Body></Envelope>";
        var cp1252 = java.nio.charset.Charset.forName("windows-1252");
        String entrada = zip(Map.of("legado.xml", corpo.getBytes(cp1252)));
        var entradaInspecionada = tool.inspect(new ZipSanitizer.InspectRequest(entrada)).entries().get(0);
        assertEquals("windows-1252", entradaInspecionada.encoding());
        assertEquals("ACHDI-SOAP-ConfPropostaSantander", entradaInspecionada.contract());
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada, null, null, null, true, null, true));
        String saida = new String(unzip(resultado.contentBase64()).values().iterator().next(), cp1252);
        assertFalse(saida.contains("José Original"));
        assertTrue(saida.startsWith("<Envelope><Body>"));

        for (String desconhecido : new String[] { "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + corpo,
                corpo.replace("NomPortador", "CampoDesconhecido") }) {
            var rejeitado = tool
                    .inspect(new ZipSanitizer.InspectRequest(zip(Map.of("arquivo.xml", desconhecido.getBytes(cp1252)))))
                    .entries()
                    .get(0);
            assertNull(rejeitado.encoding());
        }
    }

    byte[] utf8(String texto) {
        return texto.getBytes(StandardCharsets.UTF_8);
    }

    ZipSanitizer.Choice json(int indice) {
        return new ZipSanitizer.Choice(indice, "JSON", "UTF-8", "CotacaoRequest", null, false);
    }

    @Test
    void recognizesObservationAndAllowsExplicitWholeTextRemoval() throws Exception {
        String texto = "Proposta Transmitida", entrada = zip(Map.of("observacao.xml", utf8(texto)));
        var entradaInspecionada = tool.inspect(new ZipSanitizer.InspectRequest(entrada)).entries().get(0);
        assertEquals("TEXT", entradaInspecionada.format());
        assertEquals(ObservationPolicy.CONTRACT, entradaInspecionada.contract());
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada, null, null, null, false));
        assertEquals(texto,
                new String(unzip(resultado.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8));
        var limpo = tool.sanitize(new ZipSanitizer.Request(entrada,
                List.of(new ZipSanitizer.Choice(1, "TEXT", "UTF-8", "TEXT-Clear", null, false)), null, null, false));
        assertFalse(new String(unzip(limpo.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8)
                .contains(texto));
    }

    @Test
    void disguisedJsonAndXmlShareValidDocumentSubstitutionAndAnonymousHierarchy() throws Exception {
        var arquivos = new LinkedHashMap<String, byte[]>();
        arquivos.put("123\\transacoes\\request.html",
                utf8("{\"NomeSegurado\":\"Pessoa Original\",\"NumeroDocumento\":\"52998224725\"}"));
        arquivos.put("123/saida.xml", utf8(
                "<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>"));
        String entrada = zip(arquivos);
        var inventario = tool.inspect(new ZipSanitizer.InspectRequest(entrada));
        assertEquals("123/transacoes/request.html", inventario.entries().get(0).path());
        assertEquals("JSON", inventario.entries().get(0).format());
        assertEquals("XML", inventario.entries().get(1).format());
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada, List.of(json(1)), null, null, false));
        var saidas = unzip(resultado.contentBase64());
        assertEquals(Set.of("pasta-1/pasta-2/arquivo-1.json", "pasta-1/arquivo-2.xml"), saidas.keySet());
        String json = new String(saidas.get("pasta-1/pasta-2/arquivo-1.json"), StandardCharsets.UTF_8),
                xml = new String(saidas.get("pasta-1/arquivo-2.xml"), StandardCharsets.UTF_8);
        String cpf = Catalog.JSON.readTree(json).path("NumeroDocumento").asText();
        assertTrue(TaxDocument.validCpf(cpf));
        assertNotEquals("52998224725", cpf);
        assertTrue(xml.contains(cpf));
        assertFalse(xml.contains("Pessoa Original"));
        assertFalse(resultado.partial());
        assertFalse(Catalog.JSON.writeValueAsString(resultado).contains("52998224725"));
    }

    @Test
    void unknownTextIsBlockedOrExplicitlyExcludedWithPartialResult() throws Exception {
        var arquivos = new LinkedHashMap<String, byte[]>();
        arquivos.put("logs/stacktrace.txt", utf8("Pessoa Original senha=secreto"));
        arquivos.put("json.txt", utf8("{\"NomeSegurado\":\"Pessoa Original\"}"));
        String entrada = zip(arquivos);
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(entrada, List.of(json(2)), null, null, false)));
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada,
                List.of(new ZipSanitizer.Choice(1, null, null, null, null, true), json(2)), null, null, false));
        assertTrue(resultado.partial());
        assertEquals(1, unzip(resultado.contentBase64()).size());
        assertTrue(resultado.report().stream().allMatch(alteracao -> alteracao.file() == 2));
        assertFalse(Catalog.JSON.writeValueAsString(resultado).contains("secreto"));
    }

    @Test
    void rejectsTraversalAbsoluteNamesAndNormalizedDuplicates() throws Exception {
        for (String nome : List.of("../private.json", "C:\\private.json", "/private.json", "a/./b", "a//b", "a/../b")) {
            String entrada = zip(Map.of(nome, utf8("{}")));
            assertThrows(IllegalArgumentException.class, () -> tool.inspect(new ZipSanitizer.InspectRequest(entrada)),
                    nome);
        }

        var nomes = new LinkedHashMap<String, byte[]>();
        nomes.put("a\\b.txt", new byte[0]);
        nomes.put("a/b.txt", new byte[0]);
        String entrada = zip(nomes);
        assertThrows(IllegalArgumentException.class, () -> tool.inspect(new ZipSanitizer.InspectRequest(entrada)));
    }

    @Test
    void readsBeyondFormerSizeAndEntryCountCaps() throws Exception {
        String grande = zip(Map.of("data.txt", new byte[16_000_001]));
        assertEquals(16_000_001, tool.inspect(new ZipSanitizer.InspectRequest(grande)).entries().get(0).size());
        var arquivos = new LinkedHashMap<String, byte[]>();

        for (int indice = 0; indice < 201; indice++) {
            arquivos.put(indice + ".txt", new byte[0]);
        }

        String entrada = zip(arquivos);
        assertEquals(201, tool.inspect(new ZipSanitizer.InspectRequest(entrada)).entries().size());
        assertEquals(201, tool.sanitize(new ZipSanitizer.Request(entrada, null, null, null, false)).entries().size());
    }

    @Test
    void readsLegacyNamesAndHonorsChecksumVerifiedUnicodePaths() throws Exception {
        String nomeBruto = "cotacao.txt", unicode = "cotação.xml";
        byte[] nomeOriginal = nomeBruto.getBytes(ZipNames.LEGACY);
        var crc = new CRC32();
        crc.update(nomeOriginal);
        byte[] bytesUnicode = unicode.getBytes(StandardCharsets.UTF_8);
        var adicional = java.nio.ByteBuffer.allocate(9 + bytesUnicode.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        adicional.putShort((short) 0x7075)
                .putShort((short) (5 + bytesUnicode.length))
                .put((byte) 1)
                .putInt((int) crc.getValue())
                .put(bytesUnicode);
        var bytesDeSaida = new ByteArrayOutputStream();

        try (var zip = new ZipOutputStream(bytesDeSaida, ZipNames.LEGACY)) {
            var entradaZip = new ZipEntry(nomeBruto);
            entradaZip.setExtra(adicional.array());
            zip.putNextEntry(entradaZip);
            zip.write(utf8("<xmlEntrada/>"));
            zip.closeEntry();
        }

        String entrada = Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray());
        assertEquals(unicode, tool.inspect(new ZipSanitizer.InspectRequest(entrada)).entries().get(0).path());
        assertTrue(ZipSanitizer.readEntries(entrada).containsKey(unicode));
        bytesDeSaida = new ByteArrayOutputStream();

        try (var zip = new ZipOutputStream(bytesDeSaida, ZipNames.LEGACY)) {
            zip.putNextEntry(new ZipEntry("café.txt"));
            zip.closeEntry();
        }
        assertEquals("café.txt",
                tool.inspect(new ZipSanitizer.InspectRequest(Base64.getEncoder().encodeToString(bytesDeSaida.toByteArray())))
                        .entries()
                        .get(0)
                        .path());
    }

    @Test
    void detectsDeclaredLatinEncodingAndRequiresSelectionWithoutDeclaration() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"windows-1252\"?><xmlEntrada><nomeRazaoSocial10>João Original</nomeRazaoSocial10></xmlEntrada>";
        String entrada = zip(Map.of("payload.txt", xml.getBytes(Charset.forName("windows-1252"))));
        assertEquals("windows-1252", tool.inspect(new ZipSanitizer.InspectRequest(entrada)).entries().get(0).encoding());
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada, null, null, null, true));
        assertTrue(unzip(resultado.contentBase64()).containsKey("payload.txt"));
        assertTrue(new String(unzip(resultado.contentBase64()).get("payload.txt"), Charset.forName("windows-1252"))
                .startsWith("<?xml version=\"1.0\" encoding=\"windows-1252\"?>"));
        assertTrue(resultado.warnings().stream().anyMatch(aviso -> aviso.contains("Caminhos originais")));
        String ambiguo = zip(Map.of("request.txt",
                "{\"NomeSegurado\":\"João Original\"}".getBytes(Charset.forName("windows-1252"))));
        assertNull(tool.inspect(new ZipSanitizer.InspectRequest(ambiguo)).entries().get(0).encoding());
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(ambiguo, null, null, null, false)));
        var manual = tool.sanitize(new ZipSanitizer.Request(ambiguo,
                List.of(new ZipSanitizer.Choice(1, "JSON", "windows-1252", "CotacaoRequest", null, false)), null, null,
                false));
        assertFalse(
                new String(unzip(manual.contentBase64()).values().iterator().next(), Charset.forName("windows-1252"))
                        .contains("Original"));
    }

    @Test
    void preservesUtf8BomAndEmptyEntriesAndRejectsFalseEmpty() throws Exception {
        byte[] payload = utf8("\ufeff{\"NomeSegurado\":\"Pessoa Original\"}");
        var arquivos = new LinkedHashMap<String, byte[]>();
        arquivos.put("request.txt", payload);
        arquivos.put("empty.xml", new byte[0]);
        String entrada = zip(arquivos);
        var saida = unzip(
                tool.sanitize(new ZipSanitizer.Request(entrada, List.of(json(1)), null, null, false)).contentBase64());
        assertEquals(0xef, saida.get("arquivo-1.json")[0] & 255);
        assertEquals(0, saida.get("arquivo-2.txt").length);
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new ZipSanitizer.Request(entrada,
                List.of(new ZipSanitizer.Choice(1, "EMPTY", null, null, null, false)), null, null, false)));
    }

    @Test
    void batchKeepsWidthsAndTerminatorsAndSharesCpfWithJson() throws Exception {
        var especificacao = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false, null,
                null, null);
        var pacote = new Generator(catalog).generate(especificacao);
        var artefato = pacote.artifacts().get(0);
        String cpf = pacote.resolved().get("cpf").toString();
        var arquivos = new LinkedHashMap<String, byte[]>();
        arquivos.put("99300007/AC_proposta_tipada.xml", Base64.getDecoder().decode(artefato.contentBase64()));
        arquivos.put("99300007/request.txt", utf8("{\"NumeroDocumento\":\"" + cpf + "\"}"));
        String entrada = zip(arquivos);
        var inventario = tool.inspect(new ZipSanitizer.InspectRequest(entrada));
        assertEquals("BATCH", inventario.entries().get(0).format());
        var resultado = tool.sanitize(new ZipSanitizer.Request(entrada,
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, "SA-TProcesso", false), json(2)), null, null,
                false));
        var saida = unzip(resultado.contentBase64());
        String batch = new String(saida.get("pasta-1/arquivo-1.txt"), StandardCharsets.UTF_8);
        String cpfNovo = Catalog.JSON.readTree(saida.get("pasta-1/arquivo-2.json")).path("NumeroDocumento").asText();
        assertTrue(batch.contains(cpfNovo));
        assertEquals(Base64.getDecoder().decode(artefato.contentBase64()).length,
                saida.get("pasta-1/arquivo-1.txt").length);
        assertTrue(batch.endsWith("\r\n"));
    }

    @Test
    void xmlAndJsonWithoutPolicyCannotBeExportedAndNestedZipIsUnsupported() throws Exception {
        for (var itemDoMapa : Map
                .of("bad.xml", "<secret>Pessoa Original</secret>", "bad.json", "{\"secret\":\"Pessoa Original\"}")
                .entrySet()) {
            String entrada = zip(Map.of(itemDoMapa.getKey(), utf8(itemDoMapa.getValue())));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(entrada, null, null, null, false)));
        }

        String aninhado = zip(Map.of("inner.zip", Base64.getDecoder().decode(zip(Map.of("x.txt", utf8("secret"))))));
        assertEquals("UNSUPPORTED", tool.inspect(new ZipSanitizer.InspectRequest(aninhado)).entries().get(0).format());
    }
}
