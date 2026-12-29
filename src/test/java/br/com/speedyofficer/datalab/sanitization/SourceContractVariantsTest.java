package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.ExportContracts;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SourceContractVariantsTest {

    @Test
    void quotationXmlUsesExactRootAndPaymentItemStructure() {
        var contratos = new ExportContracts();
        String xml = "<retorno><NomeProprietarioVeiculo>Pessoa Original</NomeProprietarioVeiculo><MensagemSeguradora/><InformacoesSeguradoraProposta/><PlanoPagamento><PlanoPagamento><FormaPagamento>05</FormaPagamento><Id>1</Id><Valor1aParcela>123</Valor1aParcela><ValorDemaisParcelas>123</ValorDemaisParcelas><ValorTotalParcelas>246</ValorTotalParcelas></PlanoPagamento></PlanoPagamento></retorno>";
        assertEquals(java.util.List.of("ACHDI-CotacaoResponse-XML"), contratos.candidates(xml, "XML"));
        assertTrue(contratos.candidates(xml.replace("retorno", "Retorno"), "XML").isEmpty());
        assertTrue(contratos
                .candidates(xml.replace("<Id>1</Id>", "<Id>1</Id><CampoDesconhecido>texto</CampoDesconhecido>"), "XML")
                .isEmpty());
    }

    @Test
    void sourceSoapFieldsUsePersonalPoliciesAndClosedPaymentLabels() {
        var perfis = new ExportContracts();
        var resposta = perfis.find("ACHDI-SOAP-ConfPropostaSantanderResponse").path("fields");
        String prefixo = "Envelope.Body.ConfPropostaSantanderResponse.dsSaida.Documento.Parcelas.";
        assertEquals("BANK_ACCOUNT", resposta.path(prefixo + "NumConta").path("action").asText());
        assertEquals("NAME", resposta.path(prefixo + "NomeTitular").path("action").asText());
        assertEquals("DIGITS", resposta.path(prefixo + "NumCheque").path("action").asText());

        for (String rotulo : new String[] { "Boleto", "Cartão de Crédito", "Débito em Conta" }) {
            assertTrue(AchdiPolicies.isValorAceito("ACHDI_PAYMENT_LABEL", rotulo));
        }
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_PAYMENT_LABEL", "Boleto para Pessoa Real"));
        assertEquals("TOKEN",
                perfis.find("ACHDI-SOAP-ConfPropostaSantander")
                        .path("fields")
                        .path("Envelope.Body.ConfPropostaSantander.dsEntrada.Documento.ParcelasCartao.CardId")
                        .path("action")
                        .asText());
    }

    @Test
    void proposalResponseAcceptsOnlySourceTransmissionMessageAndKeepsLiteralJson() {
        assertTrue(AchdiPolicies.isMensagemDeNegocioDoParceiro(
                "Horário da transmissão: 2026-10-07 12:34:56 - Proposta foi transmitida para a Seguradora "));
        assertFalse(AchdiPolicies.isMensagemDeNegocioDoParceiro(
                "Horário da transmissão: 2026-02-31 12:34:56 - Proposta foi transmitida para a Seguradora "));
        assertFalse(AchdiPolicies.isMensagemDeNegocioDoParceiro(
                "Horário da transmissão: 2026-10-07 12:34:56 - Proposta foi transmitida para a Seguradora Pessoa Real"));
        var contrato = new ExportContracts().find("AC-PropostaResponse");
        assertNotNull(contrato);
        assertEquals("REVIEW", contrato.path("fields").path("Voucher").path("action").asText());
    }

    @Test
    void callbackTransportSupportsConfiguredOriginsWithoutCredentialsOrQueries() {
        assertTrue(AchdiPolicies.isValorAceito("ACHDI_CALLBACK", "https://callback.example.invalid/api/cotacao"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_CALLBACK", "https://callback.example.invalid/api?cpf=52998224725"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_CALLBACK", "https://user:password@callback.example.invalid/api"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_CALLBACK", "https://callback.example.invalid/api#person"));
        assertFalse(AchdiPolicies.isValorAceito("ACHDI_OFFER_URL", "https://callback.example.invalid/api"));
    }
}
