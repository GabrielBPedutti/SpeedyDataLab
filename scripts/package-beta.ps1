param([string]$Version='0.1.0-beta.1',[switch]$Finalize)
$ErrorActionPreference='Stop'
if(-not $Finalize){throw 'Use -Finalize somente quando a geracao da beta estiver autorizada.'}
$root=Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root
$arguments=@('scripts/package_beta.py','--version',$Version)
& python @arguments
if($LASTEXITCODE -ne 0){throw "Empacotamento falhou ($LASTEXITCODE)"}
