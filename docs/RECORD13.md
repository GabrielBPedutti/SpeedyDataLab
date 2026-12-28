# Registro 13: pessoa fisica e juridica

O cadastro inicial da secao 13 no Delphi contem tipo (2), proposta (12) e Resto (300), totalizando 314. Esse cadastro e temporario: o processamento troca a secao pela variante PF ou PJ, conforme o tipo de pessoa do registro 05 da mesma proposta. Resto nao e um campo de negocio e nao e oferecido como override.

Fonte SA: `Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas`, linhas 772–823 (declaracoes), 3818–3828 (selecao e nome social), na referencia main local.

SA PF usa prefixo de telefone 158–162, telefone 163–172 e nome social 176–295. A variante PF antiga dos projetos AC usa prefixo 158–164 e telefone 165–172, sem nome social. PJ usa seu contrato proprio ate a coluna 235. As colunas restantes precisam estar em branco; nao sao apagadas automaticamente.

Reconhecimento, sanitizacao, importacao, geracao e validacao usam as variantes concretas. Arquivos existentes conservam largura, encoding e terminadores; a geracao nova utiliza linhas de 300 colunas. Larguras conhecidas de 175, 235 e 314 continuam aceitas quando a variante e o preenchimento forem compativeis. Tipo original ausente ou contraditorio bloqueia a operacao.

Batch sem BOM/declaracao que nao decodifica como UTF-8 pode ser reconhecido como Windows-1252 somente quando um unico layout corresponde a todas as linhas. Essa escolha nao converte os bytes para UTF-8.

Validacao com a amostra local autorizada: sanitizacao concluida de 25.030 linhas de 300 colunas em Windows-1252. Os 1.619 fillers dos registros 11, 27 e 43 permaneceram literalmente iguais, assim como os bytes fora dos 14.703 intervalos de alteracao. O original permaneceu inalterado. Conteudo desconhecido nos fillers e preservado com aviso; a sanitizacao continua seletiva.
