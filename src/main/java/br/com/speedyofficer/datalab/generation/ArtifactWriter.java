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

    private static final MutationEngine mutations = new MutationEngine();

    private ArtifactWriter() {
    }

    static byte[] bytes(Object o) {
        try {
            return Catalog.JSON.writeValueAsBytes(o);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String add(List<Artifact> out, String name, String movement, String direction, String format,
            Charset encoding, byte[] base, ScenarioSpec s) {
        List<Mutation> applied = new ArrayList<>();
        byte[] payload = base;
        for (Mutation m : s.mutations()
                .stream()
                .sorted(Comparator.comparingInt(x -> MutationEngine.stage(x.id())))
                .toList()) {
            var def = MutationEngine.definition(m.id());
            if (def.formats().contains(format) && (m.artifact() == null || m.artifact().equals(name))) {
                payload = mutations.apply(payload, format, encoding, m);
                applied.add(m);
            }
        }
        for (Mutation m : applied) {
            if (m.id().equals("FILENAME")) {
                name = String.valueOf(m.parameters().getOrDefault("name", "incompativel.bin"));
            }
        }
        if (!name.matches("[A-Za-z0-9_.-]+") || name.contains("..")) {
            throw new IllegalArgumentException("Nome de artefato invalido");
        }
        for (Artifact a : out) {
            if (a.name().equals(name)) {
                throw new IllegalArgumentException("Nome de arquivo duplicado");
            }
        }
        out.add(new Artifact(name, movement, direction, format, encoding.name(), Synthetic.hash(payload),
                Synthetic.hash(base), Base64.getEncoder().encodeToString(payload),
                Base64.getEncoder().encodeToString(base), List.copyOf(applied)));
        return name;
    }
}
