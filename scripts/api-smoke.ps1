param([string]$BaseUrl = 'http://127.0.0.1:8096')
$ErrorActionPreference = 'Stop'
# Somente dados sintéticos, geração e validação; nenhum runner é chamado.
function Post-Json($path, $body) {
    $json = ConvertTo-Json -InputObject $body -Depth 60 -Compress
    Invoke-RestMethod -Uri "$BaseUrl/api/$path" -Method Post -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($json))
}
$catalog = Invoke-RestMethod -Uri "$BaseUrl/api/catalog"
if (-not ($catalog.products.id -contains 'SA')) { throw 'Produto SA indisponível' }
$fields = Invoke-RestMethod -Uri "$BaseUrl/api/generation/fields?product=SA&movement=EMISSAO&channel=XML"
if (-not $fields.Count) { throw 'Contrato sem campos' }
$spec = @{
    product='SA'; channel='XML'; profile='RCF'; seed=1589; referenceDate='2026-10-01'
    journey=@(
        @{id='emissao';movement='EMISSAO';channel='XML';options=@{branch='007';policyNumber='123456'}},
        @{id='endosso1';movement='ENDOSSO';channel='BATCH';options=@{endorsementNumber='17'}},
        @{id='endosso2';movement='ENDOSSO';channel='BATCH';options=@{endorsementNumber='22'}},
        @{id='renovacao';movement='RENOVACAO';channel='BATCH'},
        @{id='cancelamento';movement='CANCELAMENTO';channel='BATCH'}
    )
}
$bundle = Post-Json 'generate' $spec
if ($bundle.steps.Count -ne 6) { throw 'Esperadas seis etapas, incluindo proposta e DOC' }
$validation = Post-Json 'validate' $bundle
if (-not $validation.valid) { throw 'Jornada sintética não passou na validação estática' }
$again = Post-Json 'generate' $spec
if ($bundle.id -ne $again.id -or ($bundle.artifacts.sha256 -join ',') -ne ($again.artifacts.sha256 -join ',')) { throw 'Reprodução divergiu' }
$spec.journey[1].mutations = @(@{id='EMPTY_LINE';parameters=@{line=1};expectation='REJECT'})
$negative = Post-Json 'generate' $spec
$negativeValidation = Post-Json 'validate' $negative
if ($negativeValidation.valid) { throw 'Linha vazia deveria ser detectada na massa final' }
$payload = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('{"NomeSegurado":"Pessoa Demo"}'))
$sanitized = Post-Json 'sanitize' @{files=@(@{format='JSON';contract='CotacaoRequest';encoding='UTF-8';contentBase64=$payload});preserveFields=@()}
if ($sanitized.files.Count -ne 1 -or $sanitized.files[0].contentBase64 -eq $payload) { throw 'Sanitização não substituiu o dado sintético' }
[pscustomobject]@{status='PASSED';bundleId=$bundle.id;steps=$bundle.steps.Count;negativeValid=$negativeValidation.valid;sanitizedFiles=$sanitized.files.Count}
