param([string]$BaseUrl='http://127.0.0.1:8096/api',[switch]$WriteFixture)
$ErrorActionPreference='Stop'
$stream=[IO.MemoryStream]::new()
$zip=[IO.Compression.ZipArchive]::new($stream,[IO.Compression.ZipArchiveMode]::Create,$true)
$contents=[ordered]@{
 '123/transacoes/request.html'='{"NomeSegurado":"Pessoa Original Teste","NumeroDocumento":"52998224725"}'
 '123/saida.xml'='<xmlEntrada><nomeRazaoSocial10>Pessoa Original Teste</nomeRazaoSocial10><numeroCPFCGC10>52998224725</numeroCPFCGC10></xmlEntrada>'
 '123/stacktraces/log.txt'='Log sintetico sem contrato: deve exigir exclusao explicita'
}
foreach($item in $contents.GetEnumerator()){$entry=$zip.CreateEntry($item.Key);$entryStream=$entry.Open();$bytes=[Text.Encoding]::UTF8.GetBytes($item.Value);$entryStream.Write($bytes,0,$bytes.Length);$entryStream.Dispose()}
$zip.Dispose();$bytes=$stream.ToArray();$stream.Dispose()
if($WriteFixture){$directory=Join-Path (Split-Path -Parent $PSScriptRoot) 'output/fixtures';New-Item -ItemType Directory -Path $directory -Force|Out-Null;[IO.File]::WriteAllBytes((Join-Path $directory 'zip-sintetico-demo.zip'),$bytes)}
$content=[Convert]::ToBase64String($bytes)
function Post($path,$body){Invoke-RestMethod "$BaseUrl/$path" -Method Post -ContentType 'application/json' -Body ($body|ConvertTo-Json -Depth 100 -Compress)}
$inventory=Post 'sanitize/zip/inspect' @{contentBase64=$content}
if($inventory.entries.Count -ne 3 -or $inventory.entries[0].format -ne 'JSON' -or $inventory.entries[2].format -ne 'UNSUPPORTED'){throw 'Inventario ZIP incorreto'}
$choices=@(@{index=1;format='JSON';encoding='UTF-8';contract='CotacaoRequest';exclude=$false})
try{Post 'sanitize/zip' @{contentBase64=$content;entries=$choices}|Out-Null;throw 'ZIP com log desconhecido foi aceito'}catch{if([int]$_.Exception.Response.StatusCode -ne 400){throw}}
$choices+=@{index=3;exclude=$true}
$result=Post 'sanitize/zip' @{contentBase64=$content;entries=$choices;preservePaths=$false}
if(!$result.partial -or $result.entries[2].action -ne 'EXCLUDED_BY_OPERATOR'){throw 'Exclusao explicita nao sinalizada'}
$outputStream=[IO.MemoryStream]::new([Convert]::FromBase64String($result.contentBase64));$output=[IO.Compression.ZipArchive]::new($outputStream,[IO.Compression.ZipArchiveMode]::Read)
try{
 if($output.Entries.Count -ne 2){throw 'ZIP inclui entrada excluida'}
 $reader=[IO.StreamReader]::new($output.GetEntry('pasta-1/pasta-2/arquivo-1.json').Open());$json=$reader.ReadToEnd()|ConvertFrom-Json;$reader.Dispose()
 $reader=[IO.StreamReader]::new($output.GetEntry('pasta-1/arquivo-2.xml').Open());$xml=$reader.ReadToEnd();$reader.Dispose()
 if($json.NumeroDocumento -eq '52998224725' -or !$xml.Contains($json.NumeroDocumento)){throw 'CPF nao substituido/coerente no lote ZIP'}
}finally{$output.Dispose();$outputStream.Dispose()}
[pscustomobject]@{status='PASSED';entries=3;included=2;partial=$result.partial;sha256=$result.sha256}
