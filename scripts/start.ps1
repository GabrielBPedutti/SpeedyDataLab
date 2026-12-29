$ErrorActionPreference = 'Stop'

$diretorioProjeto = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $diretorioProjeto

$diretorioSockets = Join-Path $diretorioProjeto 'data'
New-Item -ItemType Directory -Force -Path $diretorioSockets | Out-Null
& java "-Djdk.net.unixdomain.tmpdir=$diretorioSockets" -jar 'target/speedy-datalab-0.1.0.jar'
exit $LASTEXITCODE
