# Inventario de observacoes para o sanitizador

Levantamento somente leitura dos fontes locais em 2026-10-02. Nao houve execucao dos sistemas nem consulta de dados de clientes. A politica RVL-Observacao foi implementada depois do levantamento, com regressao sintetica. Confirmado significa que existe um caminho no codigo ate o campo exportado; nao significa que foi observada uma ocorrencia real. A lista serve para decidir o tratamento de cada caso.

Numeros de proposta/corretor sao referencias de negocio preservaveis, conforme decisao do operador. Mencionar o nome de um campo pessoal (por exemplo, CPF nao informado) nao implica exposicao do seu valor.

## Fronteira verificada no Revolution

`Site/Modulos/Gerenciador_Propostas_Autocompara/download.php`:

- 654-683: consulta `propostas.observacao` no VC e guarda o valor; 711-712: escreve a observacao no ZIP Proposta_XML_Multiplo.
- 438-471: obtem `PropostaService::getXmls` e escreve `AC_observacao.txt` no ZIP AC_XML.
- 503-506: escreve `SPD_SGS_Proposta_Especifica.OBSERVACAO` como `APL_..._OBSERVACAO.xml`. Apesar da extensao, o conteudo e a observacao textual do banco.

`Site/Classes/Services/Autocompara/PropostaService.php`: 6665 consulta propostas; 6703 entrega observacao em xmlsoriginais.

Logs em disco nao fazem parte dessas origens. Os caminhos `_ERRO_FATAL_START` e `_ERRO_FATAL_` com xmlEntrada em uPropostaGeral/SalvarLogDiscoForcado foram excluidos da lista de observacoes do banco.

## Casos confirmados: linha posicional embutida

Produto de referencia: ACSA Delphi, `autocompara-SA-AC-Delphi/MCS/Speedy_SantanderAutoCompara/Speedy_AutoCompara_Conversora_Prop/`.

Mecanismo comum: `UProcessamento.pas:4074` copia `LinhaAtual.ConteudoOriginal` para `PropostaAtual.Observacao` no tratamento de excecao geral do depara. O bloco cobre os registros abaixo. `UConversora_MT.pas:1740-1744` prepara UPDATE propostas; 1792-1810 seleciona a observacao da proposta com FalhaProcessamento; 1854 executa. 1867-1877 copia para historico e 1881-1889 tambem atualiza a observacao APL. A DLL inclui ambas as units em `Speedy_AutoCompara_Conversora_Prop.dpr:7,22`.

Formato: `Erro ao ler secao "...". Mensagem: ... Conteudo Linha: "<linha inteira>"`.

| ID | Registro / contexto | Valores pessoais que podem entrar | Fonte do layout / uso |
|---|---|---|---|
| OBS-01 | 08: pagador terceiro | Nome/razao social e CPF/CNPJ | UProcessamento.pas:746-758; depara3254 |
| OBS-02 | 10: segurado | Nome, CPF/CNPJ, endereco, nascimento, telefone | UProcessamento.pas:762-792; uso3384-3394 |
| OBS-03 | 11: identificacao e contato | RG, e-mails, telefones e celular | UProcessamento.pas:796-815; depara3501 |
| OBS-04 | 13: complemento PF/PJ | Dados pessoais adicionais e socio/cotista, conforme variante selecionada | UProcessamento.pas:848-895; depara3568 |
| OBS-05 | 22: vistoria | Nome, endereco e telefone do contato; texto livre da observacao do registro | UProcessamento.pas:1059-1076; depara3817 |
| OBS-06 | 26: condutor | CPF, nascimento e documento de identidade do condutor | UProcessamento.pas:1097-1113; depara3918 |
| OBS-07 | 27: contato | Telefones de contato e municipios; revisar quais campos sao escolhas de risco | UProcessamento.pas:1467-1478; depara3995 |

Outros blocos de leitura tambem usam linha inteira (2539-2542, 3017, 3163). Sua aplicabilidade exata varia com a fase. Nao se deve presumir que todo registro definido no layout seja tratado pelo mesmo case de depara.

O mesmo padrao existe no ACAllianz Delphi (`autocompara-delphi-5177`, UProcessamento.pas:4039) e ACHDI Delphi (`autocompara-delphi-6572`, UProcessamento.pas:4002). Nos respectivos UConversora_MT.pas, a observacao da proposta com falha e atribuida ao parametro em1867. O layout de cada variante deve ser conferido individualmente antes de reutilizar offsets.

