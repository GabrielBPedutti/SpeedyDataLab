$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $projectDirectory
$socketDirectory = Join-Path $projectDirectory 'data'
New-Item -ItemType Directory -Force -Path $socketDirectory | Out-Null
& java "-Djdk.net.unixdomain.tmpdir=$socketDirectory" -jar 'target/speedy-datalab-0.1.0.jar'
exit $LASTEXITCODE
