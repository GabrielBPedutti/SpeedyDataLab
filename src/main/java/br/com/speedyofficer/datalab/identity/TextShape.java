package br.com.speedyofficer.datalab.identity;

import java.util.Random;

/** Replaces ordinary letters/digits without changing accents or text geometry. */
public final class TextShape {

    private TextShape() {
    }

    public static String replace(String value, long seed) {
        Random aleatorio = new Random(seed);
        StringBuilder resultado = new StringBuilder(value.length());

        for (char caractere : value.toCharArray()) {
            if (caractere >= '0' && caractere <= '9') {
                resultado.append((char) ('0' + (caractere - '0' + 1 + aleatorio.nextInt(9)) % 10));
                continue;
            }
            char minusculo = Character.toLowerCase(caractere);
            if (minusculo >= 'a' && minusculo <= 'z') {
                String alfabeto = "aeiou".indexOf(minusculo) >= 0 ? "aeiou" : "bcdfghjklmnpqrstvwxyz";
                int indice = alfabeto.indexOf(minusculo);
                char alterado = alfabeto.charAt((indice + 1
                        + aleatorio.nextInt(alfabeto.length() - 1)) % alfabeto.length());
                resultado.append(Character.isUpperCase(caractere) ? Character.toUpperCase(alterado) : alterado);
            } else {
                resultado.append(caractere);
            }
        }

        return resultado.toString();
    }
}
