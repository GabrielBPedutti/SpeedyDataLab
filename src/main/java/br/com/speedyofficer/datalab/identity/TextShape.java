package br.com.speedyofficer.datalab.identity;

import java.util.Random;

/** Replaces ordinary letters/digits without changing accents or text geometry. */
public final class TextShape {

    private TextShape() {
    }

    public static String replace(String value, long seed) {
        Random random = new Random(seed);
        StringBuilder result = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            if (c >= '0' && c <= '9') {
                result.append((char) ('0' + (c - '0' + 1 + random.nextInt(9)) % 10));
                continue;
            }
            char lower = Character.toLowerCase(c);
            if (lower >= 'a' && lower <= 'z') {
                String alphabet = "aeiou".indexOf(lower) >= 0 ? "aeiou" : "bcdfghjklmnpqrstvwxyz";
                int index = alphabet.indexOf(lower);
                char changed = alphabet.charAt((index + 1 + random.nextInt(alphabet.length() - 1)) % alphabet.length());
                result.append(Character.isUpperCase(c) ? Character.toUpperCase(changed) : changed);
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }
}
