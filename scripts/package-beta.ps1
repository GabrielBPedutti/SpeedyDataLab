param(
    [string]$Version = '0.1.0-beta.1',
    [switch]$Finalize
)

$ErrorActionPreference = 'Stop'
if (-not $Finalize) {
    throw 'Use -Finalize somente quando a geracao da beta estiver autorizada.'
}

$diretorioProjeto = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $diretorioProjeto

$argumentos = @('scripts/package_beta.py', '--version', $Version)
& python @argumentos
if ($LASTEXITCODE -ne 0) {
    throw "Empacotamento falhou ($LASTEXITCODE)"
}
