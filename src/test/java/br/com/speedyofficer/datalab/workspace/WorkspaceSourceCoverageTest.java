package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.RenewalDetails;
import br.com.speedyofficer.datalab.files.MassaImporter;
import br.com.speedyofficer.datalab.files.ZipSanitizer;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.model.Model;
import br.com.speedyofficer.datalab.payload.LiteralPatcher;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Independent expected movement tables from active Delphi branches, not catalog cross-products. */
class WorkspaceSourceCoverageTest {

    @Test
    void generatedSourceBoundariesLoadWithTheirActualMovementAcrossAllFiveProducts() {
        Catalog catalogo = new Catalog();
        var verificacoes = new ArrayList<org.junit.jupiter.api.function.Executable>();

        for (String produto : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            for (String movimento : List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA")) {
                verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, produto, "JSON", movimento));
            }
        }

        for (String produto : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movimento : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, produto, "BATCH", movimento));
            }
        }
        verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, "SA", "XML", "EMISSAO"));
        assertAll("45 source-valid product/format/movement boundaries", verificacoes);
    }

    @Test
    void untouchedGeneratorOutputsHaveSourceMovementAndLiteralWorkspaceRoundTrip() {
        Catalog catalogo = new Catalog();
        var verificacoes = new ArrayList<org.junit.jupiter.api.function.Executable>();

        for (String produto : List.of("ACSA", "ACAllianz", "ACHDI", "ACZurich")) {
            for (String movimento : List.of("EMISSAO", "COTACAO", "CRIVO", "VISTORIA")) {
                verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, produto, "JSON", movimento, false));
            }
        }

        for (String produto : List.of("SA", "ACSA", "ACAllianz", "ACHDI")) {
            for (String movimento : List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO",
                    "RECUSA")) {
                verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, produto, "BATCH", movimento, false));
            }
        }
        verificacoes.add(() -> verificarLimiteDaGeracao(catalogo, "SA", "XML", "EMISSAO", false));
        assertAll("45 untouched Generator boundaries", verificacoes);
    }

    private void verificarLimiteDaGeracao(Catalog catalogo, String produto, String canal, String movimento) {
        verificarLimiteDaGeracao(catalogo, produto, canal, movimento, true);
    }

    private void verificarLimiteDaGeracao(Catalog catalogo, String produto, String canal, String movimentoEsperado,
            boolean editarOperacaoOrigem) {
        String contexto = produto + "/" + canal + "/" + movimentoEsperado;
        String perfil = produto.equals("SA") ? "RCF" : "PADRAO";
        var opcoes = new HashMap<String, Object>();
        opcoes.put("premiumCents", 123457);
        opcoes.put("installments", 3);
        if (List.of("ENDOSSO", "CANCELAMENTO", "RENOVACAO", "PARCELA", "COMISSAO").contains(movimentoEsperado)) {
            opcoes.put("existingPolicy", "04.001.904.000001");
        }

        var ocorrencia = new Model.MovementSpec("source", movimentoEsperado, canal, perfil, null, opcoes, Map.of(),
                List.of());
        var especificacao = new Model.ScenarioSpec(produto, canal, perfil, List.of(movimentoEsperado), 1589,
                java.time.LocalDate.of(2026, 10, 8), true, Map.of(), Map.of(), List.of(), List.of(ocorrencia));
        var gerado = new Generator(catalogo).generate(especificacao);
        var artefatoGerado = gerado.artifacts()
                .stream()
                .filter(artefato -> artefato.format().equals(canal) && artefato.movement().equals(movimentoEsperado)
                        && (!canal.equals("BATCH") || artefato.direction().equals("VOLTA")))
                .findFirst()
                .orElseThrow(() -> new AssertionError(contexto + ": missing source artifact"));
        String conteudo = artefatoGerado.contentBase64();
        List<ZipSanitizer.Choice> escolhas = null;
        if (canal.equals("BATCH")) {
            String layout = catalogo.layoutFor(produto, movimentoEsperado, "VOLTA");
            String texto = new String(Base64.getDecoder().decode(conteudo),
                    java.nio.charset.Charset.forName(artefatoGerado.encoding()));
            if (editarOperacaoOrigem && List.of("EMISSAO", "ENDOSSO", "CANCELAMENTO", "RENOVACAO")
                    .contains(movimentoEsperado)) {
                texto = verificarOperacaoDeOrigem(catalogo, layout, produto, movimentoEsperado, texto);
            }
            conteudo = Base64.getEncoder()
                    .encodeToString(texto.getBytes(java.nio.charset.Charset.forName(artefatoGerado.encoding())));
            escolhas = List.of(new ZipSanitizer.Choice(1, "BATCH", artefatoGerado.encoding(), null, layout, false));
        }
        // VistoriaRequest has no carrier field; CrivoRequest does, under the alias Seguradora.
        String contextoProduto = movimentoEsperado.equals("VISTORIA") ? produto : "SA";
        var requisicao = new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput(
                        "passo1." + (canal.equals("BATCH") ? "txt" : canal.toLowerCase()), conteudo)),
                null, contextoProduto, 1589L, java.time.LocalDate.of(2026, 10, 8), null, false, true, escolhas);
        var servico = new MassaWorkspace(catalogo);
        var massa = servico.load(requisicao);
        if (movimentoEsperado.equals("VISTORIA")) {
            var requisicaoOpaca = new ScenarioImport.Request(requisicao.files(), null, "SA", requisicao.seed(),
                    requisicao.referenceDate(), null, false, true, escolhas);
            var naoResolvido = servico.load(requisicaoOpaca);
            assertTrue(naoResolvido.cases().stream().allMatch(caso -> caso.product().isEmpty()),
                    contexto + ": insurer-free source cannot establish an unsupported SA context");
            var resolvido = servico.resolveContext(naoResolvido, produto);
            assertTrue(resolvido.cases().stream().allMatch(caso -> caso.product().equals(produto)),
                    contexto + ": explicit compatible product must resolve an opaque source");
            assertEquals(naoResolvido.files(), resolvido.files(),
                    contexto + ": resolving context must not sanitize or rewrite again");
        } else if (canal.equals("JSON")) {
            String contrario = produto.equals("ACZurich") ? "ACHDI" : "ACZurich";
            var resolvido = servico.resolveContext(massa, contrario);
            assertTrue(resolvido.cases().stream().anyMatch(caso -> caso.product().equals(produto)),
                    contexto + ": source carrier must win over contrary context");
            assertEquals(massa.files(), resolvido.files(), contexto + ": carrier reanalysis must not rewrite bytes");
        }
        assertTrue(massa.cases().stream().anyMatch(caso -> caso.product().equals(produto)),
                contexto + ": product context must not override insurer identity");
        assertTrue(massa.cases()
                .stream()
                .flatMap(caso -> caso.movements().stream())
                .anyMatch(movimento -> movimento.movement().equals(movimentoEsperado)), contexto
                    + ": semantic movement missing");
        assertTrue(massa.cases()
                .stream()
                .flatMap(caso -> caso.movements().stream())
                .flatMap(movimento -> movimento.groups().stream())
                .mapToInt(grupo -> grupo.fields().size())
                .sum() > 0, contexto + ": no field view");
        var exportado = servico.export(new MassaWorkspace.ExportRequest(massa, null, List.of()));
        assertEquals(massa.files(), exportado.files(),
                contexto + ": no-edit export must preserve sanitized source bytes, names and encodings");
    }

    private String verificarOperacaoDeOrigem(Catalog catalogo, String layout, String produto, String movimento,
            String texto) {
        String codigo = produto.equals("ACAllianz") ? switch (movimento) {
            case "ENDOSSO" -> "9";
            case "CANCELAMENTO" -> "12";
            case "RENOVACAO" -> "15";
            default -> "1";
        } : switch (movimento) {
            case "ENDOSSO" -> "3";
            case "CANCELAMENTO" -> "5";
            case "RENOVACAO" -> "2";
            default -> "1";
        };
        // Patch the active partner code, independently of Generator's historical defaults.
        for (var registro : catalogo.layout(layout).path("registros")) {
            for (var campo : registro.path("campos")) {
                String nome = WorkspaceFieldPresentation.normalizarNomeDoCampo(campo.path("nome").asText());
                if (!nome.startsWith(produto.equals("ACAllianz") ? "codigooperacaoorigem" : "codigodotipodecontrato")) {
                    continue;
                }

                int inicio = campo.path("inicio").asInt() - 1, fim = campo.path("fim").asInt();
                String valor = "0".repeat(Math.max(0, fim - inicio - codigo.length())) + codigo;
                var padrao = java.util.regex.Pattern.compile(
                        "(?m)^" + java.util.regex.Pattern.quote(registro.path("codigo").asText()) + "[^\\r\\n]*");
                var correspondencia = padrao.matcher(texto);
                var edicoesPontuais = new ArrayList<LiteralPatcher.Patch>();

                while (correspondencia.find()) {
                    edicoesPontuais.add(new LiteralPatcher.Patch(correspondencia.start() + inicio,
                            correspondencia.start() + fim, valor));
                }

                return LiteralPatcher.apply(texto, edicoesPontuais);
            }
        }
        throw new AssertionError(layout + ": source operation field missing");
    }

    @Test
    void hdiSantanderPolicyOperationsHaveSourceMeaningAndUnknownIsNotEmission() {
        // UProcessamentoTipado1589/6572: contract 1 emission, 2 renewal, 3/6 endorsement, 5 cancel.
        var esperado = Map.of("1", "EMISSAO", "2", "RENOVACAO", "3", "ENDOSSO", "5", "CANCELAMENTO", "6", "ENDOSSO");
        for (String produto : List.of("SA", "ACSA", "ACHDI")) {
            String layout = produto + "-TProcessamentoTipado" + (produto.equals("SA") ? "1589" : "6572") + "Apolice";
            esperado.forEach((codigo, movimento) -> assertEquals(movimento,
                    WorkspaceMovementRules.identificarMovimentoBatch(produto, layout,
                    "CT", Map.of("Codigo do Tipo de Contrato", "000" + codigo)), produto + ":" + codigo));
            assertEquals("ARQUIVO", WorkspaceMovementRules.identificarMovimentoBatch(produto, layout, "CT", Map.of()));

            for (String codigo : List.of("0", "4", "9", "999")) {
                assertEquals("ARQUIVO",
                        WorkspaceMovementRules.identificarMovimentoBatch(produto, layout, "CT", Map.of("tipoContrato",
                                codigo)),
                        produto + ":" + codigo);
            }
        }
    }

    @Test
    void allianzOperationsAreNotSantanderContractCodes() {
        // Allianz active origin codes: 1, 9/10/11, 12, 15; code 2 is not renewal here.
        var esperado = Map.of("1", "EMISSAO", "9", "ENDOSSO", "10", "ENDOSSO", "11", "ENDOSSO", "12", "CANCELAMENTO",
                "15", "RENOVACAO");
        esperado.forEach((codigo, movimento) -> assertEquals(movimento,
                WorkspaceMovementRules.identificarMovimentoBatch("ACAllianz",
                "ACAllianz-TProcessamentoTipado5177Apolice", "05", Map.of("codigoOperacaoOrigem05", codigo))));
        for (String codigo : List.of("2", "3", "5", "6", "99")) {
            assertEquals("ARQUIVO", WorkspaceMovementRules.identificarMovimentoBatch("ACAllianz",
                    "ACAllianz-TProcessamentoTipado5177Apolice", "05", Map.of("codigoOperacaoOrigem", codigo)));
        }
    }

    @Test
    void financialAndRefusalRecordsHaveDifferentMeaningFromPolicyRoots() {
        // UProcessamentoTipado5177.pas: financial 05 (436) and 15 (477).
        String financeiro = "ACAllianz-TProcessamentoTipado5177ParcelaComissao";
        assertEquals("COMISSAO", WorkspaceMovementRules.identificarMovimentoBatch("ACAllianz", financeiro, "05",
                Map.of()));
        assertEquals("PARCELA", WorkspaceMovementRules.identificarMovimentoBatch("ACAllianz", financeiro, "15", Map.of()));
        assertEquals("ARQUIVO", WorkspaceMovementRules.identificarMovimentoBatch("ACAllianz", financeiro, "01", Map.of()));
        assertEquals("RECUSA", WorkspaceMovementRules.identificarMovimentoBatch("ACHDI",
                "ACHDI-TProcessamentoTipado6572PropostasRecusadas",
                "CE", Map.of()));
        assertEquals("PARCELA",
                WorkspaceMovementRules.identificarMovimentoBatch("SA", "SA-TProcessamentoTipado1589Parcela", "P2",
                        Map.of()));
        assertEquals("COMISSAO",
                WorkspaceMovementRules.identificarMovimentoBatch("SA", "SA-TProcessamentoTipado1589Comissao", "C4",
                        Map.of()));
    }

    @Test
    void actualHeaderlessRenewalLoadsAndExportsAsEightySixBytesWithoutFakeRecordCode() {
        // Active TProcessoRenovacao.Detalhe: SA UProcessamento.pas6831+, AC6908+.
        Catalog catalogo = new Catalog();
        String layout = "SA-TProcessoRenovacao";
        assertTrue(RenewalDetails.supports(layout));
        String linha = "012345678901" + String.format("%-30s", "04.001.904.000001") + "01"
                + String.format("%-20s", "11144477735") + "0001" + "0002" + "1589" + "0000000000";
        assertEquals(86, linha.length());
        assertTrue(RenewalDetails.matches(layout, linha));
        var requisicao = new ScenarioImport.Request(
                List.of(new MassaImporter.FileInput("renovacao.txt",
                        Base64.getEncoder().encodeToString((linha + "\r\n").getBytes(StandardCharsets.UTF_8)))),
                null, "SA", 1589L, java.time.LocalDate.of(2026, 10, 8), null, false, true,
                List.of(new ZipSanitizer.Choice(1, "BATCH", "UTF-8", null, layout, false)));
        var servico = new MassaWorkspace(catalogo);
        var massa = servico.load(requisicao);
        assertEquals(1, massa.cases().size());
        assertEquals("RENOVACAO", massa.cases().get(0).movements().get(0).movement());
        var exportado = servico.export(new MassaWorkspace.ExportRequest(massa, null, List.of()));
        assertEquals(massa.files().get(0).contentBase64(), exportado.files().get(0).contentBase64());
        String obtido = new String(Base64.getDecoder().decode(exportado.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        assertEquals(86, obtido.stripTrailing().length());
        assertTrue(obtido.endsWith("\r\n"));
    }
}
