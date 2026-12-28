package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.ExportContracts;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SourceContractVariantsTest {

    @Test
    void quotationXmlUsesExactRootAndPaymentItemStructure() {
        var contracts = new ExportContracts();
        String xml = "<retorno><NomeProprietarioVeiculo>Pessoa Original</NomeProprietarioVeiculo><MensagemSeguradora/><InformacoesSeguradoraProposta/><PlanoPagamento><PlanoPagamento><FormaPagamento>05</FormaPagamento><Id>1</Id><Valor1aParcela>123</Valor1aParcela><ValorDemaisParcelas>123</ValorDemaisParcelas><ValorTotalParcelas>246</ValorTotalParcelas></PlanoPagamento></PlanoPagamento></retorno>";
        assertEquals(java.util.List.of("ACHDI-CotacaoResponse-XML"), contracts.candidates(xml, "XML"));
        assertTrue(contracts.candidates(xml.replace("retorno", "Retorno"), "XML").isEmpty());
        assertTrue(contracts
                .candidates(xml.replace("<Id>1</Id>", "<Id>1</Id><CampoDesconhecido>texto</CampoDesconhecido>"), "XML")
                .isEmpty());
    }

    @Test
    void sourceSoapFieldsUsePersonalPoliciesAndClosedPaymentLabels() {
        var profiles = new ExportContracts();
        var response = profiles.find("ACHDI-SOAP-ConfPropostaSantanderResponse").path("fields");
        String prefix = "Envelope.Body.ConfPropostaSantanderResponse.dsSaida.Documento.Parcelas.";
        assertEquals("BANK_ACCOUNT", response.path(prefix + "NumConta").path("action").asText());
        assertEquals("NAME", response.path(prefix + "NomeTitular").path("action").asText());
        assertEquals("DIGITS", response.path(prefix + "NumCheque").path("action").asText());
        for (String label : new String[] { "Boleto", "Cartão de Crédito", "Débito em Conta" }) {
            assertTrue(AchdiPolicies.accepted("ACHDI_PAYMENT_LABEL", label));
        }
        assertFalse(AchdiPolicies.accepted("ACHDI_PAYMENT_LABEL", "Boleto para Pessoa Real"));
        assertEquals("TOKEN",
                profiles.find("ACHDI-SOAP-ConfPropostaSantander")
                        .path("fields")
                        .path("Envelope.Body.ConfPropostaSantander.dsEntrada.Documento.ParcelasCartao.CardId")
                        .path("action")
                        .asText());
    }

    @Test
    void proposalResponseAcceptsOnlySourceTransmissionMessageAndKeepsLiteralJson() {
        assertTrue(AchdiPolicies.partnerBusiness(
                "Horário da transmissão: 2026-10-07 12:34:56 - Proposta foi transmitida para a Seguradora "));
        assertFalse(AchdiPolicies.partnerBusiness(
                "Horário da transmissão: 2026-02-31 12:34:56 - Proposta foi transmitida para a Seguradora "));
        assertFalse(AchdiPolicies.partnerBusiness(
                "Horário da transmissão: 2026-10-07 12:34:56 - Proposta foi transmitida para a Seguradora Pessoa Real"));
        var contract = new ExportContracts().find("AC-PropostaResponse");
        assertNotNull(contract);
        assertEquals("REVIEW", contract.path("fields").path("Voucher").path("action").asText());
    }

    @Test
    void callbackTransportSupportsConfiguredOriginsWithoutCredentialsOrQueries() {
        assertTrue(AchdiPolicies.accepted("ACHDI_CALLBACK", "https://callback.example.invalid/api/cotacao"));
        assertFalse(AchdiPolicies.accepted("ACHDI_CALLBACK", "https://callback.example.invalid/api?cpf=52998224725"));
        assertFalse(AchdiPolicies.accepted("ACHDI_CALLBACK", "https://user:password@callback.example.invalid/api"));
        assertFalse(AchdiPolicies.accepted("ACHDI_CALLBACK", "https://callback.example.invalid/api#person"));
        assertFalse(AchdiPolicies.accepted("ACHDI_OFFER_URL", "https://callback.example.invalid/api"));
    }
}
