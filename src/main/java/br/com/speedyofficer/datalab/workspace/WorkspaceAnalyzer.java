package br.com.speedyofficer.datalab.workspace;

import br.com.speedyofficer.datalab.catalog.Catalog;
import br.com.speedyofficer.datalab.scenario.ScenarioImport;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Case;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Field;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.File;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Group;
import br.com.speedyofficer.datalab.workspace.MassaWorkspace.Movement;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Analysis;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Part;
import br.com.speedyofficer.datalab.workspace.WorkspaceData.Slot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.speedyofficer.datalab.workspace.WorkspaceContent.error;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.movementLabel;
import static br.com.speedyofficer.datalab.workspace.WorkspaceFields.semantic;

final class WorkspaceAnalyzer {

    private final WorkspaceReader reader;

    WorkspaceAnalyzer(Catalog catalog) {
        this.reader = new WorkspaceReader(catalog);
    }

    Analysis analyze(List<File> files, String hint) {
        var parts = new ArrayList<Part>();
        var slots = new LinkedHashMap<String, Slot>();
        Set<String> ids = new HashSet<>();
        for (File file : files) {
            if (!ids.add(file.id())) {
                throw error("Identificador de arquivo repetido");
            }
            List<Part> found = reader.read(file, hint);
            parts.addAll(found);
            for (Part p : found) {
                reader.identify(p, file, hint);
                for (Slot s : p.slots) {
                    Slot prior = slots.putIfAbsent(s.field().id(), s);
                    if (prior != null && !prior.equals(s)) {
                        throw error("Identificador de campo repetido");
                    }
                }
            }
        }
        for (Part p : parts) {
            if (p.product.isBlank()) {
                var products = new HashSet<String>();
                for (Part peer : parts) {
                    if (!peer.product.isBlank() && (!p.proposal.isBlank() && p.proposalKind.equals(peer.proposalKind)
                            && p.proposal.equals(peer.proposal)
                            || !p.policy.isBlank() && p.policy.equals(peer.policy)
                            || p.references.entrySet()
                                    .stream()
                                    .anyMatch(e -> e.getValue().equals(peer.references.get(e.getKey()))))) {
                        products.add(peer.product);
                    }
                }
                if (products.size() == 1) {
                    p.product = products.iterator().next();
                }
            }
        }
        int[] parent = new int[parts.size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        Map<String, Integer> proposals = new HashMap<>(), policies = new HashMap<>(), references = new HashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            link(parent, proposals, p.product + ":" + p.proposalKind + ":" + p.proposal, p.proposal, i);
            link(parent, policies, p.product + ":" + p.policy, p.policy, i);
            String internal = p.references.get("PROPOSAL_AC");
            if (internal != null) {
                link(parent, references, p.product + ":PROPOSAL_AC:" + internal, internal, i);
            }
        }
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            Integer previous = policies.get(p.product + ":" + p.previous);
            if (!p.previous.isBlank() && previous != null) {
                parent[find(parent, i)] = find(parent, previous);
            }
        }
        var anchoredRoots = new HashSet<Integer>();
        for (int i = 0; i < parts.size(); i++) {
            if (anchored(List.of(parts.get(i)))) {
                anchoredRoots.add(find(parent, i));
            }
        }
        for (int i = 0; i < parts.size(); i++) {
            if (!anchoredRoots.contains(find(parent, i))) {
                Part p = parts.get(i);
                for (var reference : p.references.entrySet()) {
                    if (!reference.getKey().equals("PROPOSAL_AC")) {
                        link(parent, references, p.product + ":" + reference.getKey() + ":" + reference.getValue(),
                                reference.getValue(), i);
                    }
                }
            }
        }
        var groups = new LinkedHashMap<Integer, List<Part>>();
        for (int i = 0; i < parts.size(); i++) {
            groups.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(parts.get(i));
        }
        // A quotation can precede several independent proposals. Attach shared ancestors without
        // joining those proposals merely because their quotation/calculation reference is equal.
        var anchored = groups.values().stream().filter(WorkspaceAnalyzer::anchored).toList();
        var attached = new HashSet<Integer>();
        for (var entry : groups.entrySet()) {
            if (!anchored(entry.getValue())) {
                List<Part> pipeline = entry.getValue();
                for (List<Part> anchor : anchored) {
                    boolean related = pipeline.stream()
                            .anyMatch(a -> anchor.stream()
                                    .anyMatch(b -> a.product.equals(b.product) && a.references.entrySet()
                                            .stream()
                                            .anyMatch(r -> !r.getKey().equals("PROPOSAL_AC")
                                                    && r.getValue().equals(b.references.get(r.getKey())))));
                    if (related) {
                        for (Part p : pipeline) {
                            if (!anchor.contains(p)) {
                                anchor.add(p);
                            }
                        }
                        attached.add(entry.getKey());
                    }
                }
            }
        }
        attached.forEach(groups::remove);
        var cases = new ArrayList<Case>();
        var caseParts = new LinkedHashMap<String, List<Part>>();
        var aliases = new LinkedHashMap<String, List<Slot>>();
        for (var group : groups.values()) {
            group.sort(Comparator.comparingInt((Part p) -> order(files, p))
                    .thenComparingInt(p -> p.lines.isEmpty() ? 0 : p.lines.iterator().next()));
            Part first = group.stream()
                    .filter(p -> p.movement.equals("EMISSAO") && !p.proposal.isBlank())
                    .findFirst()
                    .orElseGet(
                            () -> group.stream().filter(p -> !p.proposal.isBlank()).findFirst().orElse(group.get(0)));
            String label = !first.proposal.isBlank() ? "Proposta " + first.proposal
                    : !first.policy.isBlank() ? "Apolice " + first.policy : "Arquivo " + (cases.size() + 1);
            var movements = new ArrayList<Movement>();
            for (Part p : group) {
                var subjects = new LinkedHashMap<String, List<Field>>();
                for (Slot s : p.slots) {
                    if (WorkspaceFieldPresentation.visible(s.field().name(), s.field().path())) {
                        subjects.computeIfAbsent(s.field().label().equals("Número do documento da cotação")
                                || semantic(s.field().name()).equals("proposal") ? "Proposta"
                                        : WorkspaceFieldPresentation.subject(s.field().name(), s.field().path()),
                                k -> new ArrayList<>()).add(s.field());
                    }
                }
                var fieldGroups = new ArrayList<Group>();
                subjects.forEach(
                        (name, fields) -> fieldGroups.add(new Group(p.id + ":" + name, name, List.copyOf(fields))));
                String movementTitle = movementLabel(p.movement)
                        + (p.movement.equals("ENDOSSO") && !p.endorsement.isBlank() ? " " + p.endorsement : "");
                movements.add(new Movement(p.id, movementTitle, p.movement, List.of(p.file), List.copyOf(fieldGroups)));
            }
            // The request and its uniquely matched emission result are one business movement.
            for (Part request : group) {
                if (request.movement.equals("EMISSAO") && !request.proposal.isBlank() && isRequest(files, request)) {
                    List<Part> peers = group.stream()
                            .filter(p -> p.movement.equals("EMISSAO") && p.proposal.equals(request.proposal))
                            .toList();
                    List<Part> requests = peers.stream().filter(p -> isRequest(files, p)).toList(),
                            results = peers.stream().filter(p -> !isRequest(files, p)).toList();
                    if (requests.size() == 1 && results.size() == 1) {
                        Part result = results.get(0);
                        Movement a = movements.stream()
                                .filter(m -> m.id().equals(request.id))
                                .findFirst()
                                .orElseThrow(),
                                b = movements.stream().filter(m -> m.id().equals(result.id)).findFirst().orElseThrow();
                        var combinedGroups = new ArrayList<>(a.groups());
                        combinedGroups.addAll(b.groups());
                        var combinedFiles = new LinkedHashSet<>(a.files());
                        combinedFiles.addAll(b.files());
                        int position = movements.indexOf(a);
                        movements.set(position, new Movement(a.id(), a.label(), a.movement(),
                                List.copyOf(combinedFiles), List.copyOf(combinedGroups)));
                        movements.remove(b);
                    }
                }
            }
            for (Part response : group) {
                if (response.movement.equals("RESPOSTA") && !response.proposal.isBlank()) {
                    List<Part> requests = group.stream()
                            .filter(p -> !p.movement.equals("RESPOSTA") && p.proposal.equals(response.proposal)
                                    && isRequest(files, p))
                            .toList();
                    if (requests.size() == 1) {
                        String target = requests.get(0).id;
                        Movement a = movements.stream().filter(m -> m.id().equals(target)).findFirst().orElse(null),
                                b = movements.stream().filter(m -> m.id().equals(response.id)).findFirst().orElse(null);
                        if (a != null && b != null) {
                            var gs = new ArrayList<>(a.groups());
                            gs.addAll(b.groups());
                            var fs = new LinkedHashSet<>(a.files());
                            fs.addAll(b.files());
                            movements.set(movements.indexOf(a),
                                    new Movement(a.id(), a.label(), a.movement(), List.copyOf(fs), List.copyOf(gs)));
                            movements.remove(b);
                        }
                    }
                }
            }
            for (int i = 0; i < movements.size(); i++) {
                Movement m = movements.get(i);
                if (m.files().size() > 1) {
                    movements.set(i, new Movement(m.id(), m.label(), m.movement(), m.files(),
                            projectGroups(m.groups(), slots, aliases, files)));
                }
            }
            String caseId = "massa-" + first.id;
            cases.add(new Case(caseId, label, first.product, first.proposal, first.policy, List.copyOf(movements), group
                    .stream()
                    .flatMap(p -> java.util.stream.Stream.of(p.proposal, p.references.getOrDefault("PROPOSAL_AC", "")))
                    .filter(p -> !p.isBlank())
                    .distinct()
                    .toList()));
            caseParts.put(caseId, List.copyOf(group));
        }
        return new Analysis(List.copyOf(cases), List.copyOf(parts), slots, caseParts, aliases);
    }

    private static boolean isRequest(List<File> files, Part part) {
        File file = files.stream().filter(f -> f.id().equals(part.file)).findFirst().orElseThrow();
        return file.format().equals("XML")
                || file.format().equals("JSON") && !String.valueOf(file.contract()).contains("Response")
                || file.layout() != null && (file.layout().endsWith("-TProcesso")
                        || file.layout().equals("santander-emissao-propostas"));
    }

    private static boolean anchored(List<Part> parts) {
        return parts.stream()
                .anyMatch(
                        p -> Set.of("EMISSAO", "ENDOSSO", "RENOVACAO", "CANCELAMENTO", "PARCELA", "COMISSAO", "RECUSA")
                                .contains(p.movement));
    }

    private static List<Group> projectGroups(List<Group> groups, Map<String, Slot> slots,
            Map<String, List<Slot>> aliases, List<File> files) {
        var bySubject = new LinkedHashMap<String, List<Field>>();
        var ids = new HashMap<String, String>();
        for (Group group : groups) {
            bySubject.computeIfAbsent(group.label(), k -> new ArrayList<>()).addAll(group.fields());
            ids.putIfAbsent(group.label(), group.id());
        }
        var result = new ArrayList<Group>();
        for (var subject : bySubject.entrySet()) {
            var buckets = new LinkedHashMap<String, List<Field>>();
            for (Field field : subject.getValue()) {
                String semantic = semantic(field.name());
                String key = semantic.isEmpty() ? field.id() : semantic + ":" + field.value();
                buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(field);
            }
            var projected = new ArrayList<Field>();
            for (var bucket : buckets.values()) {
                var sources = new LinkedHashSet<String>();
                for (Field f : bucket) {
                    sources.add(slots.get(f.id()).fileId());
                }
                String semantic = semantic(bucket.get(0).name());
                boolean repeatedVehicle = Set.of("plate", "chassis", "name").contains(semantic)
                        && bucket.size() > sources.size();
                if (bucket.size() > 1 && sources.size() > 1 && !repeatedVehicle
                        && bucket.stream().allMatch(Field::editable)) {
                    Field first = bucket.get(0);
                    List<Slot> targets = bucket.stream().map(f -> slots.get(f.id())).distinct().toList();
                    aliases.put(first.id(), targets);
                    int width = targets.stream().mapToInt(s -> s.field().width()).filter(w -> w > 0).min().orElse(0);
                    projected.add(new Field(first.id(), first.label(), first.name(), first.path(), first.value(),
                            first.type(), true, width, sources.size()));
                } else {
                    for (Field field : bucket) {
                        String key = semantic(field.name());
                        long values = subject.getValue()
                                .stream()
                                .filter(f -> !key.isEmpty() && semantic(f.name()).equals(key))
                                .map(Field::value)
                                .distinct()
                                .count();
                        if (!key.isEmpty() && values > 1) {
                            String source = files.stream()
                                    .filter(f -> f.id().equals(slots.get(field.id()).fileId()))
                                    .map(File::name)
                                    .findFirst()
                                    .orElse("")
                                    .replaceAll(".*[/\\\\]", "");
                            projected.add(new Field(field.id(), field.label() + " · " + source, field.name(),
                                    field.path(), field.value(), field.type(), field.editable(), field.width(), 1));
                        } else {
                            projected.add(field);
                        }
                    }
                }
            }
            result.add(new Group(ids.get(subject.getKey()), subject.getKey(), List.copyOf(projected)));
        }
        return List.copyOf(result);
    }

    private static int order(List<File> files, Part part) {
        File file = files.stream().filter(f -> f.id().equals(part.file)).findFirst().orElseThrow();
        Integer ordinal = ScenarioImport.ordinal(file.name());
        return ordinal == null ? files.indexOf(file) : ordinal;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void link(int[] parent, Map<String, Integer> index, String key, String value, int occurrence) {
        if (value.isBlank()) {
            return;
        }
        Integer prior = index.putIfAbsent(key, occurrence);
        if (prior != null) {
            parent[find(parent, occurrence)] = find(parent, prior);
        }
    }
}
