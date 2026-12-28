# Campos de negocio

Revisao de 2026-10-07. Os DTOs compartilhados de entrada possuem 75 propriedades de cotacao e 277 de proposta. Todos constam no inventario; ListaParcelas e ListaCoberturas usam seus contratos de itens. A apresentacao foi conferida nos 78 contextos de produto, movimento e canal do catalogo.

## Correcoes

- Campos primitivos de negocio seguem os grupos Proposta, Segurado, Veiculo, Condutores, Coberturas, Pagamento e Corretor. Nao ha lista restritiva de nomes por grupo.
- Cotacao oferece comissao e limites de danos materiais/corporais. Carro reserva, dias, vidros, assistencia, danos morais, APP, bonus e seguro novo/anterior aparecem nos grupos correspondentes.
- Campos exclusivos do XML, como pacote/categoria do registro28, renda mensal e identificadores de cotacao/pedido, aparecem na proposta e sao preenchidos quando presentes na massa carregada.
- Overrides XML que correspondem a nomes do DTO substituem o alias; nao acrescentam uma segunda tag.
- A importacao de cotacao reconhece tipo/documento do segurado, comissao e limites. As edicoes dos controles principais usam intervalos literais, preservando encoding, BOM, EOL e os demais bytes.
- FOPA permanece um campo operacional independente. A base sintetica nao copia o CPF do segurado para CnpjFopa/CnpjFopa27.

Campos de autenticacao, transporte, mensagens de resposta e controle de registros continuam fora do formulario de negocio. Valores ja representados nos controles principais e aliases duplicados nao aparecem novamente. Os contratos completos permanecem acessiveis pela API. Campos avancados carregados sem mapeamento literal de edicao continuam somente para leitura.

## Escalas

| Campo | Valor humano | Valor do arquivo | Fonte |
|---|---|---|---|
| CotacaoRequest.PercentualComissao | 20% | 2000 | CotacaoRequestValidador423-425; DIVISOR_PORCENTAGEM_SANTANDER=100 |
| DescontoContaCorrentePercentual | 5% | 500 | CotacaoRequestValidador620-621 |
| DescontoContaCorrentePremio | R$123,45 | 12345 | CotacaoRequestValidador625-626 |
| DanosMorais, APP e demais valores monetarios Long da cotacao | R$1234,56 | 123456 | CotacaoRequestValidador495-600 |
| percentualComissaoCalculoPremio06 e comissoes do registro28 XML | 20% | 2000000000 | uPropostaGeral727 e1404-1422; formataValor(...,8) |
| valorRenda13 XML | R$1234,56 | 123456 | uPropostaGeral1117; formataValor(...,2) |

PercentualFipe e codigos usam os valores do contrato, sem escala presumida. Dominios dos seletores vem de generation/fields.

## Corretor no JSON de cotacao da seguradora

O JSON de entrada CotacaoRequest e o JSON enviado a seguradora sao contratos distintos. O construtor ativo de uCalculo1589.pas, em autocompara-delphi-6572/MCS/Speedy_SantanderAutoXE7/WsSpeedy_AutoProp/Seguradora_1589, cria Documento.Corretor com CodCorretorSusep vindo da configuracao e tpCorretor=C (679-681). As alternativas de SUSEP vindo de DADOSCORRETOR estao comentadas. Os exemplos estaticos com CorretorPrincipal/PercParticipacao nao sao o construtor ativo.

Por isso nao foram inventadas propriedades de co-corretor no CotacaoRequest compartilhado. A proposta SA conserva os campos reais do registro28. Esta revisao nao executa os conversores nem envia cotacoes aos parceiros.
