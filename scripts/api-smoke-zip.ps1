param(
    [string]$BaseUrl = 'http://127.0.0.1:8096/api',
    [switch]$WriteFixture
)

$ErrorActionPreference = 'Stop'

$fluxoZip = [IO.MemoryStream]::new()
$zip = [IO.Compression.ZipArchive]::new($fluxoZip, [IO.Compression.ZipArchiveMode]::Create, $true)
$conteudos = [ordered]@{
    '123/transacoes/request.html' = '{"NomeSegurado":"Pessoa Original Teste","NumeroDocumento":"52998224725"}'
    '123/saida.xml' = '<xmlEntrada><nomeRazaoSocial10>Pessoa Original Teste</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>'
    '123/stacktraces/log.txt' = 'Log sintetico sem contrato: deve exigir exclusao explicita'
}
foreach ($item in $conteudos.GetEnumerator()) {
    $entrada = $zip.CreateEntry($item.Key)
    $fluxoEntrada = $entrada.Open()
    $bytesEntrada = [Text.Encoding]::UTF8.GetBytes($item.Value)
    $fluxoEntrada.Write($bytesEntrada, 0, $bytesEntrada.Length)
    $fluxoEntrada.Dispose()
}
$zip.Dispose()
$bytesZip = $fluxoZip.ToArray()
$fluxoZip.Dispose()

if ($WriteFixture) {
    $diretorioFixtures = Join-Path (Split-Path -Parent $PSScriptRoot) 'output/fixtures'
    New-Item -ItemType Directory -Path $diretorioFixtures -Force | Out-Null
    [IO.File]::WriteAllBytes((Join-Path $diretorioFixtures 'zip-sintetico-demo.zip'), $bytesZip)
}
$conteudoBase64 = [Convert]::ToBase64String($bytesZip)

function Send-Json($caminho, $corpo) {
    $json = $corpo | ConvertTo-Json -Depth 100 -Compress
    Invoke-RestMethod "$BaseUrl/$caminho" -Method Post -ContentType 'application/json' -Body $json
}

$inventario = Send-Json 'sanitize/zip/inspect' @{ contentBase64 = $conteudoBase64 }
if ($inventario.entries.Count -ne 3 -or $inventario.entries[0].format -ne 'JSON' -or
    $inventario.entries[2].format -ne 'UNSUPPORTED') {
    throw 'Inventario ZIP incorreto'
}

# A entrada sem contrato só pode ser removida por exclusão explícita.
$selecoes = @(@{ index = 1; format = 'JSON'; encoding = 'UTF-8'; contract = 'CotacaoRequest'; exclude = $false })
try {
    Send-Json 'sanitize/zip' @{ contentBase64 = $conteudoBase64; entries = $selecoes } | Out-Null
    throw 'ZIP com log desconhecido foi aceito'
} catch {
    if ([int]$_.Exception.Response.StatusCode -ne 400) {
        throw
    }
}

$selecoes += @{ index = 3; exclude = $true }
$resultado = Send-Json 'sanitize/zip' @{
    contentBase64 = $conteudoBase64
    entries = $selecoes
    preservePaths = $false
}
if (-not $resultado.partial -or $resultado.entries[2].action -ne 'EXCLUDED_BY_OPERATOR') {
    throw 'Exclusao explicita nao sinalizada'
}

$fluxoSaida = [IO.MemoryStream]::new([Convert]::FromBase64String($resultado.contentBase64))
$zipSaida = [IO.Compression.ZipArchive]::new($fluxoSaida, [IO.Compression.ZipArchiveMode]::Read)
try {
    if ($zipSaida.Entries.Count -ne 2) {
        throw 'ZIP inclui entrada excluida'
    }

    $entradaJson = $zipSaida.GetEntry('pasta-1/pasta-2/arquivo-1.json')
    $leitor = [IO.StreamReader]::new($entradaJson.Open())
    $json = $leitor.ReadToEnd() | ConvertFrom-Json
    $leitor.Dispose()

    $entradaXml = $zipSaida.GetEntry('pasta-1/arquivo-2.xml')
    $leitor = [IO.StreamReader]::new($entradaXml.Open())
    $xml = $leitor.ReadToEnd()
    $leitor.Dispose()

    if ($json.NumeroDocumento -eq '52998224725' -or -not $xml.Contains($json.NumeroDocumento)) {
        throw 'CPF nao substituido/coerente no lote ZIP'
    }
} finally {
    $zipSaida.Dispose()
    $fluxoSaida.Dispose()
}

[pscustomobject]@{
    status = 'PASSED'
    entries = 3
    included = 2
    partial = $resultado.partial
    sha256 = $resultado.sha256
}
