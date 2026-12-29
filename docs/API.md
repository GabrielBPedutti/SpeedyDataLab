# API local do SpeedyDataLab

Base padrão: `http://127.0.0.1:8096/api`. Requisições com corpo usam `Content-Type: application/json`; respostas são JSON, exceto o ZIP. Sem autenticação ou versionamento de rota atualmente; serviço vinculado a localhost. Este documento descreve a implementação, não uma certificação operacional dos produtos. Fontes: `server/*Controller.java`, `server/ApiExceptionHandler.java`, `Model.java`, `Sanitizer.java`, `CampaignEngine.java`, `ExecutionEngine.java`.

## Fluxo recomendado para agentes

O retorno **SA/VOLTA** usa header `HE`: data `ddMMyyyy` em3–10, SUSEP `0000001589` em11–20, sequencial numerico de10 digitos em21–30, destino `HDICORRET` em31–43 e tipo `ENDOSS` (DOC), `COBRAN`, `COMISS` ou `DEV` em44–49. O trailer `TR` permanece na ultima linha; sua contagem inclui HE/TR. A validacao verifica o SUSEP sem padding com espacos, limite Integer do sequencial, data, tipo e contagem. Contratos do DOC sao01/02/03/05/06; defaults por movimento: emissao01, renovacao02, endosso03, cancelamento05. Overrides de retorno usam `batch.VOLTA.CT...` para escolher um contrato diferente do pedido IDA. Pagamento financiado06 do pedido e traduzido para20 no DOC; default boleto05. Regere bundles antigos: estas verificacoes estaticas nao certificam persistencia no V4.

Parcelas do **DOC SA** sao registros `CR`; `PE` contem perguntas de perfil. `installments` determina a quantidade de CR e `CT.numeroDeParcelas`. Premio e IOF sao repartidos separadamente em centavos, distribuindo o resto pelas primeiras parcelas; cada total e a soma de liquido + IOF, adicional zero. Numeracao1..N e vencimentos mensais partem do inicio da vigencia do movimento (renovacao usa a nova vigencia). CT recebe IOF total, premio total e valores da primeira/segunda parcela; CR preserva a distribuicao exata inclusive quando os valores das demais parcelas variam por centavos. Validacao `SA_DOC_INSTALLMENTS`, `SA_DOC_INSTALLMENT_NUMBER`, `SA_DOC_INSTALLMENT_VALUE` e `SA_DOC_INSTALLMENT_TOTALS` detecta ausencias, duplicacoes, valor zero e divergencias monetarias entre CR e CT. Campos especificos continuam disponiveis em `batch.VOLTA.CR.campo[n]`; overrides incoerentes sao rejeitados na geracao pela API, negativos intencionais usam mutacoes. Regere DOCs antigos antes do teste integrado.

1. Leia `/catalog` e selecione uma combinação suportada; não use uma lista fixa de códigos.
2. Consulte `/generation/fields` por produto, movimento e canal antes de personalizar campos.
3. Envie `/generate` com `journey`, seed e data explícitas. Guarde a especificação, o bundle e `catalogHash`.
4. Envie o bundle inteiro a `/validate`. Examine `valid` e os `checks`.
5. Baixe `/bundles/{id}/export` ou decodifique os artefatos diretamente em bytes.
6. Para negativos, use uma base válida e mutações; valide o resultado final. Não corrija os arquivos corrompidos.
7. Para fuzzing estático, envie `execute:false`, acompanhe `/campaigns/{id}` e consulte cada `bundleId` produzido.

Exemplo executável: `scripts/api-smoke.ps1`. Ele grava cenários sintéticos e histórico local, mas não usa runners, bancos dos produtos ou backups.

## Endpoints

Todas as operações bem-sucedidas abaixo respondem **200**, inclusive criações e solicitações assíncronas.

| Método e caminho | Entrada | Resposta / efeito |
|---|---|---|
| GET `/catalog` | Nenhuma | Inventário: `products`, contratos/domínios e `mutations` (`id`, `category`, `formats`, `description`). Somente leitura. |
| GET `/generation/fields` | Query obrigatória `product`, `movement`, `channel` | Array de campos disponíveis, incluindo chave de override, grupo, tipo, domínio, tamanho, política e fonte. |
| GET `/environments` | Nenhuma | Array `{id,label,product,ready}`; vazio se não houver configuração. Não executa runner. |
| GET `/sanitize/catalog` | Nenhuma | `contracts`, `layouts`, `xmlFields`, `exportContracts`, `textContracts`, políticas e `warning`. |
| POST `/generate` | `ScenarioSpec` | `ScenarioBundle`; verifica a base válida, exporta em `output/bundles/{id}` e registra histórico. O payload final pode ser inválido por mutação. |
| GET `/bundles/{id}` | ID com 24 caracteres hexadecimais minúsculos | Bundle salvo. |
| GET `/bundles/{id}/export` | Mesmo ID | `application/zip`, attachment `cenario-{id}.zip`: `manifest.json`, `validation.json`, `base/`, `payloads/`. |
| POST `/validate` | Bundle inteiro, não apenas ID/spec | `ValidationResult` da massa final; não grava histórico. |
| POST `/run` | `{bundleId,environment,dryRun}` | `RunResult`; pode iniciar processo externo e grava histórico. Veja restrições abaixo. |
| POST `/campaigns` | `CampaignSpec` | `{id}` UUID; valida base e agenda trabalho assíncrono; registra histórico inicial `QUEUED`. |
| GET `/campaigns/{id}` | UUID | `Progress` atual; também lê progresso salvo após reinício. |
| POST `/campaigns/{id}/cancel` | Sem corpo necessário | `{requested:true}`; sinaliza cancelamento cooperativo, não garante interrupção imediata do caso/runner atual. |
| POST `/bundles/{id}/reduce` | Sem corpo necessário | Bundle reduzido/exportado; remove mutações preservando todos os códigos ERROR da validação original. Exige falha estática existente. |
| GET `/history` | Nenhuma | Até 100 registros `{id,kind,status,created_at}`, mais recentes primeiro. Status de campanha pode continuar `QUEUED`; use `/campaigns/{id}` como fonte de progresso. |
| POST `/sanitize` | `SanitizeRequest` | `SanitizeResult` completo; originais, correspondências e resultado não são persistidos pela API. |
| POST `/sanitize/zip/inspect` | `{contentBase64}` | Inventario das entradas ZIP, sem persistencia. |
| POST `/sanitize/zip` | `ZipSanitizeRequest` | ZIP sanitizado em base64, decisoes por entrada e relatorio; sem persistencia. |
| POST `/generation/workspace/zip-review` | `ZipSanitizeRequest` restrito a ZIP completo com caminhos preservados | `{result,workspace}` para baixar o ZIP e revisar os mesmos arquivos sanitizados. |

## ScenarioSpec e ocorrências

```json
{
  "product": "SA", "channel": "XML", "profile": "RCF",
  "seed": 1589, "referenceDate": "2026-10-01",
  "journey": [
    {"id":"emissao","movement":"EMISSAO","channel":"XML","options":{"branch":"007","policyNumber":"123456"}},
    {"id":"endosso1","movement":"ENDOSSO","channel":"BATCH","options":{"endorsementNumber":"17"}},
    {"id":"endosso2","movement":"ENDOSSO","channel":"BATCH","options":{"endorsementNumber":"22"}},
    {"id":"renovacao","movement":"RENOVACAO","channel":"BATCH","referenceStep":"endosso2"},
    {"id":"cancelamento","movement":"CANCELAMENTO","channel":"BATCH"}
  ]
}
```

