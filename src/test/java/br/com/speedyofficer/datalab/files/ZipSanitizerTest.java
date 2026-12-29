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
        String document = "<NumeroDocumento>000001</NumeroDocumento><NumCotacaoExterno>000002</NumCotacaoExterno>"
                + "<Cliente><CPFCNPJ>52998224725</CPFCNPJ></Cliente>";
        String quotation = "<Envelope><Body><CalcularCotacaoSantanderResponse><dsSaida><Documento>\r\n"
                + document + "<ErroMsg><MsgDescricao>Ajuste de IS da Cobertura Adicional Guincho Sem Limite KM"
                + "  (0001). De   0,00 Para  1.000,00</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></CalcularCotacaoSantanderResponse></Body></Envelope>";
        String confirmation = CONFIRMATION.replace("<NumeroDocumento>000001</NumeroDocumento>", document);
        String archive = zip(Map.of("calculo.xml", utf8(quotation), "proposta.xml", utf8(confirmation)));
        var inspection = tool.inspect(new ZipSanitizer.InspectRequest(archive));
        assertEquals(2, inspection.entries().size());
        var result = tool.sanitize(new ZipSanitizer.Request(archive, null, null, null, true));
        assertFalse(result.partial());
        var files = unzip(result.contentBase64());
        String sanitized = new String(files.get("calculo.xml"), StandardCharsets.UTF_8);
        String cpf = sanitized.substring(sanitized.indexOf("<CPFCNPJ>") + "<CPFCNPJ>".length(),
                sanitized.indexOf("</CPFCNPJ>"));
        assertNotEquals("52998224725", cpf);
        assertTrue(cpf.matches("[0-9]{11}"));
        assertEquals(quotation.replace("52998224725", cpf), sanitized);
        assertTrue(new String(files.get("proposta.xml"), StandardCharsets.UTF_8)
                .contains(document.replace("52998224725", cpf)));
    }

    @Test
    void confirmationPreservesPaymentAndNoticesOutsideNameEdit() throws Exception {
        String archive = zip(Map.of("resposta.xml", utf8(CONFIRMATION)));
        var entry = tool.inspect(new ZipSanitizer.InspectRequest(archive)).entries().get(0);
        assertEquals("ACHDI-SOAP-ConfPropostaSantanderResponse", entry.contract());
        var result = tool.sanitize(new ZipSanitizer.Request(archive, null, null, null, true));
        assertFalse(result.partial());
        String output = new String(unzip(result.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8);
        assertFalse(output.contains("Pessoa Fictícia"));
        assertEquals(CONFIRMATION, output.replaceFirst("<Nome>[^<]+</Nome>", "<Nome>Pessoa Fictícia</Nome>"));
        int start = utf8(CONFIRMATION.substring(0, CONFIRMATION.indexOf("Pessoa Fictícia"))).length;
        int end = start + utf8("Pessoa Fictícia").length;
        assertFalse(result.edits().isEmpty());
        for (var edit : result.edits()) {
            assertTrue(edit.startByte() >= start && edit.endByte() <= end);
        }
    }

    @Test
    void confirmationBlocksAttachmentsUnknownTextAndUnclassifiedFields() throws Exception {
        for (String body : List.of(
                CONFIRMATION.replace("<Parcelas>", "<PDF>JVBERi0xLjQ=</PDF><Parcelas>"),
                CONFIRMATION.replace("<Nome>", "<DataNasc>01/01/1980</DataNasc><Nome>"),
                CONFIRMATION.replace("Plano 12 x", "Plano 13 x"),
                CONFIRMATION.replace("Plano 12 x", "Plano 1 x Pessoa Fictícia"),
                CONFIRMATION.replace("(Nao Necessita)", "(Nao Necessita) Pessoa Fictícia"),
                CONFIRMATION.replace("<Parcelas>", "<CampoNovo>texto</CampoNovo><Parcelas>"))) {
            String archive = zip(Map.of("resposta.xml", utf8(body)));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(archive, null, null, null, true)));
        }
    }

    @Test
    void conflictingConfirmationEncodingReportsOriginAndBlocksExport() throws Exception {
        String body = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + CONFIRMATION;
        String archive = zip(Map.of("resposta.xml", body.getBytes(Charset.forName("windows-1252"))));
        var entry = tool.inspect(new ZipSanitizer.InspectRequest(archive)).entries().get(0);
        assertNull(entry.encoding());
        assertTrue(entry.diagnostic().contains("codificação declarada"));
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(archive, null, null, null, true)));
    }

    @Test
    void recognizesJavaQuotationFieldsAndSanitizesSocialNameWithoutChangingDiscounts() throws Exception {
        String input = "{\"nomeSeguradora\":\"SA\",\"PostBackUrl\":\"\",\"NomeSegurado\":\"Pessoa Original\",\"NomeSocialSegurado\":\"Pessoa Social\",\"DescontoContaCorrentePercentual\":12,\"DescontoContaCorrentePremio\":1500}";
        String archive = zip(Map.of("cotacao.json", utf8(input)));
        var detected = tool.inspect(new ZipSanitizer.InspectRequest(archive)).entries().get(0);
        assertEquals("ACHDI-CotacaoRequest", detected.contract());
        var result = tool.sanitize(new ZipSanitizer.Request(archive, null, null, null, true, null, true));
        var content = Catalog.JSON.readTree(unzip(result.contentBase64()).get("cotacao.json"));
        assertFalse(content.path("NomeSocialSegurado").asText().equals("Pessoa Social"));
        assertEquals(12, content.path("DescontoContaCorrentePercentual").asInt());
        assertEquals(1500, content.path("DescontoContaCorrentePremio").asInt());
        assertEquals("SANITIZED", result.entries().get(0).action());
    }

    @Test
    void prefersCompleteProposalContractOverLegacyRootFieldMatch() throws Exception {
        String input = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"52998224725\",\"TipoContrato05\":\"1\",\"TipoPessoa10\":\"1\",\"NomeSocialSegurado10\":\"Pessoa Social\",\"TelefoneContato22\":999999999}";
        var detected = tool.inspect(new ZipSanitizer.InspectRequest(zip(Map.of("proposta.json", utf8(input)))))
                .entries()
                .get(0);
        assertEquals("AC-PropostaRequest", detected.contract());
        assertEquals(List.of("AC-PropostaRequest"), detected.candidates());
        var result = tool.sanitize(new ZipSanitizer.Request(zip(Map.of("proposta.json", utf8(input))), null, null, null,
                true, null, true));
        var content = Catalog.JSON.readTree(unzip(result.contentBase64()).get("proposta.json"));
        assertTrue(content.path("TelefoneContato22").isIntegralNumber());
        assertEquals(9, content.path("TelefoneContato22").asText().length());
        assertNotEquals(999999999, content.path("TelefoneContato22").asLong());
    }

    @Test
    void resolvesParcelLayoutByInsurerHeaderAndKeepsOtherInsurersAmbiguous() throws Exception {
        var layout = catalog.layout("SA-TProcessamentoTipado1589Parcela");
        var lines = new ArrayList<String>();
        for (String code : List.of("HE", "P2", "TR")) {
            var record = java.util.stream.StreamSupport.stream(layout.path("registros").spliterator(), false)
                    .filter(r -> r.path("codigo").asText().equals(code))
                    .findFirst()
                    .orElseThrow();
            int width = java.util.stream.StreamSupport.stream(record.path("campos").spliterator(), false)
                    .mapToInt(f -> f.path("fim").asInt())
                    .max()
                    .orElseThrow();
            String line = code + "0".repeat(width - 2);
            if (code.equals("HE")) {
                line = line.substring(0, 10) + "0000001589" + line.substring(20);
            }
            lines.add(line);
        }
        String body = String.join("\r\n", lines);
        var detected = tool.inspect(new ZipSanitizer.InspectRequest(zip(Map.of("parcelas.txt", utf8(body)))))
                .entries()
                .get(0);
        assertEquals("SA-TProcessamentoTipado1589Parcela", detected.layout());
        var hdi = tool.inspect(new ZipSanitizer.InspectRequest(
                zip(Map.of("parcelas.txt", utf8(body.replace("0000001589", "0000006572")))))).entries().get(0);
        assertEquals("ACHDI-TProcessamentoTipado6572Parcela", hdi.layout());
        var other = tool.inspect(new ZipSanitizer.InspectRequest(
                zip(Map.of("parcelas.txt", utf8(body.replace("0000001589", "0000009999")))))).entries().get(0);
        assertNull(other.layout());
        assertTrue(other.candidates().size() > 1);
    }

    @Test
    void rejectsUnsupportedAndPolicyRejectedFilesEvenWithLegacyFlag() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        files.put("pasta/proposta.xml", utf8(
                "<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>"));
        files.put("pasta/desconhecido.bin", new byte[] { 0, -1, 2 });
        files.put("pasta/sem-politica.xml",
                utf8("<xmlEntrada><campoDesconhecido>Original</campoDesconhecido></xmlEntrada>"));
        for (boolean legacy : List.of(true, false)) {
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(zip(files), null, null, null, true, null, legacy)));
            var unknown = Map.of("unknown.xml", files.get("pasta/sem-politica.xml"));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(zip(unknown), null, null, null, true, null, legacy)));
        }
    }

    @Test
    void legacyWindows1252RequiresKnownSoapAndNoContradictoryDeclaration() throws Exception {
        String body = "<Envelope><Body><ConfPropostaSantander><dsEntrada><Documento><ParcelasCartao><NomPortador>José Original</NomPortador></ParcelasCartao></Documento></dsEntrada></ConfPropostaSantander></Body></Envelope>";
        var cp1252 = java.nio.charset.Charset.forName("windows-1252");
        String input = zip(Map.of("legado.xml", body.getBytes(cp1252)));
        var entry = tool.inspect(new ZipSanitizer.InspectRequest(input)).entries().get(0);
        assertEquals("windows-1252", entry.encoding());
        assertEquals("ACHDI-SOAP-ConfPropostaSantander", entry.contract());
        var result = tool.sanitize(new ZipSanitizer.Request(input, null, null, null, true, null, true));
        String output = new String(unzip(result.contentBase64()).values().iterator().next(), cp1252);
        assertFalse(output.contains("José Original"));
        assertTrue(output.startsWith("<Envelope><Body>"));
        for (String unknown : new String[] { "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + body,
                body.replace("NomPortador", "CampoDesconhecido") }) {
            var rejected = tool
                    .inspect(new ZipSanitizer.InspectRequest(zip(Map.of("arquivo.xml", unknown.getBytes(cp1252)))))
                    .entries()
                    .get(0);
            assertNull(rejected.encoding());
        }
    }

    byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    ZipSanitizer.Choice json(int index) {
        return new ZipSanitizer.Choice(index, "JSON", "UTF-8", "CotacaoRequest", null, false);
    }

    @Test
    void recognizesObservationAndAllowsExplicitWholeTextRemoval() throws Exception {
        String text = "Proposta Transmitida", input = zip(Map.of("observacao.xml", utf8(text)));
        var entry = tool.inspect(new ZipSanitizer.InspectRequest(input)).entries().get(0);
        assertEquals("TEXT", entry.format());
        assertEquals(ObservationPolicy.CONTRACT, entry.contract());
        var result = tool.sanitize(new ZipSanitizer.Request(input, null, null, null, false));
        assertEquals(text,
                new String(unzip(result.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8));
        var cleared = tool.sanitize(new ZipSanitizer.Request(input,
                List.of(new ZipSanitizer.Choice(1, "TEXT", "UTF-8", "TEXT-Clear", null, false)), null, null, false));
        assertFalse(new String(unzip(cleared.contentBase64()).values().iterator().next(), StandardCharsets.UTF_8)
                .contains(text));
    }

    @Test
    void disguisedJsonAndXmlShareValidDocumentSubstitutionAndAnonymousHierarchy() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        files.put("123\\transacoes\\request.html",
                utf8("{\"NomeSegurado\":\"Pessoa Original\",\"NumeroDocumento\":\"52998224725\"}"));
        files.put("123/saida.xml", utf8(
                "<xmlEntrada><nomeRazaoSocial10>Pessoa Original</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>"));
        String input = zip(files);
        var inventory = tool.inspect(new ZipSanitizer.InspectRequest(input));
        assertEquals("123/transacoes/request.html", inventory.entries().get(0).path());
        assertEquals("JSON", inventory.entries().get(0).format());
        assertEquals("XML", inventory.entries().get(1).format());
        var result = tool.sanitize(new ZipSanitizer.Request(input, List.of(json(1)), null, null, false));
        var outputs = unzip(result.contentBase64());
        assertEquals(Set.of("pasta-1/pasta-2/arquivo-1.json", "pasta-1/arquivo-2.xml"), outputs.keySet());
        String json = new String(outputs.get("pasta-1/pasta-2/arquivo-1.json"), StandardCharsets.UTF_8),
                xml = new String(outputs.get("pasta-1/arquivo-2.xml"), StandardCharsets.UTF_8);
        String cpf = Catalog.JSON.readTree(json).path("NumeroDocumento").asText();
        assertTrue(TaxDocument.validCpf(cpf));
        assertNotEquals("52998224725", cpf);
        assertTrue(xml.contains(cpf));
        assertFalse(xml.contains("Pessoa Original"));
        assertFalse(result.partial());
        assertFalse(Catalog.JSON.writeValueAsString(result).contains("52998224725"));
    }

    @Test
    void unknownTextIsBlockedOrExplicitlyExcludedWithPartialResult() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        files.put("logs/stacktrace.txt", utf8("Pessoa Original senha=secreto"));
        files.put("json.txt", utf8("{\"NomeSegurado\":\"Pessoa Original\"}"));
        String input = zip(files);
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(input, List.of(json(2)), null, null, false)));
        var result = tool.sanitize(new ZipSanitizer.Request(input,
                List.of(new ZipSanitizer.Choice(1, null, null, null, null, true), json(2)), null, null, false));
        assertTrue(result.partial());
        assertEquals(1, unzip(result.contentBase64()).size());
        assertTrue(result.report().stream().allMatch(c -> c.file() == 2));
        assertFalse(Catalog.JSON.writeValueAsString(result).contains("secreto"));
    }

    @Test
    void rejectsTraversalAbsoluteNamesAndNormalizedDuplicates() throws Exception {
        for (String name : List.of("../private.json", "C:\\private.json", "/private.json", "a/./b", "a//b", "a/../b")) {
            String input = zip(Map.of(name, utf8("{}")));
            assertThrows(IllegalArgumentException.class, () -> tool.inspect(new ZipSanitizer.InspectRequest(input)),
                    name);
        }
        var names = new LinkedHashMap<String, byte[]>();
        names.put("a\\b.txt", new byte[0]);
        names.put("a/b.txt", new byte[0]);
        String input = zip(names);
        assertThrows(IllegalArgumentException.class, () -> tool.inspect(new ZipSanitizer.InspectRequest(input)));
    }

    @Test
    void readsBeyondFormerSizeAndEntryCountCaps() throws Exception {
        String large = zip(Map.of("data.txt", new byte[16_000_001]));
        assertEquals(16_000_001, tool.inspect(new ZipSanitizer.InspectRequest(large)).entries().get(0).size());
        var files = new LinkedHashMap<String, byte[]>();
        for (int i = 0; i < 201; i++) {
            files.put(i + ".txt", new byte[0]);
        }
        String input = zip(files);
        assertEquals(201, tool.inspect(new ZipSanitizer.InspectRequest(input)).entries().size());
        assertEquals(201, tool.sanitize(new ZipSanitizer.Request(input, null, null, null, false)).entries().size());
    }

    @Test
    void readsLegacyNamesAndHonorsChecksumVerifiedUnicodePaths() throws Exception {
        String rawName = "cotacao.txt", unicode = "cotação.xml";
        byte[] originalName = rawName.getBytes(ZipNames.LEGACY);
        var crc = new CRC32();
        crc.update(originalName);
        byte[] unicodeBytes = unicode.getBytes(StandardCharsets.UTF_8);
        var extra = java.nio.ByteBuffer.allocate(9 + unicodeBytes.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        extra.putShort((short) 0x7075)
                .putShort((short) (5 + unicodeBytes.length))
                .put((byte) 1)
                .putInt((int) crc.getValue())
                .put(unicodeBytes);
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out, ZipNames.LEGACY)) {
            var e = new ZipEntry(rawName);
            e.setExtra(extra.array());
            zip.putNextEntry(e);
            zip.write(utf8("<xmlEntrada/>"));
            zip.closeEntry();
        }
        String input = Base64.getEncoder().encodeToString(out.toByteArray());
        assertEquals(unicode, tool.inspect(new ZipSanitizer.InspectRequest(input)).entries().get(0).path());
        assertTrue(ZipSanitizer.readEntries(input).containsKey(unicode));
        out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out, ZipNames.LEGACY)) {
            zip.putNextEntry(new ZipEntry("café.txt"));
            zip.closeEntry();
        }
        assertEquals("café.txt",
                tool.inspect(new ZipSanitizer.InspectRequest(Base64.getEncoder().encodeToString(out.toByteArray())))
                        .entries()
                        .get(0)
                        .path());
    }

    @Test
    void detectsDeclaredLatinEncodingAndRequiresSelectionWithoutDeclaration() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"windows-1252\"?><xmlEntrada><nomeRazaoSocial10>João Original</nomeRazaoSocial10></xmlEntrada>";
        String input = zip(Map.of("payload.txt", xml.getBytes(Charset.forName("windows-1252"))));
        assertEquals("windows-1252", tool.inspect(new ZipSanitizer.InspectRequest(input)).entries().get(0).encoding());
        var result = tool.sanitize(new ZipSanitizer.Request(input, null, null, null, true));
        assertTrue(unzip(result.contentBase64()).containsKey("payload.txt"));
        assertTrue(new String(unzip(result.contentBase64()).get("payload.txt"), Charset.forName("windows-1252"))
                .startsWith("<?xml version=\"1.0\" encoding=\"windows-1252\"?>"));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Caminhos originais")));
        String ambiguous = zip(Map.of("request.txt",
                "{\"NomeSegurado\":\"João Original\"}".getBytes(Charset.forName("windows-1252"))));
        assertNull(tool.inspect(new ZipSanitizer.InspectRequest(ambiguous)).entries().get(0).encoding());
        assertThrows(IllegalArgumentException.class,
                () -> tool.sanitize(new ZipSanitizer.Request(ambiguous, null, null, null, false)));
        var manual = tool.sanitize(new ZipSanitizer.Request(ambiguous,
                List.of(new ZipSanitizer.Choice(1, "JSON", "windows-1252", "CotacaoRequest", null, false)), null, null,
                false));
        assertFalse(
                new String(unzip(manual.contentBase64()).values().iterator().next(), Charset.forName("windows-1252"))
                        .contains("Original"));
    }

    @Test
    void preservesUtf8BomAndEmptyEntriesAndRejectsFalseEmpty() throws Exception {
        byte[] payload = utf8("\ufeff{\"NomeSegurado\":\"Pessoa Original\"}");
        var files = new LinkedHashMap<String, byte[]>();
        files.put("request.txt", payload);
        files.put("empty.xml", new byte[0]);
        String input = zip(files);
        var output = unzip(
                tool.sanitize(new ZipSanitizer.Request(input, List.of(json(1)), null, null, false)).contentBase64());
        assertEquals(0xef, output.get("arquivo-1.json")[0] & 255);
        assertEquals(0, output.get("arquivo-2.txt").length);
        assertThrows(IllegalArgumentException.class, () -> tool.sanitize(new ZipSanitizer.Request(input,
                List.of(new ZipSanitizer.Choice(1, "EMPTY", null, null, null, false)), null, null, false)));
    }

    @Test
    void batchKeepsWidthsAndTerminatorsAndSharesCpfWithJson() throws Exception {
        var spec = new Model.ScenarioSpec("SA", "BATCH", "RCF", List.of("EMISSAO"), 1, null, false, null, null, null);
        var bundle = new Generator(catalog).generate(spec);
        var a = bundle.artifacts().get(0);
        String cpf = bundle.resolved().get("cpf").toString();
        var files = new LinkedHashMap<String, byte[]>();
        files.put("99300007/AC_proposta_tipada.xml", Base64.getDecoder().decode(a.contentBase64()));
        files.put("99300007/request.txt", utf8("{\"NumeroDocumento\":\"" + cpf + "\"}"));
        String input = zip(files);
        var inventory = tool.inspect(new ZipSanitizer.InspectRequest(input));
        assertEquals("BATCH", inventory.entries().get(0).format());
        var result = tool.sanitize(new ZipSanitizer.Request(input,
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, "SA-TProcesso", false), json(2)), null, null,
                false));
        var out = unzip(result.contentBase64());
        String batch = new String(out.get("pasta-1/arquivo-1.txt"), StandardCharsets.UTF_8);
        String newCpf = Catalog.JSON.readTree(out.get("pasta-1/arquivo-2.json")).path("NumeroDocumento").asText();
        assertTrue(batch.contains(newCpf));
        assertEquals(Base64.getDecoder().decode(a.contentBase64()).length, out.get("pasta-1/arquivo-1.txt").length);
        assertTrue(batch.endsWith("\r\n"));
    }

    @Test
    void xmlAndJsonWithoutPolicyCannotBeExportedAndNestedZipIsUnsupported() throws Exception {
        for (var e : Map
                .of("bad.xml", "<secret>Pessoa Original</secret>", "bad.json", "{\"secret\":\"Pessoa Original\"}")
                .entrySet()) {
            String input = zip(Map.of(e.getKey(), utf8(e.getValue())));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.sanitize(new ZipSanitizer.Request(input, null, null, null, false)));
        }
        String nested = zip(Map.of("inner.zip", Base64.getDecoder().decode(zip(Map.of("x.txt", utf8("secret"))))));
        assertEquals("UNSUPPORTED", tool.inspect(new ZipSanitizer.InspectRequest(nested)).entries().get(0).format());
    }
}
