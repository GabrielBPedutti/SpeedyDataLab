# Sanitização dos exports ACHDI e SA

O catálogo adicional `sanitizer-achdi-contracts.json` contém contratos fechados de cotação/proposta JSON, MULTICALCULO, SOAP HDI e retorno SA. Campos desconhecidos e textos não classificados bloqueiam o lote. A identificação depende da estrutura do conteúdo, não do nome do ZIP.

As políticas preservam PF/PJ, proposta, corretor, códigos, coberturas, valores, datas e referências de negócio. Nomes, documentos, contatos, endereço, placa/chassi e conta bancária recebem substituições contextuais. CPF/CNPJ mantêm máscara, padding e dígitos verificadores válidos; PF/PJ original resolve campos mistos, sem alterar o tipo de pessoa. Placa/chassi preservam o padding externo.

Contas Santander (033) usam a regra DVContaBanespa da main Delphi ACHDI. O corpo substituído permanece coerente nas representações do lote. Banco, agência e DV permanecem; o resultado da validação do DV é conservado em cada contexto, inclusive quando a origem já contém divergência. Outros bancos não catalogados bloqueiam, sem gerar dígitos arbitrários.

Mensagens comerciais aceitas provêm de constantes do Java ACHDI main e de gramáticas restritas de negócio. Textos desconhecidos não são apagados automaticamente. `ac2019` e `testador.multitabelas.com.br` são reconhecidos como hosts de transporte e preservados literalmente, conforme autorização do operador. Isso não configura clientes nem realiza conexões de rede; credenciais e parâmetros não catalogados continuam bloqueados.

## Evidências locais — 02/10/2026

Os ZIPs fornecidos de cotação ACHDI (20 entradas), AC_XML HDI (6), ocorrência ACHDI (2) e AC_XML SA (8) passaram por inspeção e duas sanitizações consecutivas, sem exclusões (`partial:false`). A comparação por intervalos de `edits` confirmou igualdade de todos os bytes externos às substituições e dos nomes internos em ambas as passagens. Arquivos reais não foram versionados.

Encoding, BOM, EOL, escapes e representação numérica não são normalizados. Esses testes certificam a transformação local dessas amostras; não certificam aceitação pelos parceiros nem anonimato completo. Demais produtos ainda precisam de amostras e revisão própria.

## Fontes de regras

- Java ACHDI main: depara de cotação/retorno, constantes comerciais e `DeparaParcelas` (estrutura de conta).
- Delphi ACHDI main: `UValidaDadosBancarios.pas`, função `DVContaBanespa`.
- Delphi SA main: mensagens de retorno de `uPropostaGeral.pas`.
- Os caminhos e ações por campo estão no catálogo adicional; a lista de constantes comerciais está em `sanitizer-achdi-message-literals.json`.
