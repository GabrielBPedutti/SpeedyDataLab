package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.catalog.ExportContracts;
import br.com.speedyofficer.datalab.identity.BankAccounts;
import br.com.speedyofficer.datalab.identity.TaxDocument;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AchdiContractsTest {

    final Sanitizer tool = new Sanitizer(new Catalog());

    Sanitizer.Result sanitize(String texto, String formato, String contrato) {
        return tool
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input(formato, contrato, null, "UTF-8",
                                        Base64.getEncoder().encodeToString(texto.getBytes(StandardCharsets.UTF_8)))),
                                null));
    }

    String content(Sanitizer.Result resultado) {
        return new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void coverageAdjustmentsRequireExactQuotationMessageAndCurrencyFormat() {
        String modelo = "<Envelope><Body><CalcularCotacaoSantanderResponse><dsSaida><Documento>"
                + "<ErroMsg><MsgDescricao>%s</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></CalcularCotacaoSantanderResponse></Body></Envelope>";
        String contrato = "ACHDI-SOAP-CalcularCotacaoSantanderResponse";
        String validade = new String("Cotação válida até 15/01/2027 (AJC36).".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.ISO_8859_1);
        String legado = modelo.formatted(validade);
        assertEquals(legado, content(sanitize(legado, "XML", contrato)));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(modelo.formatted(validade + " Pessoa Fictícia"), "XML", contrato));
        assertThrows(IllegalArgumentException.class, () -> sanitize(legado.replace("CalcularCotacao", "ConfProposta"),
                "XML", "ACHDI-SOAP-ConfPropostaSantanderResponse"));
        for (String rotulo : List.of("Faróis, Lanternas, Retrov, Auxiliar", "07 Dias CR Automático", "10 Dias CR Automático",
                "Guincho Sem Limite KM")) {
            String mensagem = "Ajuste de IS da Cobertura Adicional " + rotulo + "  (0001). De 0,00 Para 1.234,56";
            String xml = modelo.formatted(mensagem);
            assertEquals(xml, content(sanitize(xml, "XML", contrato)));

            for (String invalido : List.of(mensagem + " Pessoa Fictícia", mensagem.replace(rotulo, "Cobertura Nova"),
                    mensagem.replace("1.234,56", "1.23,56"), mensagem.replace("0001", "0001X"))) {
                assertThrows(IllegalArgumentException.class, () -> sanitize(modelo.formatted(invalido), "XML", contrato));
            }
            assertThrows(IllegalArgumentException.class, () -> sanitize(xml.replace("CalcularCotacao", "ConfProposta"),
                    "XML", "ACHDI-SOAP-ConfPropostaSantanderResponse"));
        }
    }

    @Test
    void proposalNoticesAreLimitedToConfirmationAndRejectExtraText() {
        String contrato = "ACHDI-SOAP-ConfPropostaSantanderResponse";
        String modelo = "<Envelope><Body><ConfPropostaSantanderResponse><dsSaida><Documento>"
                + "<Parcelas><DescTipoPagto>Débito em Conta- Plano 1 x</DescTipoPagto></Parcelas>"
                + "<ErroMsg><MsgDescricao>%s</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></ConfPropostaSantanderResponse></Body></Envelope>";
        for (String aviso : List.of("Os seguintes problemas foram encontrados na efetivação da proposta: ",
                "Item 000001 Sujeito a solicitação de Vistoria Prévia após confirmação dos dados da apólice anterior  ",
                "Apólice anterior do item 000001 deve ser informada no caso de renovação [AJP001]")) {
            String xml = modelo.formatted(aviso);
            assertEquals(xml, content(sanitize(xml, "XML", contrato)));
            assertThrows(IllegalArgumentException.class,
                    () -> sanitize(modelo.formatted(aviso + "Pessoa Fictícia"), "XML", contrato));
            String cotacao = xml.replace("ConfProposta", "CalcularCotacao").replace("- Plano 1 x", "");
            assertThrows(IllegalArgumentException.class,
                    () -> sanitize(cotacao, "XML", "ACHDI-SOAP-CalcularCotacaoSantanderResponse"));
        }
    }

    @Test
    void proposalDriverDocumentMatchesQuotation() throws Exception {
        String cpf = "52998224725";
        String cotacao = "{\"nomeSeguradora\":\"HDI\",\"PostBackUrl\":\"https://testador.multitabelas.com.br/cotacao\",\"CPFCondutor\":\""
                + cpf + "\"}";
        String proposta = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"" + cpf
                + "\",\"TipoContrato05\":\"01\",\"CodigoCPFCondutor26\":\"" + cpf + "\"}";
        var entradas = List.of(
                new Sanitizer.Input("JSON", "ACHDI-CotacaoRequest", null, "UTF-8",
                        Base64.getEncoder().encodeToString(cotacao.getBytes(StandardCharsets.UTF_8))),
                new Sanitizer.Input("JSON", "AC-PropostaRequest", null, "UTF-8",
                        Base64.getEncoder().encodeToString(proposta.getBytes(StandardCharsets.UTF_8))));
        var resultado = tool.sanitize(new Sanitizer.Request(entradas, null));
        var entreAspas = Catalog.JSON.readTree(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()))
                .path("CPFCondutor")
                .asText();
        var proposto = Catalog.JSON.readTree(Base64.getDecoder().decode(resultado.files().get(1).contentBase64()))
                .path("CodigoCPFCondutor26")
                .asText();
        assertTrue(TaxDocument.validCpf(proposto));
        assertNotEquals(cpf, proposto);
        assertEquals(entreAspas, proposto);
    }

    @Test
    void quotationUsesClosedContractAndPreservesBusinessChoices() throws Exception {
        String entrada = "{\"nomeSeguradora\":\"HDI\",\"PostBackUrl\":\"https://testador.multitabelas.com.br/cotacao\",\"NomeSegurado\":\"Pessoa Original\",\"NumeroDocumento\":\"52998224725\",\"CodigoTipoPessoa\":\"1\",\"DanosMateriais\":1e5}";
        assertEquals(List.of("ACHDI-CotacaoRequest"), new ExportContracts().candidates(entrada, "JSON"));
        String saida = content(sanitize(entrada, "JSON", "ACHDI-CotacaoRequest"));
        var interpretado = Catalog.JSON.readTree(saida);
        assertTrue(TaxDocument.validCpf(interpretado.path("NumeroDocumento").asText()));
        assertNotEquals("52998224725", interpretado.path("NumeroDocumento").asText());
        assertEquals("1", interpretado.path("CodigoTipoPessoa").asText());
        assertTrue(saida.contains("1e5"));
        assertTrue(saida.contains("https://testador.multitabelas.com.br/cotacao"));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(entrada.replace("\"HDI\"", "\"HDI\",\"CampoNovo\":\"original\""), "JSON",
                        "ACHDI-CotacaoRequest"));
    }

    @Test
    void nilIsPreservedAndCannotHideContent() {
        String entrada = "<Envelope xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'><Body><CalcularCotacaoSantander><dsEntrada><Documento><Cliente><NomeSocialCliente xsi:nil='true'/></Cliente></Documento></dsEntrada></CalcularCotacaoSantander></Body></Envelope>";
        assertEquals(entrada, content(sanitize(entrada, "XML", "ACHDI-SOAP-CalcularCotacaoSantander")));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(entrada.replace("xsi:nil='true'/>", "xsi:nil='true'>Pessoa</NomeSocialCliente>"), "XML",
                        "ACHDI-SOAP-CalcularCotacaoSantander"));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(entrada.replace("xsi:nil='true'", "cpf='52998224725'"), "XML",
                        "ACHDI-SOAP-CalcularCotacaoSantander"));
    }

    @Test
    void proposalBankAndSoapAreCoherent() throws Exception {
        String corpo = "1234567", ramo = "1234", dv = BankAccounts.dv033(ramo, corpo);
        String entrada = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"52998224725\",\"TipoContrato05\":\"01\",\"NumeroBancoContaCorrenteCliente05\":\"0033\",\"NumeroAgenciaContaCorrenteCliente05\":\"1234\",\"NumeroContaCorrenteCliente05\":\"0000"
                + corpo + dv + "\"}";
        String saida = content(sanitize(entrada, "JSON", "AC-PropostaRequest"));
        var no = Catalog.JSON.readTree(saida);
        String conta = no.path("NumeroContaCorrenteCliente05").asText();
        assertEquals(12, conta.length());
        assertEquals("0000", conta.substring(0, 4));
        assertEquals(dv, conta.substring(11));
        assertEquals(dv, BankAccounts.dv033(ramo, conta.substring(4, 11)));
        assertEquals("0033", no.path("NumeroBancoContaCorrenteCliente05").asText());
        assertEquals(ramo, no.path("NumeroAgenciaContaCorrenteCliente05").asText());
    }

    @Test
    void whitespaceAroundPlateAndObservationSequenceRemainLiteral() {
        String entrada = "<xmlEntrada><numeroPlacaAuto20>  ABC1D23 </numeroPlacaAuto20><sequenciaObservacao07>0012</sequenciaObservacao07></xmlEntrada>";
        String saida = content(sanitize(entrada, "XML", null));
        assertTrue(saida.contains("<numeroPlacaAuto20>  ABC"));
        assertTrue(saida.contains(" </numeroPlacaAuto20>"));
        assertTrue(saida.contains("<sequenciaObservacao07>0012</sequenciaObservacao07>"));
    }

    @Test
    void onlyStructuredMessagesArePreserved() {
        assertTrue(AchdiPolicies.isValorAceito("ACHDI_COVERAGE_MESSAGE",
                "DETALHES DA SEGURADORA/nRCF-V DM \\ R$ 100.000,00 \\ R$ 20,00/n"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_COVERAGE_MESSAGE",
                "DETALHES DA SEGURADORA/nRCF-V DM \\ Pessoa Original/n"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_COVERAGE_MESSAGE", "DETALHES DA SEGURADORA/nIOF: 1,0%\u4e00/n"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_CALLBACK",
                "https://testador.multitabelas.com.br/cotacao?cpf=52998224725"));
        assertTrue(
                AchdiPolicies.isMensagemDeNegocioDoParceiro("Renavan: - Renavam do item 000001 - Numero do RENAVAM esta incorreto."));
        assertFalse(AchdiPolicies.isMensagemDeNegocioDoParceiro("Renavan: - Renavam 12345678901 incorreto para Pessoa Original"));
    }

    @Test
    void knownTechnicalStatesAndSaReturnStayByteIdentical() {
        String status = "202 \u2014 Accepted\r\n";
        assertEquals(status, content(sanitize(status, "TEXT", "RVL-Observacao")));
        String xml = "<?xml version='1.0'?><Retorno><CodigoRetorno>JL00001</CodigoRetorno><MensagemRetorno>Proposta finalizada com sucesso.</MensagemRetorno></Retorno>";
        assertEquals(xml, content(sanitize(xml, "XML", "SA-RetornoProposta")));
    }

    @Test
    void systemNoPersonPlaceholderIsNotPersonalData() {
        String json = "{\"InformacoesSeguradoraProposta\":\"\",\"MensagemSeguradora\":\"\",\"NomeProprietarioVeiculo\":\"N\u00e3o informado\"}";
        assertEquals(json, content(sanitize(json, "JSON", "ACHDI-CotacaoResponse")));
    }
}