| Campo | Contrato |
|---|---|
| `product` / `channel` / `profile` | Strings do catálogo. Defaults do modelo: SA / BATCH / RCF (outros produtos: PADRAO). Informe explicitamente e descubra capacidades. |
| `seed` | Inteiro Java long; omissão resulta em 0. Para equivalência com GUI/JavaScript use inteiro seguro JS. |
| `referenceDate` | ISO `YYYY-MM-DD` recomendado. Default fixo atual: 2026-09-30, não a data do relógio. |
| `journey` | Lista ordenada de até 100 ocorrências. Se não vazia, define a jornada explícita, sem deduplicação ou inclusão automática de pré-condições. |
| `movements` / `isolated` | Interface legada quando `journey` vazia. `movements` default EMISSAO; `isolated` default false. Para novas integrações prefira journey. |
| `options` / `overrides` | Mapas globais; vazios por padrão. Mapas da ocorrência prevalecem sobre as mesmas chaves globais. |
| `mutations` | Lista global, vazia por padrão; combinada com mutações da ocorrência. |

Cada ocorrência contém `id`, `movement`, `channel`, `profile`, `referenceStep`, `options`, `overrides`, `mutations`. ID obrigatório e único: `[A-Za-z][A-Za-z0-9_-]{0,39}`. Movimento obrigatório; canal/perfil omitidos herdam o spec. IDs devem permanecer estáveis ao reordenar; não renumere entidades.

`referenceStep` é o ID de uma ocorrência anterior, não o ID de uma etapa serializada. Sem referência explícita, herda o estado ativo. `options.existingPolicy` permite movimento isolado com referência externa `04.sucursal.carteira.apolice` (3/3/6 dígitos). Não cria nem verifica essa apólice no sistema real. Referência posterior/removida, ausência de pré-condição e apólice cancelada são rejeitadas na base.

Emissão gera etapas `id-01` proposta e `id-02` DOC quando aplicável. Renovação gera novo número/proposta e aponta para a referência completa anterior; sua vigência inicia no fim da anterior por padrão. Endossos repetidos preservam opções próprias. A apólice é identificada também por sucursal/carteira: números iguais em sucursais diferentes são permitidos.

JSON é usado para COTACAO/CRIVO/EMISSAO/VISTORIA; XML somente para emissão. Continuidade usa BATCH. **ACZurich oferece apenas Java/JSON**, sem DOC/Delphi/batch. A capacidade inventariada não comprova aceite em runtime.

### Opções comuns de geração

Omita valores automáticos; não envie string vazia/null para significar herança. Nem toda opção se aplica a todos os campos/canais; confira a prévia e o catálogo.

| Opções | Tipo e unidade |
|---|---|
| `branch`, `portfolio`, `policyNumber` | Strings com zeros preservados; sucursal/carteira 3 dígitos, apólice 6. |
| `proposal`, `endorsementNumber`, `contractType`, `cancelReason`, `parcelNumber` | Strings de identificador/código; não invente significado comercial para códigos numéricos. |
| `includePolicyReturn` | Boolean; false desabilita DOC de emissão e impede seu uso como pré-condição de apólice. |
| `startDate`, `endDate`, `effectDate`, `birthDate` | Strings ISO. |
| `premiumCents` | Inteiro em centavos, 1..1.000.000.000. Totais/IOF são derivados. |
| `materialLimitCents`, `bodilyLimitCents` | Inteiros em centavos, 0..100.000.000.000. |
| `installments` | Inteiro 1..12. |
| `commissionBasisPoints` | Inteiro 0..10000; 1000 significa 10%. |
| `personType`, `paymentCode`, `usageCode` | Códigos de pessoa/pagamento/uso; PF/PJ no modelo comum: "1"/"2". |
| `document` | Documento válido da pessoa segurada; CPF/CNPJ automáticos quando omitido. Validade estrutural não comprova cadastro. |
| `plate`, `chassis`, `fipe`, `modelYear`, `postalCode` | Dados do risco em strings; valores automáticos/herdados quando omitidos. |
| `existingPolicy` | Referência externa completa, conforme descrito acima. |

Na emissão **SA/BATCH**, `proposal` é normalizada para 12 dígitos com zeros à esquerda (ex.: `2610010101` → `002610010101`); o primeiro dígito precisa ser zero para o filtro `050` do parser V4. Propostas de 12 dígitos sem zero inicial são rejeitadas; não há truncamento. O registro 05 usa produto Santander Auto `1863`, distinto da carteira `904`. A validação inclui os códigos `SA_PROPOSAL` e `SA_PRODUCT`. Essa regra corrige filtros de entrada conhecidos, sem certificar o processamento completo no V4. Regere massas antigas; o replay de bundles anteriores à correção pode divergir.

O `numeroCotacao` do registro 05 (posições 214–223) usa o identificador sintético `autocomparaProposal`, com dez dígitos. Pode ser personalizado por `batch.IDA.05.numeroCotacao`; vazio/não numérico falha com `SA_QUOTATION`, pois o conversor V4 faz StrToInt64 antes da gravação. O identificador gerado não garante que exista uma cotação correspondente no banco do produto: isso é pré-condição do teste integrado, não da geração estática.

SA/BATCH financiado inclui registro90 com proposta, item, sequência, cotação e mensagem `pacote;0;` (RCF: `6;0;`). O parser exige sua presença e usa o primeiro trecho como pacote. Coberturas RCF batch são `203` (materiais) e `204` (corporais); CASCO acrescenta `198`. Overrides de mensagem/coberturas permanecem disponíveis no catálogo; validação inclui `SA_PACKAGE`, `SA_COVERAGE` e registro90 obrigatório. Regras adicionais dependentes de cadastros, XML da cotação retornado e parceiro continuam sendo verificadas no teste integrado.

O canal do registro05 (posições 19–21) tem default `936` (SITE) na emissão BATCH SA. `batch.IDA.05.codigoCanalVenda` publica obrigatoriedade, tamanho3 e domínio CanalDeVenda; `SA_SALES_CHANNEL` rejeita campo vazio/malformado/desconhecido. O domínio compartilhado não garante cadastro no SQL de todo ambiente: SP_SPD_GravaProposta exige idCanalVenda por Sistema. Em diagnóstico local somente leitura foram confirmados canais936/940 para financiado,941/945 MNR, além da operação padrão0000000001. Não há consulta SQL durante geração/validação; cadastros e estado prévio da proposta permanecem pré-condições de execução.

O extrator Delphi ignora comentários, preservando posições de fonte. O layout SA-TProcesso foi corrigido na referência já inventariada: campos CEP comentados não ocupam bytes; o registro10 tem 300 caracteres e nascimento ISO nas posições272–281, exatamente como SP_SPD_GravaProposta lê. A validação usa os offsets corrigidos e rejeita a largura antiga316. Testes conferem também datas dos registros05/06/11/15 nas posições efetivamente consumidas pela procedure. Regere arquivos antigos; não basta alterar o formato da data mantendo o layout deslocado.

Pagamento SA/BATCH: `paymentCode` aceita `02` (débito), `05` (boleto, default sem exigir conta bancária real) e `06` (financiamento). Os registros06/15 recebem o mesmo código; catálogo e GUI restringem o domínio. O depara Santander->MCS converte2/5/6 em2/5/20 e o depara HDI aceita esses valores. `SA_PAYMENT` rejeita códigos incompatíveis, `SA_PAYMENT_MISMATCH` rejeita divergência entre proposta/parcelas. Overrides de pagamento em jornada explícita são derivados em conjunto e devem concordar com options. O financiamento pode fixar uma parcela no request HDI por regra do parceiro; não altera silenciosamente a quantidade solicitada no arquivo batch. Essa regra é específica de BATCH SA e não substitui os contratos de outros canais/produtos.

### Overrides

