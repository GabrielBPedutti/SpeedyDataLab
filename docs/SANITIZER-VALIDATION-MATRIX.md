# Matriz de validação do sanitizador por produto

Atualizada em 2026-10-02. Amostras locais fornecidas pelo operador; nenhum conteúdo, nome interno de arquivo ou dado original é versionado. Os testes chamam somente a API local do sanitizador, sem enviar propostas, executar runners ou modificar bancos dos produtos.

| Produto | Amostra | Entradas | Primeira passagem | Segunda passagem | Nome do download |
|---|---|---:|---|---|---|
| SantanderAuto | Cotação | 10 | Passou | Passou | Sufixo _sanitizado conferido |
| SantanderAuto | Proposta/ocorrência | 5 | Passou | Passou | Sufixo _sanitizado conferido |
| ACHDI | Cotação | 20 | Bloqueada por contrato JSON ausente | Não executada | Regra genérica preservada; download não produzido |
| ACHDI | Proposta AC/APL | 6 | Bloqueada por contrato JSON ausente | Não executada | Regra genérica preservada; download não produzido |
| ACHDI | Ocorrência | 2 | Bloqueada por texto sem política | Não executada | Regra genérica preservada; download não produzido |
| ACSA | Não fornecida | — | Pendente | Pendente | Pendente |
| ACAllianz | Não fornecida | — | Pendente | Pendente | Pendente |
| ACZurich | Não fornecida | — | Pendente | Pendente | Pendente |

As duas primeiras amostras são SantanderAuto, conforme identificação do operador. Elas não certificam AutoCompara/HDI.

## Lacunas ACHDI observadas

- JSON de cotação Java: pedido, resposta e oferta/mensagem/url não possuem contrato reconhecido.
- JSON de proposta Java: pedido posicional convertido em objeto e resposta não possuem contrato reconhecido.
- SOAP CalcularCotacaoSantander e sua resposta: envelope com dsEntrada/dsSaida; precisa política contextual, inclusive autenticação.
- SOAP ConfPropostaSantander e sua resposta: mesma necessidade de contrato por operação.
- SOAP BuscaModeloSantanderResponse: resposta ainda não reconhecida; o request usa contrato existente.
- MULTICALCULO: variantes de cotação, proposta e ocorrência têm conjuntos de campos diferentes do contrato SantanderAuto atual.
- Textos auxiliares nas amostras de proposta/ocorrência: exigem classificação confirmada na origem; não devem ser apagados ou preservados indiscriminadamente.

Operações de cálculo/proposta confirmadas na main de autocompara2-java-6572, nos pacotes shared/hdi/http/soap/wsdl/calculo e proposta. A listagem de caminhos de campos das amostras fica somente em output/achdi-shapes.jsonl, ignorado pelo Git, sem valores dos campos.

Bloqueio de um contrato na primeira passagem não certifica as demais entradas: é preciso implementar e verificar todos os contratos antes de considerar a amostra suportada. A segunda passagem e a comparação literal continuam pendentes para os três ZIPs ACHDI.
