"""Verifica os pacotes Java compilados com o jdeps do JDK. Somente leitura."""

import re
import shutil
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1]
PACOTE_BASE = "br.com.speedyofficer.datalab"
DIRETORIO_CLASSES = RAIZ / "target/classes"
LINHA_DEPENDENCIA = re.compile(r"^\s*([\w.$]+)\s+->\s+([\w.$]+)\s+")

# Dependências de retorno eliminadas nas refatorações R5 e R7.
RETORNOS_PROIBIDOS = {
    ("catalog.Record13Layouts", "catalog.Catalog"),
    ("sanitization.FictionalText", "sanitization.Sanitizer"),
    ("sanitization.SensitiveRules", "sanitization.Sanitizer"),
    ("generation.JourneyGenerator", "generation.Generator"),
    ("generation.ImportedArtifacts", "generation.Generator"),
    ("scenario.ScenarioPayloadParser", "scenario.ScenarioImport"),
}


def ciclos_entre_pacotes(grafo):
    visitados = set()
    caminho = []

    def visitar(pacote):
        # Um pacote no caminho atual indica um ciclo. Fora dele, basta visitar cada pacote uma vez.
        if pacote in caminho:
            yield " -> ".join(caminho[caminho.index(pacote):] + [pacote])
            return
        if pacote in visitados:
            return

        caminho.append(pacote)
        for destino in sorted(grafo.get(pacote, ())):
            yield from visitar(destino)
        caminho.pop()
        visitados.add(pacote)

    for pacote in sorted(grafo):
        yield from visitar(pacote)


def verificar_dependencias(dependencias):
    grafo = defaultdict(set)
    erros = []
    for origem, destino in sorted(dependencias):
        if (origem, destino) in RETORNOS_PROIBIDOS:
            erros.append(f"Dependência de retorno: {origem} -> {destino}")

        pacote_origem = origem.rpartition(".")[0]
        pacote_destino = destino.rpartition(".")[0]
        if pacote_origem == pacote_destino:
            continue

        grafo[pacote_origem].add(pacote_destino)
        if pacote_origem and pacote_destino in {"server", "cli"}:
            erros.append(f"Dependência de entrada: {origem} -> {destino}")

    erros.extend("Ciclo entre pacotes: " + ciclo for ciclo in ciclos_entre_pacotes(grafo))
    return erros


def main():
    jdeps = shutil.which("jdeps")
    if not jdeps:
        sys.exit("Instale o JDK e inclua jdeps no PATH.")

    diretorio_fontes = RAIZ / "src/main/java"
    classes_esperadas = {
        fonte.relative_to(diretorio_fontes).with_suffix(".class")
        for fonte in diretorio_fontes.rglob("*.java")
    }
    classes_compiladas = {
        classe.relative_to(DIRETORIO_CLASSES)
        for classe in DIRETORIO_CLASSES.rglob("*.class")
        if "$" not in classe.name
    }
    if not classes_esperadas or classes_esperadas != classes_compiladas:
        sys.exit("Fontes e classes não correspondem. Execute uma compilação limpa antes da verificação.")

    relatorio = subprocess.run(
        [jdeps, "-verbose:class", "-filter:none", str(DIRETORIO_CLASSES)],
        capture_output=True,
        text=True,
        errors="replace",
    )
    if relatorio.returncode:
        sys.exit("O jdeps falhou. Confira a versão do JDK e a compilação.")

    prefixo = PACOTE_BASE + "."
    dependencias = set()
    for linha in relatorio.stdout.splitlines():
        correspondencia = LINHA_DEPENDENCIA.match(linha)
        if correspondencia and all(nome.startswith(prefixo) for nome in correspondencia.groups()):
            # A classe aninhada conta como parte da classe externa.
            origem, destino = (nome[len(prefixo):].split("$")[0] for nome in correspondencia.groups())
            if origem != destino:
                dependencias.add((origem, destino))

    if not dependencias:
        sys.exit("Nenhuma dependência interna identificada. Confira o pacote raiz e o JDK.")

    erros = verificar_dependencias(dependencias)
    if erros:
        sys.exit("\n".join(erros))

    print(
        f"OK: {len(classes_esperadas)} fontes, {len(dependencias)} dependências internas. Sem ciclos entre pacotes."
    )


if __name__ == "__main__":
    main()
