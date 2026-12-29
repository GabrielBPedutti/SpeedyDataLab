package br.com.speedyofficer.datalab.identity;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BankAccountsTest {

    @Test
    void account033RetainsRelationsAndOriginalValidationOutcomes() {
        String corpo = "1234567", ramo = "1234", dv = BankAccounts.dv033(ramo, corpo);
        var contas = new BankAccounts();
        contas.registrarConta("0033", ramo, "0000" + corpo, dv);
        contas.registrarConta("033", "5678", corpo, dv);
        String substituido = contas.replace(corpo), preenchido = contas.replace("0000" + corpo),
                combinado = contas.replace("0000" + corpo + dv);
        assertNotEquals(corpo, substituido);
        assertEquals("0000" + substituido, preenchido);
        assertEquals(preenchido + dv, combinado);
        assertEquals(dv, BankAccounts.dv033(ramo, substituido));
        assertEquals(BankAccounts.dv033("5678", corpo).equals(dv), BankAccounts.dv033("5678", substituido).equals(dv));
        assertThrows(IllegalArgumentException.class, () -> new BankAccounts().registrarConta("341", ramo, corpo, dv));
    }

    @Test
    void itauAccountPreservesBranchDigitAndOriginalValidityForPositiveAndNegativeInputs() {
        assertEquals("1", BankAccounts.calcularDigitoItau("1234", "12345"));
        for (String digito : new String[] { "1", "7" }) {
            var contas = new BankAccounts();
            contas.registrarConta("0341", "01234", "0012345", digito);
            String proximo = contas.replace("0012345");
            assertNotEquals("0012345", proximo);
            assertEquals(7, proximo.length());
            assertEquals(BankAccounts.calcularDigitoItau("1234", "12345").equals(digito),
                    BankAccounts.calcularDigitoItau("1234", proximo.replaceFirst("^0+", "")).equals(digito));
            assertEquals(proximo + digito, contas.replace("0012345" + digito));
        }
    }

    @Test
    void acceptsZeroPaddedBranchWithoutChangingBankAccountValidity() {
        var contas = new BankAccounts();
        String corpo = "1234567", digito = BankAccounts.dv033("1234", corpo);
        contas.registrarConta("033", "01234", corpo, digito);
        String proximo = contas.replace(corpo);
        assertNotEquals(corpo, proximo);
        assertEquals(digito, BankAccounts.dv033("1234", proximo));
        assertThrows(IllegalArgumentException.class, () -> new BankAccounts().registrarConta("033", "12345", corpo,
                digito));
    }
}
