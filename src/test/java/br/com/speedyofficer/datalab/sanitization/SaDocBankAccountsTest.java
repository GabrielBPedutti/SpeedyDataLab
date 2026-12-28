package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.generation.Generator;
import br.com.speedyofficer.datalab.identity.BankAccounts;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static br.com.speedyofficer.datalab.model.Model.*;

class SaDocBankAccountsTest {

    final Catalog catalog = new Catalog();

    String source(boolean valid, String bank) {
        var spec = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10, 5), false,
                Map.of(), Map.of(), List.of());
        var artifact = new Generator(catalog).generate(spec)
                .artifacts()
                .stream()
                .filter(a -> a.format().equals("BATCH"))
                .findFirst()
                .orElseThrow();
        String text = new String(Base64.getDecoder().decode(artifact.contentBase64()), StandardCharsets.UTF_8);
        String body = "12345678", dv = BankAccounts.dv033("0123", body);
        if (!valid) {
            dv = String.valueOf((Integer.parseInt(dv) + 1) % 10);
        }
        var out = new StringBuilder();
        for (String line : text.split("\r\n")) {
            if (line.startsWith("CT")) {
                var chars = line.toCharArray();
                bank.getChars(0, 3, chars, 270);
                "00123".getChars(0, 5, chars, 273);
                String account = body + dv + " ".repeat(6);
                account.getChars(0, 15, chars, 534);
                line = new String(chars);
            }
            out.append(line).append("\r\n");
        }
        return out.toString();
    }

    String sanitize(String source) {
        var input = new Sanitizer.Input("BATCH", null, "SA-TProcessamentoTipado1589Apolice", "UTF-8",
                Base64.getEncoder().encodeToString(source.getBytes(StandardCharsets.UTF_8)));
        var result = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(input), List.of()));
        return new String(Base64.getDecoder().decode(result.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void validAndInvalidDvStatusRemainWhileAccountChanges() {
        for (boolean valid : List.of(true, false)) {
            String before = source(valid, "033"), after = sanitize(before);
            String first = before.lines().filter(l -> l.startsWith("CT")).findFirst().orElseThrow(),
                    second = after.lines().filter(l -> l.startsWith("CT")).findFirst().orElseThrow();
            String old = first.substring(534, 549).strip(), next = second.substring(534, 549).strip();
            assertNotEquals(old, next);
            assertEquals(old.length(), next.length());
            assertEquals(first.substring(270, 278), second.substring(270, 278));
            assertEquals(valid, BankAccounts.dv033("0123", next.substring(0, next.length() - 1))
                    .equals(next.substring(next.length() - 1)));
        }
    }

    @Test
    void otherBankRemainsBlocked() {
        assertThrows(IllegalArgumentException.class, () -> sanitize(source(true, "237")));
    }

    @Test
    void unsupportedAgencyWidthRemainsBlocked() {
        String source = source(true, "033");
        var account = new BankAccounts();
        String changed = source.lines()
                .map(line -> line.startsWith("CT") ? line.substring(0, 273) + "12345" + line.substring(278) : line)
                .reduce("", (a, b) -> a + b + "\r\n");
        assertThrows(IllegalArgumentException.class, () -> account.collectCtAccounts(changed));
    }
}
