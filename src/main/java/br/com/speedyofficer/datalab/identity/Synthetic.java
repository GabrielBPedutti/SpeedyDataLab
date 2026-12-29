package br.com.speedyofficer.datalab.identity;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.text.Normalizer;
import java.util.*;

public final class Synthetic {

    private final long sementeDeGeracao;

    public Synthetic(long semente) {
        this.sementeDeGeracao = semente;
    }

    public static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException excecao) {
            throw new IllegalStateException(excecao);
        }
    }

    public String digits(String key, int count) {
        StringBuilder texto = new StringBuilder();
        int bloco = 0;

        while (texto.length() < count) {
            byte[] bytesConteudo = HexFormat.of()
                    .parseHex(hash((sementeDeGeracao + ":" + key + ":" + bloco++).getBytes(StandardCharsets.UTF_8)));
            for (byte byteDoResumo : bytesConteudo) {
                texto.append((byteDoResumo & 255) % 10);
            }
        }

        return texto.substring(0, count);
    }

    public String name(String entity) {
        String[] primeiroValor = { "Ana", "Bruno", "Carla", "Daniel", "Elisa", "Fabio", "Helena", "Igor" };
        String[] sobrenomes = { "Silva", "Costa", "Lima", "Souza", "Oliveira", "Alves" };
        return primeiroValor[Integer.parseInt(digits(entity + "first", 2)) % primeiroValor.length] + " "
                + sobrenomes[Integer.parseInt(digits(entity + "last", 2)) % sobrenomes.length] + " Teste";
    }

    public String cpf(String entity) {
        String digitosCpf = digits(entity + "cpf", 9);
        if (digitosCpf.chars().distinct().count() == 1) {
            digitosCpf = (digitosCpf.charAt(0) == '1' ? "2" : "1") + digitosCpf.substring(1);
        }

        for (int quantidade = 9; quantidade <= 10; quantidade++) {
            int soma = 0;
            for (int indice = 0; indice < quantidade; indice++) {
                soma += (digitosCpf.charAt(indice) - '0') * (quantidade + 1 - indice);
            }

            int digito = 11 - soma % 11;
            digitosCpf += digito >= 10 ? 0 : digito;
        }

        return digitosCpf;
    }

    public static String normalized(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-zA-Z0-9]", "")
                .toLowerCase(Locale.ROOT);
    }
}
