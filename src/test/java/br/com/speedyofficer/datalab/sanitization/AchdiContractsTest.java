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
