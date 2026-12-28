# Contratos Java e layouts Delphi no sanitizador

## Java compartilhado — cotacao e proposta

Os DTOs da branch `main` de `autocompara2-java-shared` foram comparados com os campos de `ACHDI-CotacaoRequest` e `AC-PropostaRequest`. Todos os `@JsonProperty` dos dois requests estao representados por campo ou container no catalogo de sanitizacao; isso nao equivale a suportar qualquer valor nesses campos.

- `cotacao/entidades/santander/CotacaoRequest.java:110,178,180`: NomeSocialSegurado e descontos de conta corrente. Nome social usa NAME; valores de desconto permanecem literais.
- `cotacao/entidades/CotacaoRequestValidador.java:440,611,619`: nome social limitado a80 caracteres, callback configuravel de ate300 caracteres e descontos monetario/percentual. A politica do callback preserva apenas URI HTTP/HTTPS com host, caminho simples, sem userinfo, query ou fragmento. Nao realiza conexoes de rede.
- `proposta/entidades/santander/PropostaRequest.java:515,577`: TelefoneContato22 e Long; NomeSocialSegurado10 e texto. O primeiro mantem tipo numerico e quantidade de digitos apos substituicao; o segundo usa NAME. Outros campos pessoais numericos sem essa declaracao continuam rejeitados.
- `proposta/entidades/PropostaRequestValidador.java:988,1797`: agencia e nome social sao campos validados do request. Zeros de padding da agencia sao removidos somente na avaliacao interna do DV033; os bytes do campo permanecem.

Os caminhos Java acima sao relativos a `src/main/java/br/com/speedyofficer/shared`. O contrato estruturado completo tem prioridade sobre a correspondencia antiga somente por campos de primeiro nivel. Contratos estruturados ambiguos continuam ambiguos. A importacao de cenarios usa os aliases CotacaoRequest/PropostaRequest para reconstruir os movimentos, conservando o contrato efetivo no artefato.

## Delphi — retornos de parcelas

`santanderauto-delphi-1589/MCS/Seguradoras/Speedy_Seguradora_1589/MulticalculoDFD/319/DLL_Tradutora_Proposta/UProcessamentoTipado1589.pas:4886` define HE/P2/TR, incluindo SUSEP em11–20. O layout HDI correspondente vem do catalogo migrado do Delphi `autocompara-delphi-6572`. Depois de conferir larguras e registros, o SUSEP resolve os aliases:1589 para SA e6572 para ACHDI. Codigos desconhecidos continuam sem selecao automatica. As massas fornecidas usam6572 nesses retornos.

Um arquivo de proposta com UTF-8 multibyte continua copiado: reconhecer os registros nao prova um contrato de largura em bytes. Nao se remove esse bloqueio nem se converte o arquivo silenciosamente.

## Contas e geracao

O contexto de banco033 continua baseado em DVContaBanespa no Delphi. Agencia com padding e equivalente ao mesmo numero sem padding. Banco diferente de033, mensagens desconhecidas e documentos com estrutura nao reconhecida continuam copiados no modo automatico. O gerador passou a produzir uma conta ficticia com corpo nao zerado e DV coerente com a agencia padrao, permitindo a sanitizacao pelo contrato completo.

## Verificacao das massas — 07/10/2026

Cinco ZIPs da pasta autorizada:158 arquivos externos. Antes:41 processados,35 efetivamente alterados. Depois:51 processados,41 efetivamente alterados;99 copiados e8 vazios. Campos pessoais identificaveis na estrutura dos copiados cairam de33 para27. ZIPs internos permanecem copiados integralmente.

As verificacoes compararam todos os bytes externos aos intervalos declarados, estrutura, nomes e ordem. A execucao pelo navegador nos sete ZIPs usados no trabalho confirmou downloads identicos aos bytes da API e copias literais, sem erros JavaScript. Testes de importacao exercitam os quatro produtos AC; testes sinteticos cobrem campos novos, callback, telefone Long, agencia com padding, escolha de layout e codigo desconhecido. Arquivos reais e seus nomes nao foram versionados.
