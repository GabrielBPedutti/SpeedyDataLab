param([string]$BaseUrl='http://127.0.0.1:8096/api')
$ErrorActionPreference='Stop'
function SanitizeLiteral($text,$format,$contract) {
    $base64=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($text))
    $body=@{files=@(@{format=$format;contract=$contract;encoding='UTF-8';contentBase64=$base64});preserveFieldPaths=@()}|ConvertTo-Json -Depth 100 -Compress
    $result=Invoke-RestMethod "$BaseUrl/sanitize" -Method Post -ContentType 'application/json' -Body $body
    return @{original=$base64;result=$result}
}
# Export contracts contain empty root-path keys, unsupported by legacy ConvertFrom-Json.
$catalog=(Invoke-WebRequest "$BaseUrl/sanitize/catalog" -UseBasicParsing).Content
if($catalog -notmatch '"literalPreservation"\s*:\s*true'){throw 'Runtime sem contrato de preservacao literal'}
$json=SanitizeLiteral '{"cotacoes":{"Documento":{"PerDescpv":0.0,"ValorAlicadoConta":-0.00,"ValorMaxConta":1e+03,"LocalChamada":"WEBSERVICE"}}}' 'JSON' 'SA-HDI-CotacaoResponse'
if($json.original -ne $json.result.files[0].contentBase64 -or $json.result.files[0].edits.Count -ne 0){throw 'JSON sem dados pessoais foi alterado'}
$xml=SanitizeLiteral "<?xml version='1.0'?>`r`n<xmlEntrada><numeroProposta05>0012</numeroProposta05><nomeRazaoSocial10></nomeRazaoSocial10></xmlEntrada>`r`n" 'XML' $null
if($xml.original -ne $xml.result.files[0].contentBase64){throw 'XML sem dados pessoais foi alterado'}
$url=SanitizeLiteral 'https://wshomolog.hdi.com.br/ws/p.pub:ZoomModelo/Port' 'TEXT' 'URL-Redacted'
$value=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($url.result.files[0].contentBase64))
if($value -ne 'https://wshdi/ws/p.pub:ZoomModelo/Port'){throw 'Alias alterou o servico da URL'}
[pscustomobject]@{status='PASSED';jsonByteIdentical=$true;xmlByteIdentical=$true;transportAuthorityOnly=$true}
