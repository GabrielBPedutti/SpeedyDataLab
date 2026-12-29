package br.com.speedyofficer.datalab.identity;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.sanitization.Sanitizer;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class HdiCtAccountsSanitizerTest {

    private static final String LAYOUT = "ACHDI-TProcessamentoTipado6572Apolice";
    private static final String CLIENT = "52998224725";
    private static final String SPOUSE = "11144477735";
    private static final String PLATE = "ABC1D23";
    private static final String VIN = "1M8GDM9AXKP042788";
    private static final String FIPE = "001234-5";
    private final Catalog catalog = new Catalog();

    private char[] montarRegistro(String codigo, int largura) {
        char[] linha = new char[largura];
        Arrays.fill(linha, ' ');
        preencherCampo(linha, 1, 2, codigo);
        preencherCampo(linha, 3, 7, "06572");
        return linha;
    }

    // Positions are one-based and inclusive, as in the layout.
    private void preencherCampo(char[] linha, int inicio, int fim, String valor) {
        assertTrue(valor.length() <= fim - inicio + 1);
        valor.getChars(0, valor.length(), linha, inicio - 1);
    }

    private String extrairCampo(String linha, int inicio, int fim) {
        return linha.substring(inicio - 1, fim).strip();
    }

    private String obterConta(String corpo) {
        return corpo + BankAccounts.dv033("0123", corpo);
    }

    @Test
    void hdiCtAccountsDocumentsAndVehicleRemainIndependent() {
        var layoutCt = catalog.layout(LAYOUT).path("registros");
        boolean ctEncontrado = false;

        for (var registro : layoutCt) {
            if (!registro.path("codigo").asText().equals("CT")) {
                continue;
            }

            int quantidade = 0;
            for (var campoCatalogo : registro.path("campos")) {
                if (campoCatalogo.path("nome").asText().equals("numeroDaContaParaDebito")
                        && ((campoCatalogo.path("inicio").asInt() == 279 && campoCatalogo.path("fim").asInt() == 285)
                                || (campoCatalogo.path("inicio").asInt() == 535
                                    && campoCatalogo.path("fim").asInt() == 549))) {
                    quantidade++;
                }
            }
            assertEquals(2, quantidade);
            ctEncontrado = true;
        }
        assertTrue(ctEncontrado);

        String primeiraConta = obterConta("123456");
        String segundaConta = obterConta("87654321");
        char[] registroCt = montarRegistro("CT", 909);
        preencherCampo(registroCt, 51, 64, CLIENT);
        preencherCampo(registroCt, 271, 273, "033");
        preencherCampo(registroCt, 274, 278, "00123");
        preencherCampo(registroCt, 279, 285, primeiraConta);
        preencherCampo(registroCt, 411, 440, "PESSOA SINTETICA");
        preencherCampo(registroCt, 441, 454, SPOUSE);
        preencherCampo(registroCt, 535, 549, segundaConta);
        char[] registroIt = montarRegistro("IT", 896);
        preencherCampo(registroIt, 84, 90, PLATE);
        preencherCampo(registroIt, 91, 110, VIN);
        preencherCampo(registroIt, 889, 896, FIPE);

        String origem = new String(registroCt) + "\r\n" + new String(registroIt) + "\r\n";
        var entrada = new Sanitizer.Input("BATCH", null, LAYOUT, "UTF-8",
                Base64.getEncoder().encodeToString(origem.getBytes(StandardCharsets.UTF_8)));
        var resultado = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(entrada), null));
        String saida = new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        String[] linhas = saida.split("\\r\\n", -1);
        assertEquals(3, linhas.length);
        assertEquals("", linhas[2]);
        assertEquals(909, linhas[0].length());
        assertEquals(896, linhas[1].length());
        assertEquals("03300123", extrairCampo(linhas[0], 271, 278));

        String primeiraContaNova = extrairCampo(linhas[0], 279, 285);
        String segundaContaNova = extrairCampo(linhas[0], 535, 549);
        assertNotEquals(primeiraConta, primeiraContaNova);
        assertNotEquals(segundaConta, segundaContaNova);
        assertEquals(primeiraConta.length(), primeiraContaNova.length());
        assertEquals(segundaConta.length(), segundaContaNova.length());
        assertNotEquals(primeiraContaNova, segundaContaNova);
        assertEquals(primeiraContaNova.substring(primeiraContaNova.length() - 1),
                BankAccounts.dv033("0123", primeiraContaNova.substring(0, primeiraContaNova.length() - 1)));
        assertEquals(segundaContaNova.substring(segundaContaNova.length() - 1),
                BankAccounts.dv033("0123", segundaContaNova.substring(0, segundaContaNova.length() - 1)));

        String clienteNovo = extrairCampo(linhas[0], 51, 64);
        String conjugeNovo = extrairCampo(linhas[0], 441, 454);
        assertNotEquals(CLIENT, clienteNovo);
        assertNotEquals(SPOUSE, conjugeNovo);
        assertNotEquals(clienteNovo, conjugeNovo);
        assertTrue(TaxDocument.validCpf(clienteNovo));
        assertTrue(TaxDocument.validCpf(conjugeNovo));
        assertNotEquals("PESSOA SINTETICA", extrairCampo(linhas[0], 411, 440));
        assertNotEquals(PLATE, extrairCampo(linhas[1], 84, 90));
        String chassiNovo = extrairCampo(linhas[1], 91, 110);
        assertNotEquals(VIN, chassiNovo);
        assertEquals(VIN.substring(0, 8), chassiNovo.substring(0, 8));
        assertEquals(VehicleIdentifiers.calcularDigitoVerificador(chassiNovo), chassiNovo.charAt(8));
        assertEquals(FIPE, extrairCampo(linhas[1], 889, 896));
        assertFalse(saida.contains(CLIENT));
        assertFalse(saida.contains(SPOUSE));
    }
}
