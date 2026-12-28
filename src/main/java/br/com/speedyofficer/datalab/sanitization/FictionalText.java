package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TextShape;

import java.util.Locale;
import java.util.Random;

/** Fictional values for display. Never derives initials or a mail domain from customer data. */
final class FictionalText {

    private FictionalText() {
    }

    private static final String[] FIRST = { "Ana", "Lucas", "Mariana", "Ricardo", "Beatriz", "Bruno", "Paula",
            "Gabriel", "Camila", "Felipe", "Carla", "Pedro", "Luiza", "Carlos", "Helena", "Rafael", "Alice", "Daniel",
            "Laura", "Gustavo", "Julia", "Marcos", "Isabela", "Tiago", "Renata", "Joao", "Larissa", "Diego", "Vanessa",
            "Leonardo", "Bianca", "Andre" };
    private static final String[] LAST = { "Silva", "Oliveira", "Santos", "Costa", "Almeida", "Souza", "Lima",
            "Pereira", "Rocha", "Martins", "Ribeiro", "Ferreira", "Barbosa", "Araujo", "Campos", "Freitas", "Mendes",
            "Carvalho", "Lopes", "Moreira", "Rodrigues", "Gomes", "Nunes", "Dias" };
    private static final String[] STREETS = { "Rua das Flores", "Rua das Acacias", "Avenida Central",
            "Rua das Palmeiras", "Rua dos Pinheiros", "Rua do Sol" };
    private static final String[] DISTRICTS = { "Vila Nova", "Jardim Primavera", "Centro", "Vila Verde", "Boa Vista",
            "Jardim das Flores" };
    private static final String[] CITIES = { "Campinas", "Sorocaba", "Santos", "Curitiba", "Recife", "Fortaleza",
            "Joinville", "Natal" };

    private static String pick(Random random, String[] options) {
        return options[random.nextInt(options.length)];
    }

    private static String fit(int limit, String... options) {
        for (String option : options) {
            if (limit <= 0 || option.length() <= limit) {
                return option;
            }
        }
        throw new IllegalArgumentException("Campo curto demais para um valor ficticio seguro");
    }

    static String replace(String action, String field, String original, int limit, long seed, long key) {
        Random random = new Random(seed);
        for (int attempt = 0; attempt < 32; attempt++) {
            String first = pick(random, FIRST), last = pick(random, LAST);
            String result = switch (action) {
                case "NAME" -> fit(limit, first + " Teste " + last, first + " Teste", first + " " + last, first,
                        pick(random, new String[] { "Ana", "Leo", "Ivo", "Bia" }), first.substring(0, 2),
                        first.substring(0, 1));
                case "EMAIL" -> {
                    String number = Integer.toString(10 + Math.floorMod(key + attempt, 90));
                    String local = (first + "." + last).toLowerCase(Locale.ROOT);
                    String shortName = first.toLowerCase(Locale.ROOT);
                    yield fit(limit, local + number + "@teste.invalid", local + "@teste.invalid",
                            shortName + number + "@teste.invalid", shortName + "@teste.invalid", shortName + "@t.test",
                            shortName.charAt(0) + number + "@t.test", shortName.charAt(0) + "@t.test");
                }
                case "ADDRESS" -> address(field, original, limit, random);
                default -> throw new IllegalArgumentException("Tratamento textual desconhecido");
            };
            if (!action.equals("EMAIL") && original.equals(original.toUpperCase(Locale.ROOT))
                    && !original.equals(original.toLowerCase(Locale.ROOT))) {
                result = result.toUpperCase(Locale.ROOT);
            }
            if (!result.equalsIgnoreCase(original.strip())) {
                return result;
            }
        }
        throw new IllegalArgumentException("Nao foi possivel gerar texto ficticio distinto no espaco disponivel");
    }

    private static String address(String field, String original, int limit, Random random) {
        if (original.chars().noneMatch(Character::isLetter)) {
            return TextShape.replace(original, random.nextLong());
        }
        String name = Synthetic.normalized(field);
        int number = 1 + random.nextInt(99);
        if (name.contains("bairro")) {
            return fit(limit, pick(random, DISTRICTS), "Centro", "Vila", "Sul", "JD", "B");
        }
        if (FieldPolicies.cityName(field)) {
            return fit(limit, pick(random, CITIES), "Natal", "Itu", "SP", "A");
        }
        if (name.contains("compl")) {
            return fit(limit, "Apto " + number, "Ap " + number, "A" + number, "B" + number % 10, "A");
        }
        return fit(limit, pick(random, STREETS), "Rua do Sol", "Rua A", "Via", "R");
    }
}