Consulte `/generation/fields?product=SA&movement=ENDOSSO&channel=BATCH`. Retorna metadados com `key`, `group`, `label`, `type`, `maxLength`, `allowedValues`, `policy`, `source`, além de propriedades aplicáveis à coleção/regra.

Exemplos de chaves: `request.PropostaRequest.Campo`, `request.PropostaCoberturaRequest.*.Campo`, `request.PropostaCoberturaRequest.1.Campo`, `batch.VOLTA.CT.campo`, `batch.VOLTA.CT.campo[1]`, `xml.Campo`. Índices começam em 1; a sintaxe exata vem do catálogo. Overrides de contrato passam por validação de domínio/tamanho/índice; não são uma forma de produzir inválidos intencionais. Personalizações de identidade compatíveis são propagadas, mas campos de canal diferentes não são automaticamente aliases de todos os campos dos outros canais.

## Bundle, validação e bytes

`ScenarioBundle`: `id`, `spec`, `resolved`, `steps`, `artifacts`, `warnings`, `catalogHash`. `resolved` inclui valores e snapshots de identidade por ocorrência/etapa. Não trate seu conteúdo interno como campos de entrada.

`Step`: `id`, `movement`, `dependsOn` (IDs de etapas), `artifacts` (nomes), `expectation`. Expectativas são metadados; não substituem resultados de execução.

`Artifact`: `name`, `movement`, `direction`, `format`, `encoding`, `sha256`, `baseSha256`, `contentBase64`, `baseContentBase64`, `mutations`. Base64 representa bytes, não texto nem criptografia. `baseContentBase64` é a massa antes das mutações; `contentBase64` é o resultado final. Decodifique e grave diretamente; não faça roundtrip JSON/XML, normalização de newline ou conversão de encoding.

`ValidationResult`: `{valid:boolean,level:string,checks:[{code,severity,target,message}]}`. Use `valid` e erros `severity:"ERROR"`; warnings não são aceitação no produto. `/generate` valida a base; `/validate` valida a massa final, inclusive corrupção intencional. Uma mutação com expectativa REJECT pode retornar `valid:true` se o validador estático não detectar a falha; a expectativa não é um oráculo completo. Validação XML não equivale a um XSD certificado.

Mesma seed/spec/data/catálogo reproduz o bundle; persistir catalogHash ajuda identificar divergências. A API não possui rota replay: use `java -jar target/speedy-datalab-0.1.0.jar replay ID`, que compara o bundle regenerado. Datas em manifests produzidos pelo mapper interno podem aparecer como array `[ano,mes,dia]`; prefira ISO em novas requisições.

## Mutações e campanhas

Mutation: `{id,artifact,target,parameters,expectation}`. `parameters` default `{}`, expectativa default EXPLORE; opções convencionais EXPLORE/REJECT/NORMALIZE/ACCEPT. `artifact` opcional seleciona nome exato; omissão aplica aos artefatos compatíveis. Em mutações de jornada, o alvo é ocorrência. Consulte IDs e formatos em `/catalog`; formatos JOURNEY são estruturais.

Exemplo local por ocorrência:

```json
{"id":"endosso1","movement":"ENDOSSO","channel":"BATCH",
 "mutations":[{"id":"EMPTY_LINE","parameters":{"line":1},"expectation":"REJECT"}]}
```

Parâmetros úteis: `line` é índice de linha começando em 0; `target` batch seleciona prefixo de registro; `offset`/`length` são bytes em operadores posicionais, `value` precisa ocupar exatamente length bytes; `count` de VOLUME vai de 2 a 100; `encoding` de WRONG_ENCODING é destino dos bytes. FIELD_VALUE JSON usa `target` como propriedade de primeiro nível e `parameters.value`; não há JSONPath. Operadores XML usam nome simples do elemento; SOAP pode conter XML escapado, portanto confira se o alvo realmente corresponde ao envelope serializado.

CampaignSpec:

```json
{"base":{"product":"SA","channel":"BATCH","profile":"RCF","seed":1589,
 "referenceDate":"2026-10-01","journey":[{"id":"emissao","movement":"EMISSAO","channel":"BATCH"}]},
 "seed":42,"maxCases":3,"maxMutations":1,"durationSeconds":30,
 "execute":false,"mutationIds":["EMPTY_LINE"]}
```

Limites obrigatórios: maxCases 1..10000, maxMutations 1..10, durationSeconds 1..86400. Seed da campanha escolhe mutações/alvos; seed da base define os dados. mutationIds omitido/vazio permite todas as aplicáveis. Use base sem mutações para uma campanha com controle claro das mutações sorteadas. `environment` só é necessário quando execute true.

Progress: `{id,status,completed,cases,groups,error}`. Cada caso: `{index,bundleId,status,signature}`; índice começa em 0. Progresso: QUEUED/RUNNING; terminais COMPLETED/CANCELLED/TIME_LIMIT/STOPPED/FAILED. `completed` é número de casos registrados, não número de sucessos. Casos estáticos: STATIC_ACCEPTED/STATIC_REJECTED/INAPPLICABLE_COMBINATION; combinações inaplicáveis podem não ter bundleId. `groups` agrupa assinaturas, não cobertura de código. Consulte a cada 1–2 segundos com prazo próprio; não faça polling infinito. Reinício não retoma automaticamente campanhas.

Redução HTTP preserva os códigos de erro da falha original; não promete menor arquivo possível nem preservação de crashes reais. A CLI reduce usa predicado mais amplo (qualquer falha estática), portanto não é equivalente à redução HTTP.

## Sanitização

```json
{"files":[{"format":"JSON","contract":"CotacaoRequest","encoding":"UTF-8",
 "contentBase64":"eyJOb21lU2VndXJhZG8iOiJQZXNzb2EgRGVtbyJ9"}],
 "preserveFields":[],"preserveFieldPaths":[],"documentTypes":{}}
```

`files` de 1 a 50. JSON exige contract do catálogo; BATCH exige layout do catálogo (por exemplo SA-TProcesso); XML usa folhas reconhecidas e aceita XML escapado em xmlEntrada SOAP. Cada entrada: format, contract/layout quando aplicável, encoding, contentBase64. Encoding permitido UTF-8 (default), windows-1252 ou ISO-8859-1. Base64 máximo 24.000.000 caracteres por arquivo; soma dos bytes decodificados até 16.000.000.

`preserveFields` é excecao global por nome legado. Prefira `preserveFieldPaths:["SA-HDI-Request:Documento.Cliente.NomeCliente"]`, validada por contrato/caminho do catalogo (arrays usam []). Ambas precedem as politicas de conteudo e aparecem no report; preservam deliberadamente dados originais. `documentTypes` resolve documentos ambíguos por nome conhecido: `{"NumeroCPFCGC10":"CPF"}`; somente CPF/CNPJ, sem contradizer tipo explícito.

Resposta: `files:[{name,format,encoding,contentBase64,sha256,edits}]`, `report:[{file,field,action,reason}]`, `warnings:[string]`. O número `report.file` começa em 1, assim como as mensagens de erro por arquivo. Não há valores originais no relatório.

Política desconhecida, bytes inválidos, documento ambíguo ou estrutura inválida interrompem o lote: não reutilize resultado parcial. CPF/CNPJ gerados preservam estrutura/DV; não comprovam existência cadastral. Repetições recebem a mesma substituição dentro do lote. Cada requisição usa aleatoriedade independente, sem seed pública, mapa reversível ou persistência. Campos de risco/vínculos preservados podem permitir reidentificação; revise report e warnings antes de compartilhar. Não use o payload como log.

### Importacao e sanitizacao de ZIP

