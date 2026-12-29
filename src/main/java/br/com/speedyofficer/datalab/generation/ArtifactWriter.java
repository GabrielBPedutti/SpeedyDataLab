package br.com.speedyofficer.datalab.generation;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.identity.Synthetic;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

import static br.com.speedyofficer.datalab.model.Model.Artifact;
import static br.com.speedyofficer.datalab.model.Model.Mutation;
import static br.com.speedyofficer.datalab.model.Model.ScenarioSpec;

final class ArtifactWriter {

    private static final MutationEngine motorDeMutacoes = new MutationEngine();

    private ArtifactWriter() {
    }

    static byte[] obterBytes(Object objeto) {
        try {
            return Catalog.JSON.writeValueAsBytes(objeto);
        } catch (IOException excecao) {
            throw new IllegalStateException(excecao);
        }
    }

    static String adicionarArtefato(List<Artifact> saida, String nome, String movimento, String direcao, String formato,
            Charset codificacao, byte[] base, ScenarioSpec especificacao) {
        List<Mutation> aplicado = new ArrayList<>();
        byte[] payload = base;

        for (Mutation mutacaoDoArtefato : especificacao.mutations()
                .stream()
                .sorted(Comparator.comparingInt(mutacao -> MutationEngine.stage(mutacao.id())))
                .toList()) {
            var definicao = MutationEngine.definition(mutacaoDoArtefato.id());
            if (definicao.formats().contains(formato) && (mutacaoDoArtefato.artifact() == null
                    || mutacaoDoArtefato.artifact().equals(nome))) {
                payload = motorDeMutacoes.apply(payload, formato, codificacao, mutacaoDoArtefato);
                aplicado.add(mutacaoDoArtefato);
            }
        }

        for (Mutation mutacaoDoArtefato : aplicado) {
            if (mutacaoDoArtefato.id().equals("FILENAME")) {
                nome = String.valueOf(mutacaoDoArtefato.parameters().getOrDefault("name", "incompativel.bin"));
            }
        }
        if (!nome.matches("[A-Za-z0-9_.-]+") || nome.contains("..")) {
            throw new IllegalArgumentException("Nome de artefato invalido");
        }

        for (Artifact artefato : saida) {
            if (artefato.name().equals(nome)) {
                throw new IllegalArgumentException("Nome de arquivo duplicado");
            }
        }
        saida.add(new Artifact(nome, movimento, direcao, formato, codificacao.name(), Synthetic.hash(payload),
                Synthetic.hash(base), Base64.getEncoder().encodeToString(payload),
                Base64.getEncoder().encodeToString(base), List.copyOf(aplicado)));
        return nome;
    }
}
