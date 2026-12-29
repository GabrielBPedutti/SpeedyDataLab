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

        String valor = original.replace("-", "").toUpperCase(Locale.ROOT);
        if (!valor.matches("[A-Z]{3}[0-9][A-Z0-9][0-9]{2}")) {
            throw new IllegalArgumentException("Placa fora dos formatos suportados; revise antes de sanitizar");
        }

        String numeroSerie = random.digits("plate:" + attempt, 3);
        String resultado = valor.substring(0, 3) + numeroSerie.charAt(0)
                + (Character.isLetter(valor.charAt(4))
                        ? String.valueOf((char) ('A' + Integer.parseInt(random.digits("letter:" + attempt, 2)) % 26))
                        : random.digits("number:" + attempt, 1))
                + numeroSerie.substring(1);
        return formatPlate(original, resultado);
    }

    public static String vin(String original, Synthetic random, int attempt) {
        String valor = original.toUpperCase(Locale.ROOT);
        if (!valor.matches("[A-HJ-NPR-Z0-9]{17}")) {
            throw new IllegalArgumentException(
                    "Chassi fora do VIN de 17 caracteres suportado; revise antes de sanitizar");
        }

        String resultado = null;
        boolean usaDigitoVerificador = "0123456789X".indexOf(valor.charAt(8)) >= 0;

        for (int tentativaNumeroSerie = 0; tentativaNumeroSerie < 1000; tentativaNumeroSerie++) {
            String candidato = valor.substring(0, 11) + random.digits("vin:" + attempt + ":" + tentativaNumeroSerie, 6);
            if (!usaDigitoVerificador || calcularDigitoVerificador(candidato) == valor.charAt(8)) {
                resultado = candidato;
                break;
            }
        }
        if (resultado == null) {
            throw new IllegalArgumentException("Nao foi possivel gerar serie compativel com o VIN");
        }

        return original.substring(0, 11) + resultado.substring(11);
    }

    public static String formatPlate(String original, String normalized) {
        if (!original.matches("(?i)[A-Z]{3}-?[0-9][A-Z0-9][0-9]{2}")) {
            throw new IllegalArgumentException("Placa fora dos formatos suportados; revise antes de sanitizar");
        }

        String resultado = original.substring(0, 3) + normalized.substring(3);
        if (Character.isLowerCase(original.replace("-", "").charAt(4))) {
            resultado = resultado.substring(0, 4) + Character.toLowerCase(resultado.charAt(4)) + resultado.substring(5);
        }

        return original.contains("-") ? resultado.substring(0, 3) + "-" + resultado.substring(3) : resultado;
    }

    static char calcularDigitoVerificador(String vin) {
        int[] pesos = { 8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2 };
        int soma = 0;
        String letras = "ABCDEFGHJKLMNPRSTUVWXYZ", valores = "12345678123457923456789";

        for (int indice = 0; indice < 17; indice++) {
            char caractere = Character.toUpperCase(vin.charAt(indice));
            int valorCaractere = Character.isDigit(caractere) ? caractere - '0'
                    : valores.charAt(letras.indexOf(caractere)) - '0';
            soma += valorCaractere * pesos[indice];
        }

        int resto = soma % 11;
        return resto == 10 ? 'X' : (char) ('0' + resto);
    }
}
