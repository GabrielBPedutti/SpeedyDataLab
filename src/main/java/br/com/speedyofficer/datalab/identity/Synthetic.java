package br.com.speedyofficer.datalab.identity;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.text.Normalizer;
import java.util.*;

public final class Synthetic {

    private final long seed;

    public Synthetic(long seed) {
        this.seed = seed;
    }

    public static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public String digits(String key, int count) {
        StringBuilder s = new StringBuilder();
        int block = 0;
        while (s.length() < count) {
            byte[] b = HexFormat.of()
                    .parseHex(hash((seed + ":" + key + ":" + block++).getBytes(StandardCharsets.UTF_8)));
            for (byte v : b) {
                s.append((v & 255) % 10);
            }
        }
        return s.substring(0, count);
    }

    public String name(String entity) {
        String[] a = { "Ana", "Bruno", "Carla", "Daniel", "Elisa", "Fabio", "Helena", "Igor" };
        String[] b = { "Silva", "Costa", "Lima", "Souza", "Oliveira", "Alves" };
        return a[Integer.parseInt(digits(entity + "first", 2)) % a.length] + " "
                + b[Integer.parseInt(digits(entity + "last", 2)) % b.length] + " Teste";
    }

    public String cpf(String entity) {
        String n = digits(entity + "cpf", 9);
        if (n.chars().distinct().count() == 1) {
            n = (n.charAt(0) == '1' ? "2" : "1") + n.substring(1);
        }
        for (int count = 9; count <= 10; count++) {
            int sum = 0;
            for (int i = 0; i < count; i++) {
                sum += (n.charAt(i) - '0') * (count + 1 - i);
            }
            int digit = 11 - sum % 11;
            n += digit >= 10 ? 0 : digit;
        }
        return n;
    }

    public static String normalized(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-zA-Z0-9]", "")
                .toLowerCase(Locale.ROOT);
    }
}
