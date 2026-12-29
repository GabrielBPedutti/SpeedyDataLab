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

    String source(boolean valido, String banco) {
        var especificacao = new ScenarioSpec("SA", "XML", "RCF", List.of("EMISSAO"), 1589, LocalDate.of(2026, 10,
                5), false,
                Map.of(), Map.of(), List.of());
        var artefatoGerado = new Generator(catalog).generate(especificacao)
                .artifacts()
                .stream()
                .filter(artefato -> artefato.format().equals("BATCH"))
                .findFirst()
                .orElseThrow();
        String texto = new String(Base64.getDecoder().decode(artefatoGerado.contentBase64()), StandardCharsets.UTF_8);
        String corpo = "12345678", dv = BankAccounts.dv033("0123", corpo);
        if (!valido) {
            dv = String.valueOf((Integer.parseInt(dv) + 1) % 10);
        }

        var textoMontado = new StringBuilder();
        for (String linha : texto.split("\r\n")) {
            if (linha.startsWith("CT")) {
                var caracteres = linha.toCharArray();
                banco.getChars(0, 3, caracteres, 270);
                "00123".getChars(0, 5, caracteres, 273);
                String conta = corpo + dv + " ".repeat(6);
                conta.getChars(0, 15, caracteres, 534);
                linha = new String(caracteres);
            }
            textoMontado.append(linha).append("\r\n");
        }

        return textoMontado.toString();
    }

    String sanitize(String origem) {
        var entrada = new Sanitizer.Input("BATCH", null, "SA-TProcessamentoTipado1589Apolice", "UTF-8",
                Base64.getEncoder().encodeToString(origem.getBytes(StandardCharsets.UTF_8)));
        var resultado = new Sanitizer(catalog).sanitize(new Sanitizer.Request(List.of(entrada), List.of()));
        return new String(Base64.getDecoder().decode(resultado.files().get(0).contentBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void validAndInvalidDvStatusRemainWhileAccountChanges() {
        for (boolean valido : List.of(true, false)) {
            String antes = source(valido, "033"), depois = sanitize(antes);
            String primeiro = antes.lines().filter(linhaRegistro -> linhaRegistro.startsWith("CT")).findFirst()
                    .orElseThrow(),
                    segundo = depois.lines().filter(linhaRegistro -> linhaRegistro.startsWith("CT")).findFirst()
                            .orElseThrow();
            String anterior = primeiro.substring(534, 549).strip(), proximo = segundo.substring(534, 549).strip();
            assertNotEquals(anterior, proximo);
            assertEquals(anterior.length(), proximo.length());
            assertEquals(primeiro.substring(270, 278), segundo.substring(270, 278));
            assertEquals(valido, BankAccounts.dv033("0123", proximo.substring(0, proximo.length() - 1))
                    .equals(proximo.substring(proximo.length() - 1)));
        }
    }

    @Test
    void otherBankRemainsBlocked() {
        assertThrows(IllegalArgumentException.class, () -> sanitize(source(true, "237")));
    }

    @Test
    void unsupportedAgencyWidthRemainsBlocked() {
        String origem = source(true, "033");
        var conta = new BankAccounts();
        String alterado = origem.lines()
                .map(linha -> linha.startsWith("CT") ? linha.substring(0, 273) + "12345" + linha.substring(278) : linha)
                .reduce("", (primeiroValor, segundoValor) -> primeiroValor + segundoValor + "\r\n");
        assertThrows(IllegalArgumentException.class, () -> conta.collectCtAccounts(alterado));
    }
}
