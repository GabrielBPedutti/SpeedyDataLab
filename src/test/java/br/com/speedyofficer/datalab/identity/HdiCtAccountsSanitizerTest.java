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

    private char[] record(String code, int width) {
        char[] line = new char[width];
        Arrays.fill(line, ' ');
        put(line, 1, 2, code);
        put(line, 3, 7, "06572");
        return line;
    }

    // Positions are one-based and inclusive, as in the layout.
    private void put(char[] line, int start, int end, String value) {
        assertTrue(value.length() <= end - start + 1);
        value.getChars(0, value.length(), line, start - 1);
    }

    private String field(String line, int start, int end) {
        return line.substring(start - 1, end).strip();
    }

    private String account(String body) {
        return body + BankAccounts.dv033("0123", body);
    }

    @Test
    void hdiCtAccountsDocumentsAndVehicleRemainIndependent() {
        var ctLayout = catalog.layout(LAYOUT).path("registros");
        boolean foundCt = false;
        for (var record : ctLayout) {
            if (!record.path("codigo").asText().equals("CT")) {
                continue;
            }
            int count = 0;
            for (var f : record.path("campos")) {
                if (f.path("nome").asText().equals("numeroDaContaParaDebito")
                        && ((f.path("inicio").asInt() == 279 && f.path("fim").asInt() == 285)
                                || (f.path("inicio").asInt() == 535 && f.path("fim").asInt() == 549))) {
                    count++;
                }
            }
            assertEquals(2, count);
            foundCt = true;
        }
        assertTrue(foundCt);

        String firstAccount = account("123456");
        String secondAccount = account("87654321");
        char[] ct = record("CT", 909);
        put(ct, 51, 64, CLIENT);
        put(ct, 271, 273, "033");
        put(ct, 274, 278, "00123");
        put(ct, 279, 285, firstAccount);
        put(ct, 411, 440, "PESSOA SINTETICA");
        put(ct, 441, 454, SPOUSE);
        put(ct, 535, 549, secondAccount);
        char[] it = record("IT", 896);
        put(it, 84, 90, PLATE);
        put(it, 91, 110, VIN);
        put(it, 889, 896, FIPE);

        String source = new String(ct) + "\r\n" + new String(it) + "\r\n";
        var input = new Sanitizer.Input("BATCH", null, LAYOUT, "UTF-8",
                Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8)));
        var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(input), null));
        String output = new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()),
                StandardCharsets.UTF_8);
        String[] lines = output.split("\\r\\n", -1);
        assertEquals(3, lines.length);
        assertEquals("", lines[2]);
        assertEquals(909, lines[0].length());
        assertEquals(896, lines[1].length());
        assertEquals("03300123", field(lines[0], 271, 278));

        String nextFirst = field(lines[0], 279, 285);
        String nextSecond = field(lines[0], 535, 549);
        assertNotEquals(firstAccount, nextFirst);
        assertNotEquals(secondAccount, nextSecond);
        assertEquals(firstAccount.length(), nextFirst.length());
        assertEquals(secondAccount.length(), nextSecond.length());
        assertNotEquals(nextFirst, nextSecond);
        assertEquals(nextFirst.substring(nextFirst.length() - 1),
                BankAccounts.dv033("0123", nextFirst.substring(0, nextFirst.length() - 1)));
        assertEquals(nextSecond.substring(nextSecond.length() - 1),
                BankAccounts.dv033("0123", nextSecond.substring(0, nextSecond.length() - 1)));

        String nextClient = field(lines[0], 51, 64);
        String nextSpouse = field(lines[0], 441, 454);
        assertNotEquals(CLIENT, nextClient);
        assertNotEquals(SPOUSE, nextSpouse);
        assertNotEquals(nextClient, nextSpouse);
        assertTrue(TaxDocument.validCpf(nextClient));
        assertTrue(TaxDocument.validCpf(nextSpouse));
        assertNotEquals("PESSOA SINTETICA", field(lines[0], 411, 440));
        assertNotEquals(PLATE, field(lines[1], 84, 90));
        String nextVin = field(lines[1], 91, 110);
        assertNotEquals(VIN, nextVin);
        assertEquals(VIN.substring(0, 8), nextVin.substring(0, 8));
        assertEquals(VehicleIdentifiers.checkDigit(nextVin), nextVin.charAt(8));
        assertEquals(FIPE, field(lines[1], 889, 896));
        assertFalse(output.contains(CLIENT));
        assertFalse(output.contains(SPOUSE));
    }
}