Possivel tratamento a decidir: reconhecer o envelope de erro e sanitizar a linha pelo produto/registro/layout; manter diagnostico, codigos e referencias. Linhas curtas, deslocadas ou com layout ambiguo exigem tratamento especifico; nao assumir que os offsets de uma linha valida continuam corretos. A Mensagem do envelope tambem precisa ser revisada, nao apenas Conteudo Linha.

## Casos confirmados: valor original em validacao Java

Mecanismo compartilhado pelos adaptadores de proposta AutoCompara:

1. `bibliotecas-java/spd-helpers/.../helper/ValidacoesCamposHelper.java:30,40-43`: erro de tamanho inclui valorEntrada, nomeCampo e limite. Formato: `O valor <original> enviado no campo <campo> excede a quantidade maxima (<limite>) permitida de caracteres`.
2. `autocompara2-java-shared/.../common/erros/ValidacaoCamposRequest.java:53-61`: acumula essa mensagem antes de devolver o valor truncado.
3. `.../proposta/service/ProcessamentoProposta.java:77-92`: grava o novo processamento antes de lancar a ValidacaoEntradaException com as mensagens acumuladas. A gravacao de propostaRequest em88 precisa ter sucesso para chegar a essa verificacao.
4. `.../common/erros/MontadorExceptionMensagens.java:237`: inclui getMessage na mensagem tecnica; 151-170 grava as mensagens.
5. `.../proposta/db/DbProposta.java:349-354,392-403`: com idProposta, grava msgErro em propostas.observacao e faz commit. Sem idProposta, o destino e propostasRecebidas.msgErro, que nao e a observacao exportada aqui.

Esses pontos tambem existem na arvore `autocompara2-java-shared-spring`. A escolha da dependencia implantada deve ser considerada; a analise nao certifica a versao que esta rodando em HML.

| ID | Categoria | Exemplos de campos conferidos |
|---|---|---|
| OBS-08 | Identificacao/nome | PropostaRequestValidador.java:1105-1114: numeroCPFCGC10 e nomeRazaoSocial10 |
| OBS-09 | Contatos | PropostaRequestValidador.java:1286,2144,2162-2175: e-mails e telefones |
| OBS-10 | Titular/pagador | PropostaRequestValidador.java:2096,2662-2670: nome do pagador, documento/nome do titular do cartao |

Possivel tratamento a decidir: identificar o campo usando o catalogo, substituir o valor embutido e preservar nome do campo, limite e motivo. O valor original pode conter separadores, quebra de linha ou a frase usada como delimitador; nao tratar regex generica como parser infalivel. E preciso decidir se a substituicao deve preservar o tamanho invalido para diagnostico e fuzzing.

## Caminhos confirmados, conteudo pessoal ainda nao comprovado

| ID | Caminho | O que foi confirmado | O que falta |
|---|---|---|---|
| OBS-P01 | SA online: erro do parceiro | uProposta1589.pas:93-129 concatena mensagem/MsgDescricao e gera excecao; uPropostaGeral.pas:2418-2426 passa a observacao ao finalizaPropostaAC; uApoioBasesSantanderAuto.pas:112-156 grava propostas.observacao | Mensagem/contrato que efetivamente inclua valor pessoal. Retorno externo livre, sozinho, nao prova exposicao |
| OBS-P02 | AutoCompara Java: erro do parceiro | ACSA RetornoSantanderDepara.java:53-65 concatena MsgDescricao e lanca RegraNegocioException; fluxo compartilhado grava mensagem tecnica em propostas.observacao | Exemplos ou contrato de mensagens pessoais; conferir separadamente Allianz, HDI e Zurich |
| OBS-P03 | SA batch: erros ADO/conversao | UProcessamentoTipado1589.pas grava e.Message em prop.Mensagem, por exemplo4331; existem destinos de mensagem de processamento distintos | Caso de erro com valor pessoal e cadeia completa ate a observacao VC/APL exportada. Nao classificado como confirmado |
| OBS-P04 | Renovacao AutoCompara | UProcessamento.pas:6419-6422 e6573-6576 monta observacao com linha inteira em PropostasRenovacao | Fechar destino final dessa colecao e distinguir atualizacao no banco, resposta XML e log operacional |

Nao ha comprovação, neste levantamento, de senha/token embutido na observacao exportada. Nao adicionar esses casos por hipotese.

## Mensagens preservaveis / fora do escopo

- Mensagem tecnica da amostra HML: coluna COD_CLIENTE inexistente, passos40/765 e falha de atualizacao. Nao apresenta valores pessoais.
- Status fixos: Proposta Transmitida / Proposta Cancelada.
- Numeros de proposta/corretor e mudanca dessas referencias: preservaveis por decisao do operador.
- CPF/CNPJ nao informado: o nome do campo nao e o documento do cliente.
- XML completo nos logs de emergencia em disco: fora das observacoes exportadas pelos caminhos acima.

