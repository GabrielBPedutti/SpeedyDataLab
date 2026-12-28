package br.com.speedyofficer.datalab.identity;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BankAccountsTest {

    @Test
    void account033RetainsRelationsAndOriginalValidationOutcomes() {
        String body = "1234567", branch = "1234", dv = BankAccounts.dv033(branch, body);
        var accounts = new BankAccounts();
        accounts.register("0033", branch, "0000" + body, dv);
        accounts.register("033", "5678", body, dv);
        String replaced = accounts.replace(body), padded = accounts.replace("0000" + body),
                combined = accounts.replace("0000" + body + dv);
        assertNotEquals(body, replaced);
        assertEquals("0000" + replaced, padded);
        assertEquals(padded + dv, combined);
        assertEquals(dv, BankAccounts.dv033(branch, replaced));
        assertEquals(BankAccounts.dv033("5678", body).equals(dv), BankAccounts.dv033("5678", replaced).equals(dv));
        assertThrows(IllegalArgumentException.class, () -> new BankAccounts().register("341", branch, body, dv));
    }

    @Test
    void itauAccountPreservesBranchDigitAndOriginalValidityForPositiveAndNegativeInputs() {
        assertEquals("1", BankAccounts.dv341("1234", "12345"));
        for (String digit : new String[] { "1", "7" }) {
            var accounts = new BankAccounts();
            accounts.register("0341", "01234", "0012345", digit);
            String next = accounts.replace("0012345");
            assertNotEquals("0012345", next);
            assertEquals(7, next.length());
            assertEquals(BankAccounts.dv341("1234", "12345").equals(digit),
                    BankAccounts.dv341("1234", next.replaceFirst("^0+", "")).equals(digit));
            assertEquals(next + digit, accounts.replace("0012345" + digit));
        }
    }

    @Test
    void acceptsZeroPaddedBranchWithoutChangingBankAccountValidity() {
        var accounts = new BankAccounts();
        String body = "1234567", digit = BankAccounts.dv033("1234", body);
        accounts.register("033", "01234", body, digit);
        String next = accounts.replace(body);
        assertNotEquals(body, next);
        assertEquals(digit, BankAccounts.dv033("1234", next));
        assertThrows(IllegalArgumentException.class, () -> new BankAccounts().register("033", "12345", body, digit));
    }
}
