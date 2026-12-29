# ZIPs no sanitizador

Na aba **Sanitizar**, escolha um ZIP com arquivos suportados. Uma entrada sem tratamento bloqueia o download inteiro. Veja o [fluxo da interface](SANITIZER-GUI.md).

### Revisar vínculos HDI

Quando houver cotação e proposta HDI com referências divergentes, o download aguarda sua decisão. **Manter referências originais** baixa o ZIP sanitizado sem ajustar os vínculos. **Cancelar** interrompe a revisão. Para criar uma cópia, selecione o par e use a sugestão automática ou a revisão manual. Se o vínculo for ambíguo, a opção automática fica desabilitada.

Confira a prévia e selecione **Aplicar e validar cópia**. A cópia inclui o lote sanitizado inteiro e altera apenas as referências JSON do par selecionado. Os arquivos SOAP permanecem como saíram da sanitização. Baixe a cópia e, se desejar, o relatório sem valores ou nomes de arquivos. Verifique os alertas de divergência com os retornos antes de reproduzir o cenário. A conferência local não valida a execução no Java do produto.

Na API, a exclusao explicita de entradas gera **sanitizado-parcial.zip** sem os arquivos excluidos. Nomes e diretorios recebem indices por padrao na API. A interface pede `preservePaths:true`. Revise nomes e referencias de negocio antes de compartilhar.

Suporte atual: JSON dos contratos existentes, XML/SOAP com folhas conhecidas e layouts posicionais do catalogo, incluindo exportacoes SA com MULTICALCULO, requests/responses HDI de cotacao/proposta e SOAP de busca de modelos. Requests de proposta e cotacao possuem contratos separados porque suas colecoes diferem. Formato e encoding sao avaliados por entrada, sem confiar na extensao.

URLs isoladas usam URL-Redacted: somente autoridade HDI catalogada vira wshdi/apihdi, mantendo scheme/porta/servico/formato. Origens e componentes desconhecidos exigem revisao. Para apagar texto inteiro, escolha TEXT-Clear explicitamente; excluir entrada produz ZIP parcial. HTML, CSV, PDF e ZIPs internos continuam exigindo politica/exclusao.

Nos requests SA/HDI/SOAP, Autenticacao.CpfCnpj/Senha padrao sao preservados por caminho exato, conforme decisao do operador. CPF/CNPJ pessoais continuam substituidos com DV/coerencia. LocalChamada, Filtro SOAP e mensagens tecnicas comprovadas sao preservados. Conteudo anteriormente CLEAR sem classificacao comprovada usa REVIEW: nao vazio bloqueia; vazio permanece. Nao apague mensagens/campos desconhecidos para aparentar uma massa equivalente.

## Amostras para ampliar as politicas

O levantamento de origem esta em `revolution-web/docs/levantamento-zips-download-sanitizador.md`, baseado no codigo do Revolution, sem downloads de producao. Para confirmar contratos reais e tratar os formatos pendentes, as primeiras amostras necessarias sao:

1. **Cotacao SA/AutoCompara**: no Gerenciador AutoCompara, selecione a linha pelo radio e abra **Visualizar Dados > Cotacao**. Na janela **XML's de Cotacao**, clique **Download dos Dados**. O ZIP tem prefixo `AC_DADOS_COTACAO`; a variante SA legada usa data/hora no nome. Na variante que apresenta selecao de arquivos, revise as entradas desejadas antes de Download.
2. **Proposta AC + APL**: no Gerenciador Propostas AutoCompara, expanda a seta da proposta, abra **Processamento Santander (XML's e obs) > Dados da proposta > Download dos XMLs**. O pacote tem prefixo `AC_XML`.
3. **Ocorrencia especifica da seguradora**: no historico expandido da proposta, abra **Detalhes (+) > Processamento com seguradora (XML's e obs) > Mais informacoes > Download dos XMLs**. Esse caminho da tela original, fora da variante V2, produz `Proposta_XML_Multiplo`.

Amostras autorizadas de cotacao e ocorrencia da seguradora ja confirmaram os contratos descritos acima. Variantes AC + APL, Crivo e Vistoria ainda exigem amostras para ampliar as politicas; nao se presume suporte a todo arquivo do Revolution.

Prefira casos de teste sinteticos. Caso use um arquivo real, mantenha-o no local autorizado para dados sensiveis; nao o adicione ao Git. Pode disponibilizar localmente e informar o caminho absoluto, ou anexar o ZIP nesta conversa. Nao renomeie arquivos internos nem converta encoding antes de enviar.

Depois desses contratos, amostras de Crivo, Vistoria, e-mails HTML/CSV e File Merger permitem ampliar o suporte. A estrutura interna de File Merger depende de uma API externa e nao foi comprovada no levantamento.

## Verificacao local

Com a API iniciada, execute `.\scripts\api-smoke-zip.ps1 -WriteFixture`. O teste verifica deteccao por conteudo, bloqueio de log sem politica, exclusao explicita, caminhos novos e CPF coerente entre JSON/XML. O ZIP sintetico fica em `output/fixtures/zip-sintetico-demo.zip` e pode ser importado na GUI; escolha CotacaoRequest na primeira entrada e exclua o log.


## Observacao com linha posicional embutida

RVL-Observacao e sugerido para envelopes reconhecidos, inclusive quando o nome do arquivo termina em XML mas o conteudo e texto. Se houver Conteudo Linha, selecione o layout correspondente na revisao: a linha e substituida pela mesma sanitizacao batch usada nos arquivos do lote. Registro e tamanho sao conferidos; colunas nao sao deslocadas para acomodar arquivos malformados. A secao13 com resto PF/PJ sem contrato de campos permanece bloqueada.

Diagnosticos tecnicos reconhecidos sao preservados. Envelopes permanecem literais; diagnosticos, causas e textos desconhecidos bloqueiam para revisao. Validacoes Java de tamanho com campo pessoal conhecido substituem o valor embutido; documentos invalidos recebem marcador, sem numeros arbitrarios. Para apagar todo o texto, selecione Remover todo o texto original. Veja OBSERVACOES-SANITIZADOR.md para a lista atualizada de casos tratados/pendentes.

Placa e VIN17 sao substituidos coerentemente entre entradas e mensagens reconhecidas no mesmo ZIP/lote, preservando caracteristicas do risco. Para observacao com registro13, inclua/classifique como BATCH o arquivo original contendo o registro05 da mesma proposta/layout; o tipo PF/PJ original seleciona o contrato. Sem contexto inequivoco, remova integralmente o texto ou exclua a entrada explicitamente; o sanitizador nao infere nem altera PF/PJ.

## Preservacao literal

Fora dos intervalos aprovados, bytes identicos: numeros lexicais (inclusive0.0), ordem, espacos, escapes, encoding/BOM, EOL mistos/final, prologo XML, CDATA e formas vazias. JSON/XML sao validados com parser, mas a saida usa patches no original; nenhuma declaracao XML e inserida pelo ZIP. Comentarios/PI sem politica e folhas mistas alteradas bloqueiam em vez de serem removidos.

O relatorio ZIP inclui edits com file/index, startByte/endByte originais (base0, fim exclusivo), replacementBytes e reason, sem valores. Offsets incluem BOM. A garantia e do conteudo de cada entrada; compactacao/metadados do ZIP podem mudar. preservePaths continua sendo escolha separada para os nomes.

Excecoes avancadas usam preserveFieldPaths, por exemplo ["SA-HDI-Request:Documento.Cliente.NomeCliente"]. Excecoes globais preserveFields sao legado e podem atingir campos homonimos. Ambas sao reportadas e precedem as politicas. Registro90/log de pacote/parcela/taxa tem gramatica comprovada; variantes com perfil/texto livre exigem revisao.

## Proposta SA e registro90 fragmentado

BUSINESS_LOG também aceita o contrato fragmentado revisado: sequência Registro9001..N em JSON / SEQUENCIAL_MSG01..N em MCS, fragmentos intermediários de224 caracteres, nove seções mais terminador vazio. A validação acontece no conteúdo concatenado antes de qualquer folha ser preservada. As oito seções iniciais exigem tuplas numéricas e aridades explícitas; a seção atuarial tem112 chaves tipadas em sanitizer-business-log.json. Chave nova, duplicada, formato desconhecido, sequência incompleta/reordenada ou texto pessoal inesperado bloqueiam o lote. Não há exceção global nem apagamento de fragmentos.

GET /sanitize/catalog publica businessLogContract. Report inclui CLASSIFIED_BUSINESS_LOG_* por subcampo e CLASSIFIED_LOG_FRAGMENT por fragmento. CEP/nascimento mantêm a política de risco existente e são reportados como REVIEWED_RISK_VALUE_PRESERVED: sanitização seletiva não é anonimização total nem garante aceite do parceiro. Os fragmentos originais, inclusive cortes no meio de chaves/valores, permanecem literais.

SA-HDI-PropostaRequest:Documento.NomeArquivo preserva somente o rótulo fixo Cotação On-Line, comprovado em uProposta1589.pas:1111-1118, com SYSTEM_ONLINE_ORIGIN_LABEL. Outros valores não vazios continuam REVIEW; não se libera nome de arquivo arbitrário.

Numero em Cliente dos requests/responses SA HDI e numero do endereco, conforme uProposta1589.pas:504-505: usa DIGITS coerente com PROPOSTA_NUMEROENDERECO. NumeroDocumento permanece referencia do seguro e nao e alterado.

## Contratos de origem e SOAP legado

Retornos AC de proposta aceitam os campos opcionais do DTO Java; Voucher nao nulo continua sujeito a revisao. Parcelas e cartoes SOAP usam politicas de titular, documento, telefone, conta e token. As descricoes de pagamento aceitam Boleto, Cartao de Credito e Debito em Conta (com os acentos do contrato). A [confirmação de proposta HDI](ACHDI-SANITIZER.md) possui variantes específicas de cobrança e plano. Contas Itaú 341 preservam agencia, digito e validade original. O retorno de cotacao XML usa a raiz exata retorno e itens PlanoPagamento; mensagens continuam sujeitas a suas politicas.

XML Windows-1252 sem declaracao de encoding e sem BOM e reconhecido automaticamente somente quando corresponde a um unico contrato SOAP completo. Declaracoes contraditorias, campos desconhecidos e mensagens sem politica continuam sem sanitizacao automatica. O encoding e os bytes fora dos intervalos editados sao preservados. Entradas sem tratamento bloqueiam a exportacao.


Fillers batch: preservacao literal, inclusive bytes NUL. Conteudo diferente de espacos/NUL/zeros e mantido com aviso agregado, sem bloqueio por ser filler. O aviso nao afirma ausencia de dados pessoais no trecho.


## Diagnóstico da inspeção

A resposta de POST /api/sanitize/file/inspect e cada entrada de POST /api/sanitize/zip/inspect podem incluir diagnostic, uma mensagem para o operador. Quando não há aviso, o valor é null. O frontend também funciona com respostas antigas sem esse campo. Para ZIPs bloqueados, a tela exibe até cinco índices e informa quantas entradas adicionais precisam de revisão.

Nos batches com cabeçalho HE reconhecido de HDI ou SA, a análise compara os registros com os layouts do projeto indicado. Nos arquivos iniciados por 01, usa as referências de envio do Santander sem deduzir a seguradora. Quando possível, mostra a quantidade de registros compatíveis e a primeira divergência, com número da linha física, código conhecido e comprimentos em posições. Linhas em branco não contam como registros. Os tamanhos não representam bytes em UTF-8 multibyte.

O diagnóstico não cria candidatos nem autoriza a exportação. O sistema não preenche colunas ausentes, não corta sufixos e não recodifica arquivos. As regras de sanitização podem bloquear o conteúdo depois da inspeção. Não use o caminho original das entradas ou o conteúdo do arquivo em relatórios compartilhados.