## Situacao apos implementacao

| Casos | Situacao | Comportamento atual |
|---|---|---|
| OBS-01/02/03/05/06/07 | Tratados com contrato/layout explicitos | A linha inteira e substituida pelo resultado do mesmo sanitizador batch, com contexto compartilhado no lote. Registro, comprimento e colunas sao conferidos. CPF/CNPJ continuam validos e coerentes. Referencias de proposta/corretor permanecem preservadas |
| OBS-04 | Tratado quando o tipo original esta disponivel | Contratos PF/J conferidos identicos nas conversoras ACSA/Allianz/HDI. O registro05 original da mesma proposta/layout seleciona a variante; nao se infere PF/PJ pelo documento. Sem tipo, tipo invalido/conflitante, cauda desconhecida ou comprimento divergente bloqueiam o lote |
| OBS-08/09/10 | Tratados para tamanho excedido | Nome de campo conhecido e valor embutido recebem a politica do catalogo. Envelope Java e multiplas mensagens de tamanho sao reconhecidos. Documento pessoal invalido/indefinido e removido com marcador, sem numeros arbitrarios. Comprimento original aparece no report; envelope/limite permanecem literais |
| OBS-P01/P02/P03/P04 | Pendente de comprovação/contrato especifico | Texto fora dos envelopes reconhecidos bloqueia para revisao; nao foi liberada preservacao generica de respostas, excecoes ou renovacao |
| Mensagem tecnica da amostra e status fixos reconhecidos | Preservados | Relatorio marca OBSERVATION_TECHNICAL_RECOGNIZED |

O envelope posicional inteiro permanece literal; apenas intervalos pessoais da linha sao alterados. Diagnostico desconhecido bloqueia para revisao. Valores de validacao Java sao substituidos pontualmente, preservando prefixos/acentos/limites/classe. Causas desconhecidas bloqueiam; nao sao apagadas. Nascimento, CEP e municipios seguem as politicas seletivas existentes; nao e garantia de anonimato.

Linhas curtas/longas, registro conflitante, layout ausente e estruturas resto/conteudo bloqueiam o lote sem exportar a linha original. Nao ha deslocamento automatico de colunas. Layouts com o mesmo comprimento nao sao considerados equivalentes. A selecao pertence ao operador.

Interface ZIP sugere RVL-Observacao apenas para mensagens reconhecidas e permite escolher o layout da linha. Texto desconhecido exige escolha manual de politica; RVL-Observacao bloqueia trechos sem contrato. TEXT-Clear remove o conteudo inteiro, inclusive quando RVL-Observacao foi sugerido. Arquivos avulsos suportam TEXT/RVL-Observacao. Campos observacao conhecidos em JSON/XML tambem passam pela politica, usando files[].layout quando houver linha embutida.

Testes sinteticos conferem igualdade da linha da observacao com o batch sanitizado no mesmo lote, documentos validos, referencias/300 colunas preservadas, mensagens Java multiplas, causas livres, remocao de documento invalido e bloqueios. Nao houve execucao dos sistemas de seguros.


## Conferencia das mensagens do parceiro SA (OBS-P01)

Conferidos os responses dos dois ZIPs HML autorizados e os exemplos locais de proposta no Simula API. Nenhum valor original pessoal ou identificador de veiculo foi copiado para este documento.

- A proposta tem cinco mensagens, todas MsgTipo0. A cotacao tem sete mensagens distintas, repetidas em duas entradas do ZIP, tambem MsgTipo0.
- Codigo073, tipo0: critica de duplicidade de documento na mesma vigencia inclui placa/chassi, item e referencia do documento anterior. Identificadores do veiculo estao comprovados no response. NAO foi comprovada sua presenca em propostas.observacao.
- Demais mensagens de proposta: efetivacao sujeita a aprovacao, alteracoes realizadas, sucesso com referencia do documento, falha de decodificacao de placa/chassi sem exibir esses valores. Referencia do documento de seguro nao e CPF/CNPJ.
- Mensagens de cotacao: bonus, ajustes de RCF DM/DP, premio divergente, validade e ajustes de cobertura. Valores/codigos/datas sao dados de negocio; nao ha nome, CPF/CNPJ ou contato nas mensagens conferidas.
- Nos exemplos JSON/XML de proposta lidos do Simula API nao foi encontrado exemplo distinto de MsgDescricao com MsgTipo1. A busca e limitada aos arquivos locais examinados; nao e inventario de todas as respostas possiveis do parceiro.