`POST /sanitize/zip/inspect` recebe `{contentBase64}` e retorna `{entries,warnings}`. Cada entrada: `index` (1..N, arquivos, sem diretorios), `path` normalizado com `/`, `size` descompactado, `format`, `encoding`, `contract`, `layout`, `candidates`, `status`. Nomes originais sao metadados locais de revisao; nao inclua o inventario original em relatorios compartilhados. Nao retorna bytes originais por entrada.

Deteccao considera conteudo: JSON tenta contratos conhecidos por nomes das propriedades; multiplos candidatos exigem escolha. XML/SOAP usa as politicas XML existentes e ainda pode ser rejeitado por campos desconhecidos. Posicionais comparam codigos/comprimentos de todas as linhas contra layouts; ambiguidades exigem escolha. UTF-8 e BOM/declaracao XML sao considerados. Bytes nao UTF-8 sem declaracao nao sao convertidos automaticamente: escolha windows-1252/ISO-8859-1 e formato manualmente. A deteccao e sugestao, nao certificacao do contrato.

`POST /sanitize/zip` recebe:

```json
{"contentBase64":"...", "entries":[
  {"index":1,"format":"JSON","encoding":"UTF-8","contract":"CotacaoRequest","exclude":false},
  {"index":2,"exclude":true}
],"preservePaths":false,"preserveFields":[],"preserveFieldPaths":[],"documentTypes":{}}
```

Cada escolha tambem aceita `layout` para BATCH. Entradas sem escolha usam sugestoes nao ambiguas. `EMPTY` so aceita zero bytes. Todo arquivo com politica desconhecida deve receber selecao valida ou `exclude:true`: nao ha copia silenciosa de originais. Logs, URLs, texto livre, HTML, CSV, PDF, ZIP aninhado e responses sem contrato ainda exigem politicas/amostras proprias; exclusao gera resultado parcial. Em erro, nenhum ZIP e devolvido.

Resposta `{name,contentBase64,sha256,partial,entries,report,warnings,edits}`. `entries` contem `{index,outputPath,action}` com SANITIZED/EMPTY/EXCLUDED_BY_OPERATOR; exclusoes nao incluem caminho original na resposta final. `report.file` corresponde ao index do inventario. Baixe contentBase64 como bytes ZIP. Todos os incluidos compartilham o mesmo contexto de substituicao, preservando documentos validos repetidos. Nomes padrao: `pasta-N/arquivo-I.ext`, com extensao do formato processado. A hierarquia de arquivos e mantida, diretorios vazios sao omitidos. Referencias textuais a nomes de arquivos nao sao reescritas. `preservePaths:true` preserva caminhos normalizados e sinaliza revisao de identificadores. Relatorios sao retornados separadamente, sem originais ou mapa reversivel; nao ficam dentro do ZIP.

Sem limite artificial de tamanho do ZIP, soma descompactada ou quantidade de arquivos/entradas. Leitura em memoria, sem extracao no disco. Caminhos absolutos, `..`, segmentos vazios, controles, drives, duplicatas apos normalizacao (inclusive diferenca de caixa) e conflitos arquivo/diretorio sao rejeitados. Nomes com flag UTF-8 usam UTF-8; nomes legados usam IBM437 e metadados Unicode Path (0x7075) com CRC validado. ZIPs ilegíveis ou corrompidos continuam rejeitados. JSON/XML usam patches locais no original, sem roundtrip de serializacao; BATCH mantem largura/terminadores. Fora dos intervalos editados, os bytes descompactados permanecem identicos. BOM UTF-8 e preservado e nao pode contradizer o encoding escolhido. Originais e resultado nao sao salvos no H2/historico nem em output pela API.

Teste sintetico: `.\scripts\api-smoke-zip.ps1`; `-WriteFixture` grava apenas o ZIP demonstrativo sintetico em `output/fixtures/zip-sintetico-demo.zip`. Exemplos reais pendentes e instrucoes de coleta: [ZIP-SANITIZER.md](ZIP-SANITIZER.md).

## Execução opcional e erros

`/run` chama somente ambiente configurado e habilitado em `config/environments.json`; GET environments mostra ready. Esse arquivo é local/ignorado. Com ambiente ausente retorna HTTP 200 e `status:"ENVIRONMENT_FAILURE"`. `dryRun:true` ainda inicia o processo externo: o runner é responsável por respeitar a simulação. Não execute nem habilite runners como parte de simples geração.

RunResult: `{id,bundleId,status,steps,divergences,evidenceDirectory}`. Status de runner suportados: PASSED, EXPECTED_REJECTION, NORMALIZED, BUSINESS_FAILURE, ENVIRONMENT_FAILURE, CRASH, TIMEOUT, DIVERGENCE, DRY_RUN; interrupção pode gerar CANCELLED. Sucesso exige evidências por etapa. Execuções usam lock do recurso configurado; recuperação de baseline é responsabilidade externa. A API não possui rota GET de resultado de run: guarde a resposta/evidências.

| Situação | HTTP / comportamento atual |
|---|---|
| IllegalArgumentException: ID, domínio, referência, mutação, tipo documental inválidos | 400 JSON `{"error":"mensagem"}`. Corrija entrada ou descubra contrato. |
| IOException: bundle inexistente/leitura local falha | 500 JSON `{"error":"Falha ao acessar artefatos locais"}`; não é 404 atualmente. |
| Corpo malformado, query obrigatória ausente ou erro do framework | Geralmente 400; corpo segue Spring e não necessariamente contém `error`. |
| Outras falhas não tratadas | 500 do framework; não há envelope uniforme para todos os erros. |
| Validação final rejeita a massa | 200, `valid:false`. Pode ser resultado esperado de caso negativo. |
| Campanha falha depois de criada | POST foi 200; GET retorna FAILED/error ou STOPPED. |

Não existe chave de idempotência. Bundle ID é determinístico e geração repetida grava novamente a mesma pasta/metadados; campanha e run criam novos IDs. Não repita POST run após timeout sem verificar evidências/estado externo. Datas e mensagens não devem ser usadas como identificadores estáveis de erro; prefira Check.code quando disponível.


## Contratos de exportacao SA no sanitizador

`GET /sanitize/catalog` inclui `exportContracts`: cada perfil possui `id`, `format`, `source`, `containers` e `fields`. Campos sao registrados por caminho completo; `[]` identifica elementos de colecoes. Acoes incluem PRESERVE, DOCUMENT, NAME, EMAIL, PHONE, ADDRESS, DIGITS e CLEAR. Estruturas, campos e atributos desconhecidos bloqueiam a sanitizacao; JSON com chaves duplicadas tambem e rejeitado.

IDs atuais: `Speedy-Multicalculo` (XML), `SA-HDI-Request` (JSON cotacao), `SA-HDI-PropostaRequest` (JSON proposta), `SA-HDI-CotacaoResponse` e `SA-HDI-PropostaResponse` (JSON), `SA-HDI-ModeloSOAP` (XML). Consulte o catalogo para integracoes, sem manter uma lista fixa. Informe o perfil em `files[].contract` na API de arquivos ou `entries[].contract` na API ZIP, inclusive para XML. A deteccao ZIP sugere um contrato apenas quando a estrutura e inequivoca.

`format:"TEXT",contract:"TEXT-Clear"` e remocao integral explicita (TEXT sem contrato mantem o comportamento legado de remocao). RVL-Observacao exige gramatica conhecida; URL-Redacted troca apenas autoridade catalogada. Autenticacao.CpfCnpj/Senha nos requests SA/HDI/SOAP sao valores padrao do sistema e permanecem por caminho exato; documentos pessoais continuam DOCUMENT. LocalChamada e Documento.Filtro SOAP sao operacionais e permanecem. Conteudo sem politica comprovada exige revisao, nao apagamento silencioso. Campos anteriormente CLEAR nao comprovados passam a REVIEW: vazio permanece; nao vazio bloqueia ate revisao ou excecao contextual explicita.


