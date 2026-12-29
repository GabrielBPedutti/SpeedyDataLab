package br.com.speedyofficer.datalab.sanitization;

import br.com.speedyofficer.datalab.identity.Synthetic;
import br.com.speedyofficer.datalab.identity.TextShape;

import java.util.Locale;
import java.util.Random;

/** Fictional values for display. Never derives initials or a mail domain from customer data. */
final class FictionalText {

    private FictionalText() {
    }

    private static final String[] NOMES = { "Ana", "Lucas", "Mariana", "Ricardo", "Beatriz", "Bruno", "Paula",
            "Gabriel", "Camila", "Felipe", "Carla", "Pedro", "Luiza", "Carlos", "Helena", "Rafael", "Alice", "Daniel",
            "Laura", "Gustavo", "Julia", "Marcos", "Isabela", "Tiago", "Renata", "Joao", "Larissa", "Diego", "Vanessa",
            "Leonardo", "Bianca", "Andre" };
    private static final String[] SOBRENOMES = { "Silva", "Oliveira", "Santos", "Costa", "Almeida", "Souza", "Lima",
            "Pereira", "Rocha", "Martins", "Ribeiro", "Ferreira", "Barbosa", "Araujo", "Campos", "Freitas", "Mendes",
            "Carvalho", "Lopes", "Moreira", "Rodrigues", "Gomes", "Nunes", "Dias" };
    private static final String[] LOGRADOUROS = { "Rua das Flores", "Rua das Acacias", "Avenida Central",
            "Rua das Palmeiras", "Rua dos Pinheiros", "Rua do Sol" };
    private static final String[] BAIRROS = { "Vila Nova", "Jardim Primavera", "Centro", "Vila Verde", "Boa Vista",
            "Jardim das Flores" };
    private static final String[] CIDADES = { "Campinas", "Sorocaba", "Santos", "Curitiba", "Recife", "Fortaleza",
            "Joinville", "Natal" };

    private static String escolherTexto(Random aleatorio, String[] opcoes) {
        return opcoes[aleatorio.nextInt(opcoes.length)];
    }

    private static String ajustarAoComprimento(int limite, String... opcoes) {
        for (String opcao : opcoes) {
            if (limite <= 0 || opcao.length() <= limite) {
                return opcao;
            }
        }
        throw new IllegalArgumentException("Campo curto demais para um valor ficticio seguro");
    }

    static String substituirValor(String acao, String campo, String original, int limite, long semente, long chave) {
        Random aleatorio = new Random(semente);
        for (int tentativa = 0; tentativa < 32; tentativa++) {
            String primeiro = escolherTexto(aleatorio, NOMES), ultimo = escolherTexto(aleatorio, SOBRENOMES);
            String resultado = switch (acao) {
                case "NAME" -> ajustarAoComprimento(limite, primeiro + " Teste " + ultimo, primeiro + " Teste",
                        primeiro + " " + ultimo, primeiro,
                        escolherTexto(aleatorio, new String[] { "Ana", "Leo", "Ivo", "Bia" }), primeiro.substring(0, 2),
                        primeiro.substring(0, 1));
                case "EMAIL" -> {
                    String numero = Integer.toString(10 + Math.floorMod(chave + tentativa, 90));
                    String local = (primeiro + "." + ultimo).toLowerCase(Locale.ROOT);
                    String nomeCurto = primeiro.toLowerCase(Locale.ROOT);
                    yield ajustarAoComprimento(limite, local + numero + "@teste.invalid", local + "@teste.invalid",
                            nomeCurto + numero + "@teste.invalid", nomeCurto + "@teste.invalid", nomeCurto + "@t.test",
                            nomeCurto.charAt(0) + numero + "@t.test", nomeCurto.charAt(0) + "@t.test");
                }
                case "ADDRESS" -> montarEndereco(campo, original, limite, aleatorio);
                default -> throw new IllegalArgumentException("Tratamento textual desconhecido");
            };
            if (!acao.equals("EMAIL") && original.equals(original.toUpperCase(Locale.ROOT))
                    && !original.equals(original.toLowerCase(Locale.ROOT))) {
                resultado = resultado.toUpperCase(Locale.ROOT);
            }
            if (!resultado.equalsIgnoreCase(original.strip())) {
                return resultado;
            }
        }
        throw new IllegalArgumentException("Nao foi possivel gerar texto ficticio distinto no espaco disponivel");
    }

    private static String montarEndereco(String campo, String original, int limite, Random aleatorio) {
        if (original.chars().noneMatch(Character::isLetter)) {
            return TextShape.replace(original, aleatorio.nextLong());
        }

        String nome = Synthetic.normalized(campo);
        int numero = 1 + aleatorio.nextInt(99);
        if (nome.contains("bairro")) {
            return ajustarAoComprimento(limite, escolherTexto(aleatorio, BAIRROS), "Centro", "Vila", "Sul", "JD", "B");
        }
        if (FieldPolicies.isNomeDeCidade(campo)) {
            return ajustarAoComprimento(limite, escolherTexto(aleatorio, CIDADES), "Natal", "Itu", "SP", "A");
        }
        if (nome.contains("compl")) {
            return ajustarAoComprimento(limite, "Apto " + numero, "Ap " + numero, "A" + numero, "B" + numero % 10, "A");
        }

        return ajustarAoComprimento(limite, escolherTexto(aleatorio, LOGRADOUROS), "Rua do Sol", "Rua A", "Via", "R");
    }
}
