"""Verifica os pacotes Java compilados com o jdeps do JDK. Somente leitura."""
from collections import defaultdict
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
BASE = "br.com.speedyofficer.datalab"
CLASSES = ROOT / "target/classes"
EDGE = re.compile(r"^\s*([\w.$]+)\s+->\s+([\w.$]+)\s+")
# Dependências de retorno eliminadas nas refatorações R5 e R7.
FORBIDDEN = {
    ("catalog.Record13Layouts", "catalog.Catalog"),
    ("sanitization.FictionalText", "sanitization.Sanitizer"),
    ("sanitization.SensitiveRules", "sanitization.Sanitizer"),
    ("generation.JourneyGenerator", "generation.Generator"),
    ("generation.ImportedArtifacts", "generation.Generator"),
    ("scenario.ScenarioPayloadParser", "scenario.ScenarioImport"),
}


def package_cycles(graph):
    done, path = set(), []

    def visit(node):
        if node in path:
            yield " -> ".join(path[path.index(node):] + [node])
            return
        if node in done:
            return
        path.append(node)
        for target in sorted(graph.get(node, ())):
            yield from visit(target)
        path.pop()
        done.add(node)

    for node in sorted(graph):
        yield from visit(node)


def check(edges):
    graph = defaultdict(set)
    errors = []
    for source, target in sorted(edges):
        if (source, target) in FORBIDDEN:
            errors.append(f"Dependência de retorno: {source} -> {target}")
        a, b = (name.rpartition(".")[0] for name in (source, target))
        if a == b:
            continue
        graph[a].add(b)
        if a and b in {"server", "cli"}:
            errors.append(f"Dependência de entrada: {source} -> {target}")
    errors.extend("Ciclo entre pacotes: " + cycle for cycle in package_cycles(graph))
    return errors


def main():
    jdeps = shutil.which("jdeps")
    if not jdeps:
        sys.exit("Instale o JDK e inclua jdeps no PATH.")
    sources = ROOT / "src/main/java"
    expected = {p.relative_to(sources).with_suffix(".class") for p in sources.rglob("*.java")}
    built = {p.relative_to(CLASSES) for p in CLASSES.rglob("*.class") if "$" not in p.name}
    if not expected or expected != built:
        sys.exit("Fontes e classes não correspondem. Execute uma compilação limpa antes da verificação.")
    report = subprocess.run([jdeps, "-verbose:class", "-filter:none", str(CLASSES)],
                            capture_output=True, text=True, errors="replace")
    if report.returncode:
        sys.exit("O jdeps falhou. Confira a versão do JDK e a compilação.")
    prefix = BASE + "."
    edges = set()
    for line in report.stdout.splitlines():
        match = EDGE.match(line)
        if match and all(name.startswith(prefix) for name in match.groups()):
            source, target = (name[len(prefix):].split("$")[0] for name in match.groups())
            if source != target:
                edges.add((source, target))
    if not edges:
        sys.exit("Nenhuma dependência interna identificada. Confira o pacote raiz e o JDK.")
    errors = check(edges)
    if errors:
        sys.exit("\n".join(errors))
    print(f"OK: {len(expected)} fontes, {len(edges)} dependências internas. Sem ciclos entre pacotes.")


if __name__ == "__main__":
    main()
