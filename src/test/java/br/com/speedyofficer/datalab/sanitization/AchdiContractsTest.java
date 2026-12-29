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

    Sanitizer.Result sanitize(String text, String format, String contract) {
        return tool
                .sanitize(
                        new Sanitizer.Request(
                                List.of(new Sanitizer.Input(format, contract, null, "UTF-8",
                                        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))),
                                null));
    }

    String content(Sanitizer.Result result) {
        return new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void coverageAdjustmentsRequireExactQuotationMessageAndCurrencyFormat() {
        String template = "<Envelope><Body><CalcularCotacaoSantanderResponse><dsSaida><Documento>"
                + "<ErroMsg><MsgDescricao>%s</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></CalcularCotacaoSantanderResponse></Body></Envelope>";
        String contract = "ACHDI-SOAP-CalcularCotacaoSantanderResponse";
        String validity = new String("Cotação válida até 15/01/2027 (AJC36).".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.ISO_8859_1);
        String legacy = template.formatted(validity);
        assertEquals(legacy, content(sanitize(legacy, "XML", contract)));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(template.formatted(validity + " Pessoa Fictícia"), "XML", contract));
        assertThrows(IllegalArgumentException.class, () -> sanitize(legacy.replace("CalcularCotacao", "ConfProposta"),
                "XML", "ACHDI-SOAP-ConfPropostaSantanderResponse"));
        for (String label : List.of("Faróis, Lanternas, Retrov, Auxiliar", "07 Dias CR Automático", "10 Dias CR Automático",
                "Guincho Sem Limite KM")) {
            String message = "Ajuste de IS da Cobertura Adicional " + label + "  (0001). De 0,00 Para 1.234,56";
            String xml = template.formatted(message);
            assertEquals(xml, content(sanitize(xml, "XML", contract)));
            for (String invalid : List.of(message + " Pessoa Fictícia", message.replace(label, "Cobertura Nova"),
                    message.replace("1.234,56", "1.23,56"), message.replace("0001", "0001X"))) {
                assertThrows(IllegalArgumentException.class, () -> sanitize(template.formatted(invalid), "XML", contract));
            }
            assertThrows(IllegalArgumentException.class, () -> sanitize(xml.replace("CalcularCotacao", "ConfProposta"),
                    "XML", "ACHDI-SOAP-ConfPropostaSantanderResponse"));
        }
    }

    @Test
    void proposalNoticesAreLimitedToConfirmationAndRejectExtraText() {
        String contract = "ACHDI-SOAP-ConfPropostaSantanderResponse";
        String template = "<Envelope><Body><ConfPropostaSantanderResponse><dsSaida><Documento>"
                + "<Parcelas><DescTipoPagto>Débito em Conta- Plano 1 x</DescTipoPagto></Parcelas>"
                + "<ErroMsg><MsgDescricao>%s</MsgDescricao></ErroMsg>"
                + "</Documento></dsSaida></ConfPropostaSantanderResponse></Body></Envelope>";
        for (String notice : List.of("Os seguintes problemas foram encontrados na efetivação da proposta: ",
                "Item 000001 Sujeito a solicitação de Vistoria Prévia após confirmação dos dados da apólice anterior  ",
                "Apólice anterior do item 000001 deve ser informada no caso de renovação [AJP001]")) {
            String xml = template.formatted(notice);
            assertEquals(xml, content(sanitize(xml, "XML", contract)));
            assertThrows(IllegalArgumentException.class,
                    () -> sanitize(template.formatted(notice + "Pessoa Fictícia"), "XML", contract));
            String quotation = xml.replace("ConfProposta", "CalcularCotacao").replace("- Plano 1 x", "");
            assertThrows(IllegalArgumentException.class,
                    () -> sanitize(quotation, "XML", "ACHDI-SOAP-CalcularCotacaoSantanderResponse"));
        }
    }

    @Test
    void proposalDriverDocumentMatchesQuotation() throws Exception {
        String cpf = "52998224725";
        String quotation = "{\"nomeSeguradora\":\"HDI\",\"PostBackUrl\":\"https://testador.multitabelas.com.br/cotacao\",\"CPFCondutor\":\""
                + cpf + "\"}";
        String proposal = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"" + cpf
                + "\",\"TipoContrato05\":\"01\",\"CodigoCPFCondutor26\":\"" + cpf + "\"}";
        var inputs = List.of(
                new Sanitizer.Input("JSON", "ACHDI-CotacaoRequest", null, "UTF-8",
                        Base64.getEncoder().encodeToString(quotation.getBytes(StandardCharsets.UTF_8))),
                new Sanitizer.Input("JSON", "AC-PropostaRequest", null, "UTF-8",
                        Base64.getEncoder().encodeToString(proposal.getBytes(StandardCharsets.UTF_8))));
        var result = tool.sanitize(new Sanitizer.Request(inputs, null));
        var quoted = Catalog.JSON.readTree(Base64.getDecoder().decode(result.files().get(0).contentBase64()))
                .path("CPFCondutor")
                .asText();
        var proposed = Catalog.JSON.readTree(Base64.getDecoder().decode(result.files().get(1).contentBase64()))
                .path("CodigoCPFCondutor26")
                .asText();
        assertTrue(TaxDocument.validCpf(proposed));
        assertNotEquals(cpf, proposed);
        assertEquals(quoted, proposed);
    }

    @Test
    void quotationUsesClosedContractAndPreservesBusinessChoices() throws Exception {
        String input = "{\"nomeSeguradora\":\"HDI\",\"PostBackUrl\":\"https://testador.multitabelas.com.br/cotacao\",\"NomeSegurado\":\"Pessoa Original\",\"NumeroDocumento\":\"52998224725\",\"CodigoTipoPessoa\":\"1\",\"DanosMateriais\":1e5}";
        assertEquals(List.of("ACHDI-CotacaoRequest"), new ExportContracts().candidates(input, "JSON"));
        String output = content(sanitize(input, "JSON", "ACHDI-CotacaoRequest"));
        var parsed = Catalog.JSON.readTree(output);
        assertTrue(TaxDocument.validCpf(parsed.path("NumeroDocumento").asText()));
        assertNotEquals("52998224725", parsed.path("NumeroDocumento").asText());
        assertEquals("1", parsed.path("CodigoTipoPessoa").asText());
        assertTrue(output.contains("1e5"));
        assertTrue(output.contains("https://testador.multitabelas.com.br/cotacao"));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(input.replace("\"HDI\"", "\"HDI\",\"CampoNovo\":\"original\""), "JSON",
                        "ACHDI-CotacaoRequest"));
    }

    @Test
    void nilIsPreservedAndCannotHideContent() {
        String input = "<Envelope xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'><Body><CalcularCotacaoSantander><dsEntrada><Documento><Cliente><NomeSocialCliente xsi:nil='true'/></Cliente></Documento></dsEntrada></CalcularCotacaoSantander></Body></Envelope>";
        assertEquals(input, content(sanitize(input, "XML", "ACHDI-SOAP-CalcularCotacaoSantander")));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(input.replace("xsi:nil='true'/>", "xsi:nil='true'>Pessoa</NomeSocialCliente>"), "XML",
                        "ACHDI-SOAP-CalcularCotacaoSantander"));
        assertThrows(IllegalArgumentException.class,
                () -> sanitize(input.replace("xsi:nil='true'", "cpf='52998224725'"), "XML",
                        "ACHDI-SOAP-CalcularCotacaoSantander"));
    }

    @Test
    void proposalBankAndSoapAreCoherent() throws Exception {
        String body = "1234567", branch = "1234", dv = BankAccounts.dv033(branch, body);
        String input = "{\"ListaCoberturas\":[],\"NumeroCPFCGC10\":\"52998224725\",\"TipoContrato05\":\"01\",\"NumeroBancoContaCorrenteCliente05\":\"0033\",\"NumeroAgenciaContaCorrenteCliente05\":\"1234\",\"NumeroContaCorrenteCliente05\":\"0000"
                + body + dv + "\"}";
        String output = content(sanitize(input, "JSON", "AC-PropostaRequest"));
        var node = Catalog.JSON.readTree(output);
        String account = node.path("NumeroContaCorrenteCliente05").asText();
        assertEquals(12, account.length());
        assertEquals("0000", account.substring(0, 4));
        assertEquals(dv, account.substring(11));
        assertEquals(dv, BankAccounts.dv033(branch, account.substring(4, 11)));
        assertEquals("0033", node.path("NumeroBancoContaCorrenteCliente05").asText());
        assertEquals(branch, node.path("NumeroAgenciaContaCorrenteCliente05").asText());
    }

    @Test
    void whitespaceAroundPlateAndObservationSequenceRemainLiteral() {
        String input = "<xmlEntrada><numeroPlacaAuto20>  ABC1D23 </numeroPlacaAuto20><sequenciaObservacao07>0012</sequenciaObservacao07></xmlEntrada>";
        String output = content(sanitize(input, "XML", null));
        assertTrue(output.contains("<numeroPlacaAuto20>  ABC"));
        assertTrue(output.contains(" </numeroPlacaAuto20>"));
        assertTrue(output.contains("<sequenciaObservacao07>0012</sequenciaObservacao07>"));
    }

    @Test
    void onlyStructuredMessagesArePreserved() {
        assertTrue(AchdiPolicies.accepted("ACHDI_COVERAGE_MESSAGE",
                "DETALHES DA SEGURADORA/nRCF-V DM \\ R$ 100.000,00 \\ R$ 20,00/n"));
        assertFalse(AchdiPolicies.accepted("ACHDI_COVERAGE_MESSAGE",
                "DETALHES DA SEGURADORA/nRCF-V DM \\ Pessoa Original/n"));
        assertFalse(AchdiPolicies.accepted("ACHDI_COVERAGE_MESSAGE", "DETALHES DA SEGURADORA/nIOF: 1,0%\u4e00/n"));
        assertFalse(AchdiPolicies.accepted("ACHDI_CALLBACK",
                "https://testador.multitabelas.com.br/cotacao?cpf=52998224725"));
        assertTrue(
                AchdiPolicies.partnerBusiness("Renavan: - Renavam do item 000001 - Numero do RENAVAM esta incorreto."));
        assertFalse(AchdiPolicies.partnerBusiness("Renavan: - Renavam 12345678901 incorreto para Pessoa Original"));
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
