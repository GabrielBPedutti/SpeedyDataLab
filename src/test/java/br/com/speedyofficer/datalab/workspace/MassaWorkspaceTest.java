package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.catalog.Record13Layouts;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.storage.BundleStore;
import br.com.speedyofficer.datalab.support.ScenarioFixture;

import org.junit.jupiter.api.Test;
import java.nio.charset.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MassaWorkspaceTest {

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path temporary;
    final Catalog catalog = new Catalog();
    final MassaWorkspace service = new MassaWorkspace(catalog);

    private MassaWorkspace.Workspace carregar(String nome, String texto, String contrato) {
        var escolha = contrato == null ? null : List.of(new ZipSanitizer.Choice(1, null, null, contrato, null, false));
        return service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput(nome,
                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                null, null, null, null, null, false, true, escolha));
    }

    @Test
    void observationsLoadAndExportLiterallyWithOriginalName() {
        var massa = carregar("pasta/observacao.txt", "OK 200\r\n", null);
        assertEquals(1, massa.cases().size());
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null, List.of()));
        assertEquals("pasta/observacao.txt", resultado.files().get(0).name());
        assertEquals(massa.files().get(0).contentBase64(), resultado.files().get(0).contentBase64());
    }

    @Test
    void caseSelectionDoesNotFabricateMovementForAnObservation() {
        var massa = carregar("observacao.txt", "OK 200", null);
        assertEquals("ARQUIVO", massa.cases().get(0).movements().get(0).movement());
        var campo = massa.cases().get(0).movements().get(0).groups().get(0).fields().get(0);
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, massa.cases().get(0).id(),
                List.of(new MassaWorkspace.Edit(campo.id(), "OK 201"))));
        assertEquals("OK 201",
                new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8));
    }

    @Test
    void exportRejectsUnknownOrOutdatedFields() {
        var massa = carregar("observacao.txt", "OK 200", null);
        assertThrows(IllegalArgumentException.class, () -> service.export(
                new MassaWorkspace.ExportRequest(massa, null, List.of(new MassaWorkspace.Edit("made-up", "x")))));
        var anterior = new MassaWorkspace.Workspace(massa.files(), massa.cases(), massa.warnings(),
                massa.report(), "old", null);
        assertThrows(IllegalArgumentException.class,
                () -> service.export(new MassaWorkspace.ExportRequest(anterior, null, List.of())));
    }

    @Test
    void sanitizationFailuresNeverReturnOriginals() {
        assertThrows(IllegalArgumentException.class, () -> carregar("unknown.txt", "personal unknown contents", null));
    }

    @Test
    void everyExportContractLoadsAndNoEditExportKeepsEveryByte() throws Exception {
        var dadosFicticios = new MassaLoadParityTest();
        for (var perfil : new ExportContracts().profiles()) {
            String formato = perfil.path("format").asText(), identificador = perfil.path("id").asText();
            String texto = formato.equals("JSON") ? dadosFicticios.jsonFixture(perfil) : dadosFicticios.xmlFixture(perfil);
            var massa = carregar("massa." + (formato.equals("XML") ? "xml" : "json"), texto, identificador);
            var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null, List.of()));
            assertEquals(massa.files().get(0).contentBase64(), resultado.files().get(0).contentBase64(), identificador);
            assertFalse(massa.cases().isEmpty(), identificador);
        }
    }

    @Test
    void xmlSelfClosingFieldsCanBeEditedWithoutRewritingOtherBytes() {
        var massa = carregar("proposta.xml",
                "<xmlEntrada>\r\n<registro05><nomeSegurado>Célia</nomeSegurado><cidade/></registro05>\r\n</xmlEntrada>",
                null);
        var campoEditavel = massa.cases()
                .get(0)
                .movements()
                .get(0)
                .groups()
                .stream()
                .flatMap(grupo -> grupo.fields().stream())
                .filter(campo -> campo.name().equals("cidade"))
                .findFirst()
                .orElseThrow();
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null,
                List.of(new MassaWorkspace.Edit(campoEditavel.id(), "Cidade nova"))));
        String referencia = new String(Base64.getDecoder().decode(massa.files().get(0).contentBase64()),
                StandardCharsets.UTF_8),
                editado = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                        StandardCharsets.UTF_8);
        assertEquals(referencia.replace("<cidade/>", "<cidade>Cidade nova</cidade>"), editado);
    }

    @Test
    void everyBatchLayoutLoadsAndNoEditExportKeepsEveryByte() {
        for (var layout : catalog.layouts()) {
            String identificador = layout.path("nome").asText();
            StringBuilder dadosFicticios = new StringBuilder();
            Map<String, com.fasterxml.jackson.databind.JsonNode> registros = new LinkedHashMap<>();

            for (var registroCatalogo : layout.path("registros")) {
                registros.put(registroCatalogo.path("codigo").asText(), registroCatalogo);
            }

            for (var registro : registros.values()) {
                String codigo = registro.path("codigo").asText();
                int largura = 0;

                for (var campo : registro.path("campos")) {
                    largura = Math.max(largura, campo.path("fim").asInt());
                }
                if (codigo.length() != 2 && !RenewalDetails.supports(identificador)) {
                    continue;
                }

                String linha = codigo + " ".repeat(largura - codigo.length());
                if (RenewalDetails.supports(identificador)) {
                    linha = "012345678901" + " ".repeat(74);
                }
                if (Record13Layouts.supports(identificador) && codigo.equals("05")) {
                    char[] caracteres = linha.toCharArray();
                    "012345678901".getChars(0, 12, caracteres, 2);
                    caracteres[251] = '1';
                    linha = new String(caracteres);
                }
                if (Record13Layouts.supports(identificador) && codigo.equals("13")) {
                    linha = "13" + "012345678901" + " ".repeat(286);
                }
                dadosFicticios.append(linha).append("\r\n");
            }

            String origem = RenewalDetails.automatic(identificador)
                    ? "000000000000" + " ".repeat(74) + "\r\n" + "012345678901" + " ".repeat(74) + "\r\n"
                            + "9999999999990000003" + " ".repeat(67) + "\r\n"
                    : dadosFicticios.toString();
            String base64 = Base64.getEncoder().encodeToString(origem.getBytes(StandardCharsets.UTF_8));
            var escolha = new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, identificador, false);
            var massa = service
                    .load(new ScenarioImport.Request(List.of(new MassaImporter.FileInput("massa.txt", base64)), null,
                            null, null, null, null, false, true, List.of(escolha)));
            var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null, List.of()));
            assertEquals(massa.files().get(0).contentBase64(), resultado.files().get(0).contentBase64(), identificador);
        }
    }

    @Test
    void physicalXmlFieldsLinkAcrossSeparateFilesByProposal() {
        String primeiro = "<xmlEntrada><registro05><numeroProposta05>12345678901</numeroProposta05><nomeSegurado>Célia</nomeSegurado></registro05></xmlEntrada>";
        var entradas = List.of(
                new MassaImporter.FileInput("Passo 01/proposta.xml",
                        Base64.getEncoder().encodeToString(primeiro.getBytes(StandardCharsets.UTF_8))),
                new MassaImporter.FileInput("Passo 02/proposta.xml",
                        Base64.getEncoder().encodeToString(primeiro.getBytes(StandardCharsets.UTF_8))));
        var massa = service.load(new ScenarioImport.Request(entradas, null, "SA"));
        assertEquals(1, massa.cases().size());
        assertEquals(2, massa.cases().get(0).movements().size());
        assertEquals("12345678901", massa.cases().get(0).proposal());
    }

    @Test
    void selectedProposalCollectsEmissionRepeatedEndorsementsAndRenewal() {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("SA",
                List.of(dadosFicticios.move("emit", "EMISSAO", "XML", "SA", Map.of(), null),
                        dadosFicticios.move("end1", "ENDOSSO", "BATCH", "SA", Map.of(), "emit"),
                        dadosFicticios.move("end2", "ENDOSSO", "BATCH", "SA", Map.of(), "end1"),
                        dadosFicticios.move("renew", "RENOVACAO", "BATCH", "SA", Map.of(), "end2")));
        var arquivos = new ArrayList<MassaImporter.FileInput>();
        var entradas = new ArrayList<ZipSanitizer.Choice>();

        for (var artefato : pacote.artifacts()) {
            arquivos.add(new MassaImporter.FileInput(artefato.name(), artefato.contentBase64()));
            if (artefato.format().equals("BATCH")) {
                entradas.add(new ZipSanitizer.Choice(arquivos.size(), "BATCH", artefato.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
        }

        var massa = service
                .load(new ScenarioImport.Request(arquivos, null, "SA", null, null, null, false, true, entradas));
        assertEquals(1, massa.cases().size(),
                massa.cases()
                        .stream()
                        .map(caso -> caso.product() + ":" + caso.proposal() + ":" + caso.policy() + ":"
                                + caso.movements().stream().map(MassaWorkspace.Movement::movement).toList())
                        .toList()
                        .toString());
        var movimentos = massa.cases().get(0).movements();
        assertEquals(List.of("EMISSAO", "ENDOSSO", "ENDOSSO", "RENOVACAO"),
                movimentos.stream().map(MassaWorkspace.Movement::movement).toList());
        assertEquals(2, movimentos.get(0).files().size());
        var exportado = service
                .export(new MassaWorkspace.ExportRequest(massa, massa.cases().get(0).id(), List.of()));
        assertEquals(massa.files().size(), exportado.files().size());

        for (int indice = 0; indice < massa.files().size(); indice++) {
            assertEquals(massa.files().get(indice).contentBase64(), exportado.files().get(indice).contentBase64());
        }
    }

    @Test
    void carrierlessInspectionNeedsContextWithoutSanitizingAgain() {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("ACHDI",
                List.of(dadosFicticios.move("inspect", "VISTORIA", "JSON", "ACHDI", Map.of(), null)));
        var artefato = pacote.artifacts().get(0);
        var massa = service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("vistoria.json", artefato.contentBase64())), null, "SA"));
        assertEquals("", massa.cases().get(0).product());
        assertEquals("VISTORIA", massa.cases().get(0).movements().get(0).movement());
        assertThrows(IllegalArgumentException.class, () -> service.resolveContext(massa, "SA"));
        var resolvido = service.resolveContext(massa, "ACHDI");
        assertEquals("ACHDI", resolvido.cases().get(0).product());
        assertEquals(massa.files(), resolvido.files());
        assertEquals(massa.report(), resolvido.report());
        var exportado = service
                .export(new MassaWorkspace.ExportRequest(resolvido, resolvido.cases().get(0).id(), List.of()));
        assertEquals(massa.files().get(0).contentBase64(), exportado.files().get(0).contentBase64());
    }

    @Test
    void explicitCarrierCannotBeChangedByResolvingContext() {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("ACAllianz",
                List.of(dadosFicticios.move("quote", "COTACAO", "JSON", "ACAllianz", Map.of(), null)));
        var artefato = pacote.artifacts().get(0);
        var massa = service.load(new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("cotacao.json", artefato.contentBase64())), null, "SA"));
        assertEquals("ACAllianz", massa.cases().get(0).product());
        var resolvido = service.resolveContext(massa, "ACHDI");
        assertEquals("ACAllianz", resolvido.cases().get(0).product());
        assertEquals(massa.files(), resolvido.files());
    }

    @Test
    void generatedBundleManifestLoadsOnlyVerifiedPayloads() throws Exception {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("SA", List.of(dadosFicticios.move("emit", "EMISSAO", "XML", "SA", Map.of(),
                null)));
        var armazenamento = new BundleStore(temporary);
        armazenamento.export(pacote);
        var massa = service.load(
                new ScenarioImport.Request(null, Base64.getEncoder().encodeToString(armazenamento.zip(pacote.id())),
                        null));
        assertEquals(1, massa.cases().size());
        assertEquals(pacote.artifacts().size(), massa.files().size());
        assertTrue(massa.files().stream().allMatch(arquivo -> arquivo.name().startsWith("payloads/")));
        assertEquals(1, massa.cases().get(0).movements().size());
        assertEquals(2, massa.cases().get(0).movements().get(0).files().size());
    }

    @Test
    void jsonDecimalAndBooleanEditsKeepUntouchedFormatting() {
        // A deliberately inconsistent boolean amount is still a literal regression fixture.
        String texto = "{\r\n  \"Documento\": {\"Automovel\": {\"Totais\": {\"PremioLiquido\":1.0,\"PremioLiquidoTotal\":true}}}\r\n}";
        var massa = carregar("pedido.json", texto, "SA-HDI-Request");
        var campos = massa.cases()
                .stream()
                .flatMap(caso -> caso.movements().stream())
                .flatMap(movimento -> movimento.groups().stream())
                .flatMap(grupo -> grupo.fields().stream())
                .toList();
        var decimal = campos.stream().filter(campo -> campo.name().equals("PremioLiquido")).findFirst().orElseThrow();
        var booleano = campos.stream().filter(campo -> campo.name().equals("PremioLiquidoTotal")).findFirst()
                .orElseThrow();
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null,
                List.of(new MassaWorkspace.Edit(decimal.id(), "2.50"), new MassaWorkspace.Edit(booleano.id(), "false"))));
        String editado = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertEquals(texto.replace("1.0", "2.50").replace("true", "false"), editado);
    }

    @Test
    void oneEmissionPlateEditsItsRequestAndDocButNotTheEndorsement() {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("SA", List.of(dadosFicticios.move("emit", "EMISSAO", "XML", "SA",
                Map.of(), null),
                dadosFicticios.move("end", "ENDOSSO", "BATCH", "SA", Map.of(), "emit")));
        var massa = carregarPacoteGerado(pacote);
        var emissao = massa.cases().get(0).movements().get(0);
        var placas = emissao.groups()
                .stream()
                .flatMap(grupo -> grupo.fields().stream())
                .filter(campo -> campo.label().equals("Placa"))
                .toList();
        assertEquals(1, placas.size());
        assertEquals(2, placas.get(0).fileCount());
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, massa.cases().get(0).id(),
                List.of(new MassaWorkspace.Edit(placas.get(0).id(), "ABC1D23"))));
        int alterado = 0;

        for (int indice = 0; indice < massa.files().size(); indice++) {
            var antes = massa.files().get(indice);
            var depois = resultado.files().get(indice);
            if (!antes.contentBase64().equals(depois.contentBase64())) {
                alterado++;
                assertTrue(emissao.files().contains(antes.id()));
                assertTrue(
                        new String(Base64.getDecoder().decode(depois.contentBase64()), Charset.forName(depois.encoding()))
                                .contains("ABC1D23"));
            }
        }
        assertEquals(2, alterado);
    }

    @Test
    void conflictingEmissionPlateValuesStayIndependent() {
        var dadosFicticios = new ScenarioFixture();
        var pacote = dadosFicticios.bundle("SA",
                List.of(dadosFicticios.move("emit", "EMISSAO", "XML", "SA", Map.of("plate", "AAA1234"), null)));
        var arquivos = new ArrayList<MassaImporter.FileInput>();
        var escolhas = new ArrayList<ZipSanitizer.Choice>();

        for (var artefato : pacote.artifacts()) {
            String bytes = artefato.contentBase64();
            if (artefato.format().equals("BATCH")) {
                String texto = new String(Base64.getDecoder().decode(bytes), Charset.forName(artefato.encoding()))
                        .replace("AAA1234", "XYZ1234");
                bytes = Base64.getEncoder().encodeToString(texto.getBytes(Charset.forName(artefato.encoding())));
                escolhas.add(new ZipSanitizer.Choice(arquivos.size() + 1, "BATCH", artefato.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
            arquivos.add(new MassaImporter.FileInput(artefato.name(), bytes));
        }

        var massa = service
                .load(new ScenarioImport.Request(arquivos, null, "SA", null, null, null, false, true, escolhas));
        var emissao = massa.cases().get(0).movements().get(0);
        var placas = emissao.groups()
                .stream()
                .flatMap(grupo -> grupo.fields().stream())
                .filter(campo -> campo.label().startsWith("Placa"))
                .toList();
        assertEquals(2, placas.size());
        assertTrue(placas.stream().allMatch(campo -> campo.fileCount() == 1));
        assertNotEquals(placas.get(0).value(), placas.get(1).value());
        var resultado = service.export(new MassaWorkspace.ExportRequest(massa, null,
                List.of(new MassaWorkspace.Edit(placas.get(0).id(), "ABC1D23"))));
        assertEquals(1, java.util.stream.IntStream.range(0, massa.files().size())
                .filter(indice -> !massa.files().get(indice).contentBase64().equals(resultado.files().get(indice).contentBase64()))
                .count());
    }

    private MassaWorkspace.Workspace carregarPacoteGerado(Model.ScenarioBundle pacote) {
        var arquivos = new ArrayList<MassaImporter.FileInput>();
        var escolhas = new ArrayList<ZipSanitizer.Choice>();

        for (var artefato : pacote.artifacts()) {
            arquivos.add(new MassaImporter.FileInput(artefato.name(), artefato.contentBase64()));
            if (artefato.format().equals("BATCH")) {
                escolhas.add(new ZipSanitizer.Choice(arquivos.size(), "BATCH", artefato.encoding(), null,
                        "SA-TProcessamentoTipado1589Apolice", false));
            }
        }

        return service.load(new ScenarioImport.Request(arquivos, null, "SA", null, null, null, false, true, escolhas));
    }

    @Test
    void twoProposalsSharingAQuotationKeepSeparateHistories() {
        String delimitador = "{\"CodigoSeguradora\":\"0046\",\"NumeroCotacaoAutocompara\":\"Qshared\",\"NumeroCalculo\":123}";
        String primeiraProposta = "{\"CodigoSeguradora\":\"0046\",\"NumeroProposta05\":\"111\",\"NumeroPropostaAutoCompara22\":9001,\"NumeroCotacaoAutocompara21\":\"Qshared\",\"NumeroCalculoAutocompara21\":123}";
        String segundaProposta = primeiraProposta.replace("111", "222").replace("9001", "9002");
        var massa = carregarJson("ACHDI", List.of(delimitador, primeiraProposta, segundaProposta),
                List.of("CotacaoRequest", "PropostaRequest", "PropostaRequest"));
        assertEquals(2, massa.cases().size());

        for (var caso : massa.cases()) {
            assertEquals(List.of("COTACAO", "EMISSAO"),
                    caso.movements().stream().map(MassaWorkspace.Movement::movement).toList());
        }

        var selecionado = massa.cases().stream().filter(caso -> caso.proposal().equals("111")).findFirst().orElseThrow();
        var exportado = service.export(new MassaWorkspace.ExportRequest(massa, selecionado.id(), List.of()));
        assertEquals(2, exportado.files().size());
        assertTrue(exportado.files().stream().noneMatch(arquivo -> arquivo.id().equals("arquivo-3")));
    }

    @Test
    void internalProposalReferenceNeverMatchesSupplierProposalByCoincidence() {
        String proposta = "{\"CodigoSeguradora\":\"0046\",\"NumeroProposta05\":\"111\",\"NumeroPropostaAutoCompara22\":9001}";
        String semVinculo = "{\"NumeroPropostaAutocompara\":111}";
        var massa = carregarJson("ACHDI", List.of(proposta, semVinculo), List.of("PropostaRequest", "VistoriaRequest"));
        assertEquals(2, massa.cases().size());
        var relacionados = carregarJson("ACHDI", List.of(proposta, semVinculo.replace("111", "9001")),
                List.of("PropostaRequest", "VistoriaRequest"));
        assertEquals(1, relacionados.cases().size());
        assertEquals(2, relacionados.cases().get(0).movements().size());
    }

    @Test
    void indexOnlyChoiceFallsBackToInspectionAndWrongChoiceFailsSafely() {
        var entrada = new MassaImporter.FileInput("observacao.txt",
                Base64.getEncoder().encodeToString("OK 200".getBytes(StandardCharsets.UTF_8)));
        var escolhaVazia = new ZipSanitizer.Choice(1, null, null, null, null, false);
        assertEquals(1, service.load(new ScenarioImport.Request(List.of(entrada), null, null, null, null, null, false,
                true, List.of(escolhaVazia))).files().size());
        var incorreto = new ZipSanitizer.Choice(1, null, null, null, "SA-TProcesso", false);
        assertThrows(IllegalArgumentException.class, () -> service.load(
                new ScenarioImport.Request(List.of(entrada), null, null, null, null, null, false, true,
                        List.of(incorreto))));
    }

    private MassaWorkspace.Workspace carregarJson(String produto, List<String> conteudos, List<String> contratos) {
        var arquivos = new ArrayList<MassaImporter.FileInput>();
        var escolhas = new ArrayList<ZipSanitizer.Choice>();

        for (int indice = 0; indice < conteudos.size(); indice++) {
            arquivos.add(new MassaImporter.FileInput("Passo " + (indice + 1) + "/massa.json",
                    Base64.getEncoder().encodeToString(conteudos.get(indice).getBytes(StandardCharsets.UTF_8))));
            escolhas.add(new ZipSanitizer.Choice(indice + 1, "JSON", "UTF-8", contratos.get(indice), null, false));
        }

        return service.load(new ScenarioImport.Request(arquivos, null, produto, null, null, null, false, true, escolhas));
    }

    @Test
    void renewalFullPreviousPolicyWinsAcrossBranchesAndWrongReferencesStayWrong() {
        var dadosFicticios = new ScenarioFixture();
        for (boolean incorreto : List.of(false, true)) {
            var pacote = dadosFicticios.bundle("SA",
                    List.of(dadosFicticios.move("emit", "EMISSAO", "XML", "SA",
                            Map.of("branch", "001", "policyNumber", "000111"), null),
                            dadosFicticios.move("renew", "RENOVACAO", "BATCH", "SA",
                                    Map.of("branch", incorreto ? "001" : "003", "policyNumber", "000222"), "emit")));
            var artefatos = new ArrayList<Model.Artifact>();

            for (var artefato : pacote.artifacts()) {
                if (artefato.movement().equals("RENOVACAO")) {
                    artefato = substituirCampoBatch(artefato, "codigoDaSucursal", incorreto ? "000001" : "000003");
                    artefato = substituirCampoBatch(artefato, "apoliceAnterior", "000111");
                    artefato = substituirCampoBatch(artefato, "numeroApoliceAnterior",
                            incorreto ? "04009904999999" : "04001904000111");
                }
                artefatos.add(artefato);
            }

            var modificado = new Model.ScenarioBundle(pacote.id(), pacote.spec(), pacote.resolved(), pacote.steps(),
                    List.copyOf(artefatos), pacote.warnings(), pacote.catalogHash());
            var massa = carregarPacoteGerado(modificado);
            if (incorreto) {
                assertEquals(2, massa.cases().size(),
                        "An intentionally wrong full reference must not be repaired using the short reference");
            } else {
                assertEquals(1, massa.cases().size(),
                        "Renewal must refer to the original branch in its full previous-policy field");
                assertEquals(List.of("EMISSAO", "RENOVACAO"),
                        massa.cases().get(0).movements().stream().map(MassaWorkspace.Movement::movement).toList());
            }
        }
    }

    private Model.Artifact substituirCampoBatch(Model.Artifact artefato, String nome, String valor) {
        var definicao = catalog.layout("SA-TProcessamentoTipado1589Apolice")
                .path("registros")
                .findValues("campos")
                .stream()
                .flatMap(noJson -> {
                    var lista = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
                    noJson.forEach(lista::add);
                    return lista.stream();
                })
                .filter(campoCatalogo -> campoCatalogo.path("nome").asText().equals(nome))
                .findFirst()
                .orElseThrow();
        int inicio = definicao.path("inicio").asInt() - 1, fim = definicao.path("fim").asInt();
        String texto = new String(Base64.getDecoder().decode(artefato.contentBase64()),
                Charset.forName(artefato.encoding()));
        var correspondencia = java.util.regex.Pattern.compile("(?m)^CT[^\\r\\n]*").matcher(texto);
        var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();

        while (correspondencia.find()) {
            edicoesPontuais.add(new LiteralPatcher.Patch(correspondencia.start() + inicio, correspondencia.start() + fim,
                    valor + " ".repeat(fim - inicio - valor.length())));
        }

        String bytes = Base64.getEncoder()
                .encodeToString(LiteralPatcher.apply(texto,
                    edicoesPontuais).getBytes(Charset.forName(artefato.encoding())));
        return new Model.Artifact(artefato.name(), artefato.movement(), artefato.direction(), artefato.format(),
                artefato.encoding(), artefato.sha256(), artefato.baseSha256(), bytes, bytes, artefato.mutations());
    }
}
