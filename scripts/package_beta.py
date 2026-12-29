"""Compila uma revisão versionada em isolamento e distribui a aplicação executável."""

import argparse
import datetime
import hashlib
import json
import re
import shutil
import subprocess
import zipfile
from pathlib import Path


def executar(comando, diretorio):
    subprocess.run(comando, cwd=diretorio, check=True)


def main():
    analisador = argparse.ArgumentParser()
    analisador.add_argument("--version", default="0.1.0-beta.1")
    versao = analisador.parse_args().version
    if not re.fullmatch(r"[0-9A-Za-z][0-9A-Za-z.-]*", versao):
        raise SystemExit("Versao invalida")

    raiz = Path(__file__).resolve().parent.parent
    if subprocess.check_output(["git", "status", "--porcelain"], cwd=raiz).strip():
        raise SystemExit("Git deve estar limpo antes de gerar a beta.")

    diretorio_build = raiz / "output" / "beta-build" / versao
    diretorio_release = raiz / "output" / "releases" / ("SpeedyDataLab-" + versao + "-windows")
    arquivo_zip = Path(str(diretorio_release) + ".zip")
    if diretorio_build.exists() or diretorio_release.exists() or arquivo_zip.exists():
        raise SystemExit("Destino existente; utilize outra versao. Nenhum pacote anterior foi substituido.")

    # O build copia os blobs da revisão para que o manifesto corresponda ao conteúdo compilado.
    revisao = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=raiz).decode().strip()
    diretorio_build.mkdir(parents=True)
    nomes_arquivos = subprocess.check_output(
        ["git", "ls-tree", "-r", "--name-only", "-z", revisao], cwd=raiz
    ).decode().split("\0")
    manifesto = []
    for nome in sorted(set(nomes_arquivos)):
        if not nome or not (
            nome.startswith(("src/", "frontend/", ".mvn/", "scripts/beta/"))
            or nome in ["sensitive-rules.json", "pom.xml", "mvnw", "mvnw.cmd"]
        ):
            continue

        conteudo = subprocess.check_output(["git", "show", revisao + ":" + nome], cwd=raiz)
        destino = diretorio_build / nome
        destino.parent.mkdir(parents=True, exist_ok=True)
        destino.write_bytes(conteudo)
        manifesto.append({"path": nome, "sha256": hashlib.sha256(conteudo).hexdigest()})

    manifesto_canonico = json.dumps(manifesto, sort_keys=True, separators=(",", ":")).encode()
    hash_fontes = hashlib.sha256(manifesto_canonico).hexdigest()
    evidencias = {
        "version": versao,
        "baseCommit": revisao,
        "workingTreeSnapshot": False,
        "sourceHash": hash_fontes,
        "files": manifesto,
        "builtAtUtc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
    }
    (diretorio_build / "source-snapshot.json").write_text(json.dumps(evidencias, indent=2), encoding="utf8")
    print("Snapshot: " + hash_fontes, flush=True)

    executar(["cmd.exe", "/d", "/c", "npm.cmd", "ci", "--prefix", "frontend"], diretorio_build)
    executar(["cmd.exe", "/d", "/c", "npm.cmd", "run", "build", "--prefix", "frontend"], diretorio_build)
    testes = sorted(
        str(teste.relative_to(diretorio_build)) for teste in (diretorio_build / "frontend" / "src").glob("*.test.js")
    )
    executar(["node", "--test"] + testes, diretorio_build)
    executar(["cmd.exe", "/d", "/c", "mvnw.cmd", "package"], diretorio_build)

    arquivo_jar = diretorio_build / "target" / "speedy-datalab-0.1.0.jar"
    with zipfile.ZipFile(arquivo_jar) as conteudo_jar:
        if "BOOT-INF/classes/static/index.html" not in conteudo_jar.namelist():
            raise RuntimeError("Frontend ausente no JAR")

    diretorio_release.mkdir(parents=True)
    (diretorio_release / "interno").mkdir()
    for nome in ["INICIAR.cmd", "interno/inicializacao.ps1"]:
        shutil.copy2(diretorio_build / "scripts" / "beta" / nome, diretorio_release / nome)
    shutil.copy2(arquivo_jar, diretorio_release / "interno" / "speedy-datalab.jar")
    shutil.copy2(diretorio_build / "sensitive-rules.json", diretorio_release / "sensitive-rules.json")

    evidencias["jarSHA256"] = hashlib.sha256(arquivo_jar.read_bytes()).hexdigest()
    (diretorio_build / "version-info.json").write_text(json.dumps(evidencias, indent=2), encoding="utf8")
    arquivos_permitidos = {
        "sensitive-rules.json", "INICIAR.cmd", "interno/inicializacao.ps1", "interno/speedy-datalab.jar"
    }
    arquivos_release = {
        arquivo.relative_to(diretorio_release).as_posix()
        for arquivo in diretorio_release.rglob("*")
        if arquivo.is_file()
    }
    if arquivos_release != arquivos_permitidos:
        diferenca = arquivos_release.symmetric_difference(arquivos_permitidos)
        raise RuntimeError("Arquivos inesperados no pacote: " + str(diferenca))

    with zipfile.ZipFile(arquivo_zip, "w", zipfile.ZIP_DEFLATED) as pacote:
        for nome in sorted(arquivos_release):
            pacote.write(diretorio_release / nome, diretorio_release.name + "/" + nome)

    hash_zip = hashlib.sha256(arquivo_zip.read_bytes()).hexdigest()
    Path(str(arquivo_zip) + ".sha256").write_text(hash_zip + "  " + arquivo_zip.name + "\n", encoding="ascii")
    evidencias_release = {
        "zip": str(arquivo_zip),
        "sha256": hash_zip,
        "sourceHash": hash_fontes,
        "files": sorted(arquivos_release),
    }
    (diretorio_build / "release-evidence.json").write_text(json.dumps(evidencias_release, indent=2), encoding="utf8")
    print(json.dumps({"zip": str(arquivo_zip), "sha256": hash_zip, "size": arquivo_zip.stat().st_size}), flush=True)


if __name__ == "__main__":
    main()