## Observacoes estruturadas

`GET /sanitize/catalog` inclui `textContracts: ["RVL-Observacao","URL-Redacted"]` e politica OBSERVATION. Para arquivo avulso, envie `{format:"TEXT",contract:"RVL-Observacao",layout:"santander-emissao-propostas",encoding:"UTF-8",contentBase64:"..."}` em files. Para ZIP, informe os mesmos campos em entries, com index. Layout e obrigatorio quando houver Conteudo Linha; deve corresponder exatamente ao produto e registro. Nao escolha por comprimento apenas. O motor confere comprimento, codigo e cobertura de campos; registros com resto/conteudo sem politica bloqueiam a operacao com HTTP400. Excecoes explicitas de preservacao tambem valem para observacoes; o report identifica essa decisao do operador.

A linha embutida recebe o mesmo sanitizador batch/contexto do lote, preservando literalmente o envelope, acentos e diagnostico reconhecido. Diagnostico desconhecido bloqueia. Validacoes Java substituem somente o valor pessoal embutido; nomes de campo, limite, prefixo e classe da excecao permanecem. Comprimento original aparece em ORIGINAL_VALUE_LENGTH_N no report, sem acrescentar texto ao payload. Causas nao classificadas bloqueiam; nao sao apagadas. Documento pessoal invalido/sem tipo recebe marcador apenas no intervalo do valor pessoal. Textos sem gramatica exigem revisao ou remocao integral explicita.

Razoes no report incluem OBSERVATION_EMBEDDED_LINE_SANITIZED, OBSERVATION_VALIDATION_VALUE_SANITIZED, OBSERVATION_INVALID_DOCUMENT_CLEARED, OBSERVATION_JAVA_ENVELOPE_SANITIZED, ORIGINAL_VALUE_LENGTH_N e OBSERVATION_TECHNICAL_RECOGNIZED. Excecoes sao OPERATOR_OVERRIDE (nome global) ou OPERATOR_PATH_OVERRIDE (contrato/caminho). Nenhum original aparece no report. files[].layout informa o layout de linhas embutidas; TEXT-Clear remove integralmente por decisao explicita.

## Sanitizacao de veiculos e registro13

`GET /sanitize/catalog` inclui politicas `PLATE`, `VIN`, `PARTNER_MESSAGE`, `record13Variants` e `record13Layouts`. Placas antigas/Mercosul preservam formato e prefixo; VIN17 preserva descritores/ano/fabrica, substitui serie, preservando os primeiros11 caracteres; quando posicao9 comporta DV (0-9/X), gera serie com DV compativel. Campos e critica073/AJP016 compartilham correspondencia dentro do lote; nenhum valor original entra no report. VIN legado/estrutura desconhecida exige revisao e bloqueia exportacao. Mensagens desconhecidas do parceiro bloqueiam para revisao. Gramaticas fechadas preservam as sete classes de mensagens da cotacao conferida (bonus, RCF DM/DP, premio, validade e coberturas0980/0981), descricao SOAP de carteira nao cadastrada e mensagens de proposta conhecidas; critica073 altera apenas placa/chassi.

Registro13 PF/PJ requer registro05 original da mesma proposta e layout em `files[]` BATCH do lote. Tipo1=PF,2=PJ; nao e inferido pelo CPF/CNPJ nem alterado. A ordem dos arquivos nao importa. Tipo ausente/invalido/conflitante, layout nao habilitado, tamanho divergente ou cauda nao vazia sem politica bloqueiam o lote. Consulte os offsets/politicas em `record13Variants`; layouts permitidos em `record13Layouts`. Uma observacao13 isolada pode usar TEXT-Clear ou exigir o batch original como contexto.

## Garantia literal e intervalos de edicao

`GET /sanitize/catalog` retorna `literalPreservation:true`, `transportAliases`, BUSINESS_LOG e REVIEW. Os parsers validam/contextualizam; a saida usa intervalos no texto original. `edits` e lista `{file,startByte,endByte,replacementBytes,reason}`; offsets sao base0, fim exclusivo, relativos aos bytes originais. `replacementBytes` e comprimento do substituto (nao seu conteudo). Em ZIP, file corresponde ao index do inventario e offsets incluem BOM. Compare os segmentos entre intervalos, ajustando o cursor da saida pelo comprimento de cada substituto. Nenhum original/base64 entra no report. Salve contentBase64 diretamente em bytes.

Nao ha reformatacao de JSON, normalizacao de numeros (0.0,0.00,-0.0,expoentes), ordem, whitespace, escapes, XML/prologo, tags vazias, encoding, BOM ou EOL. CDATA simples e XML escapado embutido usam mapas de posicoes; folhas mistas alteradas e formas ambiguas bloqueiam. Comentarios tecnicos reconhecidos/vazios ficam literais; comentarios e PI nao classificados exigem revisao/exclusao. O ZIP pode ser reconstruido e nomes de entradas seguem preservePaths; a garantia refere-se ao conteudo descompactado.

BUSINESS_LOG preserva o formato comprovado pacote;;;;;parcela:adicional:taxa (`Bibliotecas/UWebServiceHDI.pas`, TLogWebServiceObservacao.ToString). Conteudos diferentes em CONTEUDO_MSG/LogWebservice.Observacao exigem contrato, incluindo a secao7 de perguntas de perfil: nao apagar nem inferir ausencia de dados pessoais.

URL-Redacted mantem scheme, porta, path e componentes operacionais aprovados. Autoridades HDI WS usam wshdi; HDI REST usa apihdi. Nenhum alias e resolvido/chamado. Origem desconhecida, userinfo ou query/fragmento sem politica bloqueiam; namespaces/SOAPAction permanecem contratuais. Excecoes preserveFieldPaths valem tambem em POST /sanitize/zip e nao se confundem com preservePaths (nomes das entradas).

Batch UTF-8 multibyte bloqueia ate contrato de largura em bytes comprovado; UTF-8 ASCII, windows-1252 e ISO-8859-1 preservam offsets/largura. Limite do planejador lexical: produto dos comprimentos dos trechos divergentes ate2.000.000; excesso bloqueia, sem normalizacao alternativa.

Padding posicional existente e preservado quando a substituicao tem o mesmo comprimento; campos pessoais de comprimento diferente usam o padding do layout dentro do proprio intervalo autorizado. Filler nao vazio/nao zero sem politica bloqueia. Cartao completo preserva prefixo BIN8 e padding, substitui serie e recalcula Luhn; cartao mascarado/estrutura nao suportada exige revisao. Agencia/conta/DVs e documentos de corretor/beneficiario nao classificados conjuntamente usam REVIEW, preservando apenas vazios/placeholders zero ate contrato comprovado.

Verificacao executavel adicional: scripts/api-smoke-literal.ps1 testa identidade JSON/XML sem dados pessoais e alias de autoridade usando somente a API local.

## Proposta SA e registro90 fragmentado

BUSINESS_LOG também aceita o contrato fragmentado revisado: sequência Registro9001..N em JSON / SEQUENCIAL_MSG01..N em MCS, fragmentos intermediários de224 caracteres, nove seções mais terminador vazio. A validação acontece no conteúdo concatenado antes de qualquer folha ser preservada. As oito seções iniciais exigem tuplas numéricas e aridades explícitas; a seção atuarial tem112 chaves tipadas em sanitizer-business-log.json. Chave nova, duplicada, formato desconhecido, sequência incompleta/reordenada ou texto pessoal inesperado bloqueiam o lote. Não há exceção global nem apagamento de fragmentos.

