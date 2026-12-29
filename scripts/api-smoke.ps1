param([string]$BaseUrl = 'http://127.0.0.1:8096')

$ErrorActionPreference = 'Stop'

# A verificação usa geração, validação e sanitização com dados sintéticos.
function Send-Json($caminho, $corpo) {
    $json = ConvertTo-Json -InputObject $corpo -Depth 60 -Compress
    $bytesJson = [Text.Encoding]::UTF8.GetBytes($json)
    $uri = "$BaseUrl/api/$caminho"
    Invoke-RestMethod -Uri $uri -Method Post -ContentType 'application/json; charset=utf-8' -Body $bytesJson
}

$catalogo = Invoke-RestMethod -Uri "$BaseUrl/api/catalog"
if (-not ($catalogo.products.id -contains 'SA')) {
    throw 'Produto SA indisponível'
}

$campos = Invoke-RestMethod -Uri "$BaseUrl/api/generation/fields?product=SA&movement=EMISSAO&channel=XML"
if (-not $campos.Count) {
    throw 'Contrato sem campos'
}

$cenario = @{
    product = 'SA'
    channel = 'XML'
    profile = 'RCF'
    seed = 1589
    referenceDate = '2026-10-01'
    journey = @(
        @{
            id = 'emissao'
            movement = 'EMISSAO'
            channel = 'XML'
            options = @{ branch = '007'; policyNumber = '123456' }
        },
        @{ id = 'endosso1'; movement = 'ENDOSSO'; channel = 'BATCH'; options = @{ endorsementNumber = '17' } },
        @{ id = 'endosso2'; movement = 'ENDOSSO'; channel = 'BATCH'; options = @{ endorsementNumber = '22' } },
        @{ id = 'renovacao'; movement = 'RENOVACAO'; channel = 'BATCH' },
        @{ id = 'cancelamento'; movement = 'CANCELAMENTO'; channel = 'BATCH' }
    )
}

$pacote = Send-Json 'generate' $cenario
if ($pacote.steps.Count -ne 6) {
    throw 'Esperadas seis etapas, incluindo proposta e DOC'
}

$validacao = Send-Json 'validate' $pacote
if (-not $validacao.valid) {
    throw 'Jornada sintética não passou na validação estática'
}

$reproducao = Send-Json 'generate' $cenario
$hashesOriginais = $pacote.artifacts.sha256 -join ','
$hashesReproducao = $reproducao.artifacts.sha256 -join ','
if ($pacote.id -ne $reproducao.id -or $hashesOriginais -ne $hashesReproducao) {
    throw 'Reprodução divergiu'
}

$cenario.journey[1].mutations = @(@{ id = 'EMPTY_LINE'; parameters = @{ line = 1 }; expectation = 'REJECT' })
$pacoteNegativo = Send-Json 'generate' $cenario
$validacaoNegativa = Send-Json 'validate' $pacoteNegativo
if ($validacaoNegativa.valid) {
    throw 'Linha vazia deveria ser detectada na massa final'
}

$conteudoBase64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('{"NomeSegurado":"Pessoa Demo"}'))
$sanitizado = Send-Json 'sanitize' @{
    files = @(
        @{ format = 'JSON'; contract = 'CotacaoRequest'; encoding = 'UTF-8'; contentBase64 = $conteudoBase64 }
    )
    preserveFields = @()
}
if ($sanitizado.files.Count -ne 1 -or $sanitizado.files[0].contentBase64 -eq $conteudoBase64) {
    throw 'Sanitização não substituiu o dado sintético'
}

[pscustomobject]@{
    status = 'PASSED'
    bundleId = $pacote.id
    steps = $pacote.steps.Count
    negativeValid = $validacaoNegativa.valid
    sanitizedFiles = $sanitizado.files.Count
}
