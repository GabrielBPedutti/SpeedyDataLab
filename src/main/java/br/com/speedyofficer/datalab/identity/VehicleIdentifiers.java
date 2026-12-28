package br.com.speedyofficer.datalab.identity;

import java.util.*;

/** Replaces identifying serials while keeping the VIN vehicle descriptors and model year. */
public final class VehicleIdentifiers {

    private VehicleIdentifiers() {
    }

    public static String plate(String original, Synthetic random, int attempt) {
        if (!original.matches("(?i)[A-Z]{3}-?[0-9][A-Z0-9][0-9]{2}")) {
            throw new IllegalArgumentException("Placa fora dos formatos suportados; revise antes de sanitizar");
        }
        String value = original.replace("-", "").toUpperCase(Locale.ROOT);
        if (!value.matches("[A-Z]{3}[0-9][A-Z0-9][0-9]{2}")) {
            throw new IllegalArgumentException("Placa fora dos formatos suportados; revise antes de sanitizar");
        }
        String serial = random.digits("plate:" + attempt, 3);
        String result = value.substring(0, 3) + serial.charAt(0)
                + (Character.isLetter(value.charAt(4))
                        ? String.valueOf((char) ('A' + Integer.parseInt(random.digits("letter:" + attempt, 2)) % 26))
                        : random.digits("number:" + attempt, 1))
                + serial.substring(1);
        return formatPlate(original, result);
    }

    public static String vin(String original, Synthetic random, int attempt) {
        String value = original.toUpperCase(Locale.ROOT);
        if (!value.matches("[A-HJ-NPR-Z0-9]{17}")) {
            throw new IllegalArgumentException(
                    "Chassi fora do VIN de 17 caracteres suportado; revise antes de sanitizar");
        }
        String result = null;
        boolean usesCheckDigit = "0123456789X".indexOf(value.charAt(8)) >= 0;
        for (int serialAttempt = 0; serialAttempt < 1000; serialAttempt++) {
            String candidate = value.substring(0, 11) + random.digits("vin:" + attempt + ":" + serialAttempt, 6);
            if (!usesCheckDigit || checkDigit(candidate) == value.charAt(8)) {
                result = candidate;
                break;
            }
        }
        if (result == null) {
            throw new IllegalArgumentException("Nao foi possivel gerar serie compativel com o VIN");
        }
        return original.substring(0, 11) + result.substring(11);
    }

    public static String formatPlate(String original, String normalized) {
        if (!original.matches("(?i)[A-Z]{3}-?[0-9][A-Z0-9][0-9]{2}")) {
            throw new IllegalArgumentException("Placa fora dos formatos suportados; revise antes de sanitizar");
        }
        String result = original.substring(0, 3) + normalized.substring(3);
        if (Character.isLowerCase(original.replace("-", "").charAt(4))) {
            result = result.substring(0, 4) + Character.toLowerCase(result.charAt(4)) + result.substring(5);
        }
        return original.contains("-") ? result.substring(0, 3) + "-" + result.substring(3) : result;
    }

    static char checkDigit(String vin) {
        int[] weights = { 8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2 };
        int sum = 0;
        String letters = "ABCDEFGHJKLMNPRSTUVWXYZ", values = "12345678123457923456789";
        for (int i = 0; i < 17; i++) {
            char c = Character.toUpperCase(vin.charAt(i));
            int n = Character.isDigit(c) ? c - '0' : values.charAt(letters.indexOf(c)) - '0';
            sum += n * weights[i];
        }
        int remainder = sum % 11;
        return remainder == 10 ? 'X' : (char) ('0' + remainder);
    }
}