GET /sanitize/catalog publica businessLogContract. Report inclui CLASSIFIED_BUSINESS_LOG_* por subcampo e CLASSIFIED_LOG_FRAGMENT por fragmento. CEP/nascimento mantêm a política de risco existente e são reportados como REVIEWED_RISK_VALUE_PRESERVED: sanitização seletiva não é anonimização total nem garante aceite do parceiro. Os fragmentos originais, inclusive cortes no meio de chaves/valores, permanecem literais.

SA-HDI-PropostaRequest:Documento.NomeArquivo preserva somente o rótulo fixo Cotação On-Line, comprovado em uProposta1589.pas:1111-1118, com SYSTEM_ONLINE_ORIGIN_LABEL. Outros valores não vazios continuam REVIEW; não se libera nome de arquivo arbitrário.

Numero em Cliente dos requests/responses SA HDI e numero do endereco, conforme uProposta1589.pas:504-505: usa DIGITS coerente com PROPOSTA_NUMEROENDERECO. NumeroDocumento permanece referencia do seguro e nao e alterado.

Contratos adicionais ACHDI/SA e evidencias de preservacao literal: [ACHDI-SANITIZER.md](ACHDI-SANITIZER.md). Hosts `ac2019` e `testador.multitabelas.com.br` sao preservados como texto, sem acesso de rede.

## Importacao de massa para edicao

POST /api/generation/import recebe {files:[{name,contentBase64}]} ou {zipBase64}, exclusivamente. Inspeciona contratos, formatos e encoding com o catalogo de sanitizacao; entradas desconhecidas ou ambiguas rejeitam o lote inteiro. Sanitiza antes de retornar files (name anonimo, format, encoding, contract, layout, contentBase64), report e warnings. Sem limite artificial de quantidade de arquivos ou tamanho. Nenhum original ou resultado e persistido. A edicao literal posterior nao certifica validade funcional ou anonimato; nomes originais nao sao retornados.

## Carregamento de massa no formulario de cenarios

### Manipulacao literal da massa

POST `/api/generation/workspace` recebe o mesmo envelope de arquivos/ZIP e escolhas de contrato de `/api/generation/import-scenario`. Sanitiza o lote antes de expor qualquer campo. Retorna `files` com identificadores estaveis, nomes privados originais, formato, contrato/layout, encoding e bytes sanitizados; `cases` agrupa ocorrencias por referencias de proposta/apolice/renovacao encontradas no conteudo. Cada caso contem `movements`, grupos de assunto e campos `{id,label,name,path,value,type,editable,width}`. Ocorrencias sem movimento comprovado permanecem `ARQUIVO`; respostas sao artefatos de resposta, sem inventar uma emissao. A massa nao usa `ScenarioSpec` e nao tem seu limite de100 ocorrencias. `productContext` conserva o contexto explicito de produto nos contratos compartilhados. Originais e resultados nao sao persistidos nem registrados em logs.

POST `/api/generation/workspace/zip-review` recebe `{contentBase64,preservePaths:true,entries:[{index,project}]}`, com `entries` opcional. Aceita apenas escolhas de projeto por entrada. Exclusoes, substituicoes de formato, encoding, contrato ou layout, excecoes de sanitizacao e contratos ambiguos bloqueiam a revisao com HTTP 400. Falhas de sanitizacao tambem retornam HTTP 400, sem ZIP nem workspace.

A resposta `{result,workspace}` contem o resultado padrao de `/api/sanitize/zip` com `partial:false` e o workspace com `productContext:null`. Para cada decisao, `workspace.files` usa `arquivo-<index>` como ID, `outputPath` como nome e os bytes extraidos do proprio ZIP sanitizado, inclusive BOM, encoding e arquivos vazios. Os casos e campos sao analisados a partir desses bytes. O relatorio usa os indices do inventario e a sanitizacao ocorre uma vez para o lote inteiro. O processamento ocorre em memoria e os caminhos preservados sao metadados de revisao local.

POST `/api/generation/workspace/export` recebe `{workspace,caseId,edits:[{fieldId,value}]}`. `caseId:null` exporta todos os arquivos; um caso selecionado exporta seus arquivos e registros associados. Os campos sao reconstruidos a partir dos bytes de `workspace.files`, sem confiar nas definicoes de campo devolvidas pelo cliente. IDs inexistentes, alteracoes fora do caso, campos tecnicos nao editaveis, catalogo diferente, largura excedida e caracteres nao representaveis no encoding original sao erros. Retorna `{name,contentBase64,files,warnings}` com ZIP e arquivos editados. Nomes/pastas privados originais sao mantidos; nao compartilhe esse inventario como relatorio.

POST `/api/generation/workspace/context` recebe `{workspace,product}` para contratos sem seguradora, como `VistoriaRequest`. Reinterpreta os arquivos ja sanitizados, mantendo seus bytes e report; nao sanitiza novamente. Verifica as capacidades reais do produto. Seguradora explicitamente presente no contrato e produto identificado pelo layout prevalecem sobre o contexto escolhido. Casos incluem `proposals`, a lista de referencias reconhecidas na mesma historia, para pesquisa de propostas de renovacao sem perder os demais movimentos.

Uma emissao com pedido e DOC inequivocamente associados e apresentada como um movimento. Campos equivalentes comprovados e com o mesmo valor literal, como placa e chassi, aparecem uma vez com `fileCount` indicando seus arquivos. A exportacao reconstrui os alvos a partir dos bytes e aplica a alteracao em todos esses campos da mesma ocorrencia. Valores divergentes continuam independentes e identificados pela origem; endossos e renovacoes nao recebem propagacao automatica. Campos repetidos de veiculos/nomes sem alvo inequivoco permanecem separados.

Referencias de cotacao/calculo Autocompara e cotacao VC usam namespaces distintos, assim como proposta interna Autocompara e proposta da seguradora. Cotacao, crivo e vistoria comprovadamente relacionados sao incluidos na historia da proposta. Uma cotacao compartilhada por duas propostas pode aparecer nas duas historias, sem unir suas emissoes. Igualdade de nome, CPF, placa ou chassi nao decide o pertencimento. Referencias ausentes ou ambiguas nao autorizam inventar movimentos ou alterar a origem.

Edicoes sao literais: nao recalculam premios, IOF, parcelas ou datas vinculadas e nao propagam valores iguais entre ocorrencias. XML/JSON mantem seus intervalos nao alterados, BOM e terminadores; batch mantem largura e preenchimento. Sem edicao e sem recorte, os bytes de cada arquivo sanitizado permanecem identicos. A validacao de formato/tipo nao certifica consistencia de negocio, aceite do parceiro nem anonimato. O recorte de um caso batch conserva seus wrappers de transporte e atualiza contadores conhecidos; nunca regenera o restante por um perfil sintetico.

POST `/api/generation/import-scenario` recebe `{files:[{name,contentBase64}],product,seed,referenceDate}` ou `{zipBase64,product,seed,referenceDate}`. `files` e `zipBase64` sao exclusivos. A resposta contem `spec` (ScenarioSpec com journey), `report` e `warnings`. Nao persiste originais, arquivos sanitizados nem bundles; a geracao posterior continua em `/generate`.

`allowFilesOnly:true` permite carregar os arquivos quando a sanitizacao termina, mas os contratos nao descrevem uma jornada editavel ou sua ordem nao pode ser identificada. Nesse caso `spec:null`; nao se inventa uma emissao. A resposta inclui `files:[{name,format,encoding,contract,layout,contentBase64}]` com os bytes sanitizados, encoding original e nomes originais para uso privado local. Nomes podem identificar pessoas: nao inclua essa lista em relatorios compartilhados. Quando uma jornada pode ser restaurada, `spec` e `files` sao retornados juntos. A GUI usa esse modo para respostas XML/JSON, observacoes e demais arquivos suportados pelo sanitizador. Falhas de sanitizacao continuam rejeitando a carga; nunca retornam originais como alternativa. ZIP com manifesto continua exigindo uma jornada coerente.