Condicao conferida: uProposta1589.pas:103-117 concatena apenas MsgDescricao cujo MsgTipo=1 para msgErroTratado; 125-129 gera a excecao. erros[].mensagem segue um caminho separado, 85-96, sem essa classificacao. Assim, nao se deve transferir o caso073 tipo0 do response para a observacao do banco por inferencia.

OBS-P01 permanece pendente de uma amostra real/autorizada de erro tipo1 ou erros[].mensagem contendo valor pessoal. A critica073 foi tratada como response separado (OBS-11), sem afirmar que ela foi gravada em propostas.observacao.

## Veiculos e decisoes implementadas

- OBS-11: critica073/AJP016 com formato comprovado: motivo, item, vigencia e referencia do documento sao mantidos; placa/chassi recebem as mesmas substituicoes dos campos do lote. MsgTipo nao e alterado. MsgDescricao fora da gramatica conhecida bloqueia para revisao, inclusive quando contiver sufixos livres.
- Placa: formatos antigo e Mercosul, com/sem hifen; preserva prefixo de tres letras e formato. Os quatro caracteres de serie sao substituidos, sem colisao entre saidas do lote. Indicadores de veiculo sem placa, UF e demais escolhas de risco permanecem.
- Chassi: VIN17 sem I/O/Q; preserva descritores de fabricante/veiculo, ano e fabrica. Substitui serie de seis digitos e preserva os primeiros11 caracteres completos. Quando posicao9 comporta DV (0-9/X), a nova serie satisfaz esse DV; letras restantes na posicao9 continuam como descritor, sem impor regra norte-americana a todo VIN. Chassis legados fora desse contrato bloqueiam o lote, sem numeros arbitrarios. Isso nao certifica aceite operacional do parceiro.
- Mudancas de numero de proposta/corretor: dois formatos literais do codigo preservados. Texto livre adicional nao e copiado.
- Registro13: recurso sanitizer-record13.json explicita campos, offsets e politicas. RG/serie, telefone, nome e documento do socio sao substituidos; tipo PF/PJ, natureza juridica, CNAE, renda, PPE, profissao e demais escolhas de negocio permanecem. Exige registro05 original em um arquivo BATCH do mesmo lote; funciona independentemente da ordem dos arquivos. Layouts habilitados: santander-emissao-propostas, ACSA-TProcesso, ACAllianz-TProcesso e ACHDI-TProcesso. Nao reutilizar em outros contratos.

Proximo topico sugerido: OBS-P04, observacoes de renovacao AutoCompara. A colecao e preenchida no UProcessamento, mas a unica referencia no UConversora_MT.pas atual esta comentada (3338-3343). Ainda falta comprovar um consumidor operacional ate o campo exportado; nao classificar como vazamento em banco com base em backups de merge.

## Correcao apos auditoria de preservacao literal (2026-10-02)

JSON/XML usam patches locais; o ZIP nao insere declaracao XML. Numeros lexicais, escapes e bytes fora dos intervalos aprovados permanecem iguais. Autenticacao padrao, LocalChamada, Filtro FIPE e as sete mensagens de cotacao conferidas permanecem. Codigo073 altera somente identificadores pessoais do veiculo.

TLogWebServiceObservacao.ToString em santanderauto-delphi-1589/Bibliotecas/UWebServiceHDI.pas:207-211 comprova pacote;;;;;parcela:adicional:taxa. O construtor TLogWebService em123-154 copia CONTEUDO_MSG para Observacao. Essa gramatica financeira e preservada; variantes nao comprovadas bloqueiam. TPerfil em246-262 le a secao7 como codigos pergunta/resposta, mas ainda falta fechar todas as variantes de registro90 antes de amplia-las.

Proxima revisao da sanitizacao: variantes de CONTEUDO_MSG/registro90 com perfil e campos REVIEW (links assinados, PDF, nomes de arquivo/usuario/IP). Nao foram liberados nem apagados; campos nao vazios exigem politica contextual ou preservacao explicita revisada. OBS-P04 continua pendente da comprovacao do consumidor operacional.

Conferencia local apos a correcao: ZIP de cotacao com10 entradas foi processado integralmente, com mensagens, autenticacao e numeros lexicais intactos e igualdade de bytes fora dos patches. ZIP de proposta com5 entradas bloqueia em CONTEUDO_MSG/registro90: alem dos segmentos financeiros, ha um bloco extenso de dados serializados repartido em fragmentos. Ainda nao foi fechado seu contrato completo; nao e seguro aplicar apenas a gramatica financeira ou preservar/apagar tudo. Este e o proximo caso concreto a mapear. Amostras originais e seus valores nao foram versionados.
