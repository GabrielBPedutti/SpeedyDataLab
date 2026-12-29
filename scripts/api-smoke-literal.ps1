param([string]$BaseUrl = 'http://127.0.0.1:8096/api')

$ErrorActionPreference = 'Stop'

function Invoke-SanitizacaoLiteral($texto, $formato, $contrato) {
    $base64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($texto))
    $requisicao = @{
        files = @(
            @{ format = $formato; contract = $contrato; encoding = 'UTF-8'; contentBase64 = $base64 }
        )
        preserveFieldPaths = @()
    }
    $corpo = $requisicao | ConvertTo-Json -Depth 100 -Compress
    $resultado = Invoke-RestMethod "$BaseUrl/sanitize" -Method Post -ContentType 'application/json' -Body $corpo
    return @{ original = $base64; result = $resultado }
}

# O ConvertFrom-Json legado não aceita as chaves vazias que representam a raiz de um contrato.
$catalogo = (Invoke-WebRequest "$BaseUrl/sanitize/catalog" -UseBasicParsing).Content
if ($catalogo -notmatch '"literalPreservation"\s*:\s*true') {
    throw 'Runtime sem contrato de preservacao literal'
}

$textoJson = '{"cotacoes":{"Documento":{"PerDescpv":0.0,"ValorAlicadoConta":-0.00,"ValorMaxConta":1e+03,"LocalChamada":"WEBSERVICE"}}}'
$json = Invoke-SanitizacaoLiteral $textoJson 'JSON' 'SA-HDI-CotacaoResponse'
if ($json.original -ne $json.result.files[0].contentBase64 -or $json.result.files[0].edits.Count -ne 0) {
    throw 'JSON sem dados pessoais foi alterado'
}

$textoXml = "<?xml version='1.0'?>`r`n<xmlEntrada><numeroProposta05>0012</numeroProposta05><nomeRazaoSocial10></nomeRazaoSocial10></xmlEntrada>`r`n"
$xml = Invoke-SanitizacaoLiteral $textoXml 'XML' $null
if ($xml.original -ne $xml.result.files[0].contentBase64) {
    throw 'XML sem dados pessoais foi alterado'
}

$url = Invoke-SanitizacaoLiteral 'https://wshomolog.hdi.com.br/ws/p.pub:ZoomModelo/Port' 'TEXT' 'URL-Redacted'
$urlSanitizada = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($url.result.files[0].contentBase64))
if ($urlSanitizada -ne 'https://wshdi/ws/p.pub:ZoomModelo/Port') {
    throw 'Alias alterou o servico da URL'
}

[pscustomobject]@{
    status = 'PASSED'
    jsonByteIdentical = $true
    xmlByteIdentical = $true
    transportAuthorityOnly = $true
}