O inventario de ZIP inclui `encoding`, `contract`, `layout` e `candidates`. Para arquivos individuais, consulte `/api/sanitize/file/inspect`. Contratos ambiguos podem ser escolhidos em `entries:[{index,contract}]` ou `entries:[{index,layout}]`; indices referem-se ao inventario original, antes de selecao ou ordenacao. A escolha deve pertencer aos candidatos detectados. Arquivos sem suporte no ZIP precisam ser excluidos explicitamente por `selectedEntries`/`excludeOthers`; nao sao copiados para a massa carregada.

ZIPs com arquivos de apoio usam primeiro POST `/api/generation/import-scenario/inspect` com `{zipBase64}`. Retorna `entries` (indice, caminho privado, passo, formato, tamanho, sugestao, motivo e grupo) e `manifest`. Caminhos podem conter dados pessoais: use apenas na revisao local, nunca em relatorios compartilhados. A sugestao nao autoriza excluir arquivos. Para carregar, envie `selectedEntries:[indices]` e `excludeOthers:true` apos confirmacao do operador. A resposta inclui `partial` e `excludedEntries` somente como indices; arquivos excluidos nao sao lidos como movimentos, copiados ou exportados. ZIPs internos permanecem entradas independentes, sem expansao implicita. Um ZIP pode conter mais de uma jornada; selecione uma por importacao.

Movimentos importados carregam `options.__sourceArtifacts` e `options.__sourceOptions`, com arquivos previamente sanitizados e nomes anonimos. Sem edicoes, a geracao preserva seus bytes. Edicoes suportadas alteram intervalos literais, mantendo coberturas adicionais e registros nao editados. Alteracoes sem mapeamento retornam erro; nunca convertem silenciosamente a massa para as coberturas de um perfil sintetico. Essas chaves sao metadados reservados e devem acompanhar a jornada ao salvar/reabrir o cenario. Validacao estatica continua necessaria e nao certifica aceite do parceiro.

POST `/generate` permite exportar inconsistencias restritas aos artefatos importados, com aviso e status local `INVALID`; o ZIP inclui `validation.json`. Erros em artefatos sinteticos continuam bloqueando a geracao. HTTP 200 nao implica `ValidationResult.valid:true`. XML de proposta pode ser `xmlEntrada` diretamente ou o envelope SOAP conhecido. DOC SA suporta IT de888 colunas sem FIPE final,896 padrao e898 somente quando as duas colunas extras sao brancas; os bytes nao sao completados ou truncados. Contas combinadas CT SA/033 usam banco/agencia e preservam o resultado do DV; outros contextos continuam bloqueados para revisao.

A identificacao consulta contratos/layouts existentes e a sanitizacao termina antes de qualquer valor preencher o formulario. O produto e inferido dos contratos e codigos dos arquivos; `product` fornece contexto explicito para layouts posicionais compartilhados. Produto misturado, origem desconhecida, encoding ambiguo, campos sem equivalente, passos contraditorios e conflitos entre proposta e DOC rejeitam a carga inteira. Um erro preserva a jornada atual da interface.

- ZIP exportado pela aplicacao: usa `steps`/dependencias e verifica hashes dos arquivos de `payloads/` e `base/`. Os valores de `manifest.spec.options`, `overrides`, `resolved` e base64 embutidos nao preenchem o formulario. Somente payloads sanitizados fornecem valores; produto, seed e data sao metadados, com verificacao do produto contra o conteudo.
- ZIP comum/arquivos separados: ordem explicita em pastas ou nomes `Passo 01`, `Passo 02`, ou nos nomes numerados legados gerados pela aplicacao. IDs de ocorrencia nao sao numeros de ordem. Nao ordena uma jornada pelos IDs nem pela ordem arbitraria de upload.
- Arquivo posicional agregado: mantem a ordem dos blocos de registros; agrupamentos ambiguos entre segurados e contratos sao erros.
- Proposta e DOC da mesma emissao sao uma ocorrencia; endossos repetidos permanecem independentes. Renovacao referencia a apolice anterior completa. Ausencia de um pedido XML/JSON nao autoriza alterar sua proposta: DOC SA com proposta de prefixo nao zero usa XML, pois o parser do pedido SA BATCH exige prefixo zero.

A GUI restaura produto, formato, cobertura, opcoes, personalizacoes e vinculos. Parcelas com datas mensais padrao sao recalculadas; datas especificas permanecem personalizacoes. Ao reduzir parcelas, a GUI remove personalizacoes das parcelas removidas. Alterar PF/PJ exige informar um documento coerente quando a massa importada possui esse campo. Inconsistencias de negocio da origem permanecem no arquivo sanitizado e aparecem em warnings; nao impedem carregar uma massa de regressao. Edicoes sem mapeamento literal, incluindo personalizacoes avancadas, troca de canal/perfil, limites sem identificacao de cobertura e quantidade de parcelas JSON, retornam erro. Validacao estatica nao certifica aceite dos parceiros.

`seed` e `referenceDate` explicitos da tela servem de contexto para arquivos sem esses metadados. Data identificavel no arquivo ou no manifesto tem precedencia. Sem limite artificial de quantidade/tamanho dos arquivos; a jornada continua limitada a100 ocorrencias. Sanitizacao seletiva nao garante anonimato: revise report/warnings, inclusive referencias e dados de risco preservados.

## Sanitizacao de arquivo individual

POST `/api/sanitize/file/inspect` recebe `{name,contentBase64}` e retorna `{format,encoding,contract,layout,candidates,size}`. Usa as mesmas politicas e limites da inspecao ZIP, sem persistir o original. A extensao nao determina o contrato. A GUI aceita XML, JSON e TXT, incluindo propostas isoladas.

POST `/api/sanitize/file` recebe o mesmo corpo e, quando a inspecao retorna varios candidatos, `contract` ou `layout` escolhido explicitamente entre eles. Retorna `{files,report,warnings}` com um arquivo sanitizado usando o nome original do upload (somente o nome, sem diretorios). O nome original nao e incluido no report nem nos warnings. A GUI baixa os bytes de `files[0].contentBase64` diretamente; nao reserializa nem altera encoding/EOL. Formato, encoding ou politica desconhecidos bloqueiam a operacao; escolhas fora dos candidatos tambem sao erros. Falhas mantem o ultimo resultado sanitizado disponivel na tela. Sem limite artificial de tamanho. A sanitizacao continua seletiva e exige revisar avisos antes de compartilhar.

Os endpoints que recebem arquivos usam um parser de envelopes sem limite artificial para strings Base64, incluindo geracao/validacao de bundles e campanhas com arquivos importados. Os demais parsers mantem suas restricoes padrao.

## Exportacao estrita de ZIP

POST `/api/sanitize/zip` ignora o campo legado `copyUnsupported`, mesmo se enviado como `true`. Uma entrada sem tratamento bloqueia o ZIP inteiro. A API permite excluir entradas explicitamente com `entries:[{index:4,exclude:true}]`. O resultado parcial omite essas entradas e marca `partial:true`. A interface aceita apenas resultados completos.

Contratos de sanitizacao cotejados com os DTOs Java de cotacao/proposta e layouts Delphi de retorno: [SANITIZER-CONTRACTS-JAVA-DELPHI.md](SANITIZER-CONTRACTS-JAVA-DELPHI.md). Contratos completos tem prioridade sobre aliases antigos por campos raiz; telefones Long permanecem numericos apenas quando declarados no contrato. Retornos de parcela usam SUSEP1589/6572 para resolver aliases de layout. Callback configuravel HTTP/HTTPS sem userinfo/query/fragmento permanece literal.

## Contratos de origem e SOAP legado

Retornos AC de proposta aceitam os campos opcionais do DTO Java; Voucher nao nulo continua sujeito a revisao. Parcelas e cartoes SOAP usam politicas de titular, documento, telefone, conta e token. As descrições de pagamento aceitam Boleto, Cartão de Crédito e Débito em Conta, com variantes específicas na confirmação de proposta HDI. Contas Itaú 341 preservam agencia, digito e validade original. O retorno de cotacao XML usa a raiz exata retorno e itens PlanoPagamento; mensagens continuam sujeitas a suas politicas.

XML Windows-1252 sem declaracao de encoding e sem BOM e reconhecido automaticamente somente quando corresponde a um unico contrato SOAP completo. Declaracoes contraditorias, campos desconhecidos e mensagens sem politica continuam sem sanitizacao automatica. O encoding e os bytes fora dos intervalos editados sao preservados. Entradas sem tratamento bloqueiam a exportacao.

## Co-corretor SA e fidelidade de arquivos importados

A proposta SA XML oferece campos do registro28 em Corretor: codigos SUSEP, CNPJs, tipo e comissoes. Overrides usam as chaves xml do catalogo. A interface apresenta comissoes em porcentagem; o XML usa escala100000000 (20% corresponde a2000000000), conforme formataValor do Delphi. Ao carregar, os campos sao preenchidos a partir do XML sanitizado e permitem edicao literal, inclusive inclusao de campos ausentes no registro28. Outras edicoes avancadas importadas continuam bloqueadas quando nao possuem mapeamento.

Sanitizacao e replay da massa carregada mantem o encoding identificado de cada artefato, declaracao XML, BOM e quebras de linha. A divisao de lotes reutiliza os intervalos originais, sem normalizar LF/CRLF. Caracteres novos nao representaveis no encoding original causam erro; nao ha conversao automatica para UTF-8. A previa diferencia ISO-8859-1 de Windows-1252 e UTF-8; downloads usam diretamente os bytes contentBase64.

## Campos de cotacao e XML

A interface apresenta os campos primitivos de negocio do catalogo por assunto, incluindo coberturas, assistencia, carro reserva, bonus, renovacao e campos exclusivos do XML. Cotacao JSON usa options.commissionBasisPoints para PercentualComissao (20%=2000), options.materialLimitCents para DanosMateriais e options.bodilyLimitCents para DanosCorporais. Esses controles sao preenchidos e editados literalmente na massa carregada. Descontos e renda mensal usam as escalas comprovadas em docs/FIELD-COVERAGE.md; demais codigos e PercentualFipe nao recebem escala presumida.

O corretor configurado no JSON enviado a seguradora e distinto dos campos do DTO CotacaoRequest. A geracao nao inventa propriedades de entrada para configurar esse corretor. Overrides XML substituem aliases equivalentes do DTO sem duplicar tags. Campos avancados importados sem mapeamento literal continuam somente para leitura.


Registro 13 batch: os campos de geracao, importacao e validacao usam o contrato PF/PJ concreto selecionado pelo registro 05 da mesma proposta; o campo temporario Resto nao e exposto. SA PF inclui NomeSocial nas colunas 176–295. Veja [RECORD13.md](RECORD13.md). A inspecao aceita Windows-1252 para batch sem BOM/declaracao quando UTF-8 falha e um unico layout corresponde a todas as linhas, preservando os bytes no encoding original.


Fillers declarados no layout batch sao preservados literalmente e nao bloqueiam sanitizacao. Conteudo diferente de espacos, NUL e zeros gera report NONEMPTY_FILLER_PRESERVED e aviso agregado; pode conter dados pessoais e nao e interpretado nem apagado. Documentos do segurado no registro 10 usam o tipo PF/PJ original do registro 05 da mesma proposta quando inequivoco.


Substituicao de nomes, enderecos, cidades e emails preserva tamanho, caixa, espacos, pontuacao e caracteres acentuados nas mesmas posicoes; letras ASCII e digitos sao substituidos. Cidade/municipio textual e sanitizado, enquanto codigos de cidade/municipio continuam operacionais. Textos com apenas caracteres sem substituicao possivel sao preservados e identificados no report. A estrutura preservada nao garante anonimato.


Retorno SA DOC: variante CT de 899 colunas aceita extensao final de 12 digitos, preservada como filler com aviso quando nao vazia. IT de 898 colunas conserva dois espacos finais. Linha isolada `?` e preservada com aviso no layout SA, sem ser interpretada como registro; a inspecao exige header HE com SUSEP 1589 para reconhecer essa excecao. Outros registros/colunas desconhecidos continuam bloqueados. Cartao inteiramente mascarado com X/asteriscos e preservado como FULLY_MASKED_CARD. Contas do banco 001 usam DVContaBancoDoBrasil do Delphi (pesos 2..9, resto modulo 11, 10 corresponde a X), preservando DV e condicao de validade, tamanho e padding. A agencia nao participa do DV001 e suas cinco colunas do CT sao preservadas.


Sanitizacao batch aceita linhas vazias, preservando seus bytes e terminadores. Header 01 dos layouts de proposta com campos reais ate a coluna 110 pode ter apenas parte do filler 111–300 (largura 110–299); nenhum padding e inserido. Ausencia de campos reais continua invalida. Inspecao ignora linhas vazias ao comparar layouts; a validacao funcional da jornada permanece independente da sanitizacao.


## Regras de sanitização por projeto

GET /api/sanitize/catalog inclui sensitiveRules com version e rules da lista ativa. As ações dos perfis de exportação já incluem as regras aplicáveis. Nos contratos compartilhados, consulte também as regras por projeto.

POST /api/sanitize aceita project em cada item de files. POST /api/sanitize/file aceita project no corpo. POST /api/sanitize/zip aceita project por entrada em entries junto com index. Informe ACSA, ACHDI, ACAllianz ou ACZurich para os contratos JSON compartilhados que tenham regra específica no campo processado. O campo é opcional nos demais casos. As decisões de uma entrada não selecionam o projeto das demais.

[Formato, exemplos e validação](SENSITIVE-RULES.md)


## Diagnóstico da inspeção

A resposta de POST /api/sanitize/file/inspect e cada entrada de POST /api/sanitize/zip/inspect podem incluir diagnostic, uma mensagem para o operador. Quando não há aviso, o valor é null. O frontend também funciona com respostas antigas sem esse campo. Para ZIPs bloqueados, a tela exibe até cinco índices e informa quantas entradas adicionais precisam de revisão.

Quando a declaração XML indica uma codificação inválida, incompatível com os bytes ou sem suporte, a inspeção devolve `encoding: null` e orienta conferir a exportação na origem. O envio desse arquivo avulso para sanitização retorna HTTP 400 com o diagnóstico. Consulte as [regras de confirmação de proposta HDI](ACHDI-SANITIZER.md) para planos de pagamento, mensagens e campos sujeitos a revisão.

Nos batches com cabeçalho HE reconhecido de HDI ou SA, a análise compara os registros com os layouts do projeto indicado. Nos arquivos iniciados por 01, usa as referências de envio do Santander sem deduzir a seguradora. Quando possível, mostra a quantidade de registros compatíveis e a primeira divergência, com número da linha física, código conhecido e comprimentos em posições. Linhas em branco não contam como registros. Os tamanhos não representam bytes em UTF-8 multibyte.

O diagnóstico não cria candidatos nem autoriza a exportação. O sistema não preenche colunas ausentes, não corta sufixos e não recodifica arquivos. As regras de sanitização podem bloquear o conteúdo depois da inspeção. Não use o caminho original das entradas ou o conteúdo do arquivo em relatórios compartilhados.
