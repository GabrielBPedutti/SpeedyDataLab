# Campos sensíveis por projeto

Edite [sensitive-rules.json](../sensitive-rules.json) na raiz do Speedy DataLab. A próxima inspeção ou sanitização lê o arquivo novamente. Um lote usa uma única versão durante o processamento. Salve em UTF-8, de preferência substituindo o arquivo de forma atômica. A API não grava regras nem recebe caminhos de arquivo do cliente.

O arquivo inicial contém uma lista vazia. Isso mantém os tratamentos que já existiam. As regras gerais por nome foram extraídas para [sensitive-defaults.json](../src/main/resources/catalog/sensitive-defaults.json), recurso interno empacotado com a aplicação. Para adicionar um campo sem recompilar, use o arquivo da raiz. Os algoritmos de substituição e as validações de formato continuam no motor Java.

## Exemplo de cadastro

Suponha que a Allianz acrescente uma propriedade textual chamada ApelidoSegurado na cotação. Para ilustrar, este exemplo usa um campo fictício.

~~~json
{
  "version": 1,
  "rules": [
    {
      "project": "ACAllianz",
      "format": "JSON",
      "layout": "CotacaoRequest",
      "field": "ApelidoSegurado",
      "newField": true,
      "action": "NAME"
    }
  ]
}
~~~

1. Adicione o objeto à lista rules, mantendo as demais regras. Use os nomes exatos, inclusive maiúsculas e minúsculas.
2. Consulte GET /api/sanitize/catalog e confira sensitiveRules. O arquivo inválido bloqueia a operação. A posição informada no erro começa em 1.
3. Teste com um arquivo fictício contendo apenas o campo novo e um nome fictício. Em contratos compartilhados, selecione o projeto no envio individual ou por entrada de ZIP.
4. Confira o campo substituído no relatório e as informações preservadas. Se o campo já existir no contrato, omita newField.
5. Para desfazer, retire a regra e valide o catálogo novamente. Um campo novo sem regra volta a ser desconhecido e bloqueia o processamento.

Há um [exemplo completo](../examples/sensitive-rules.example.json) com regras de cotação, batch HDI e retorno XML do SA. Não o ative integralmente sem revisar. O CEP pode alterar a tarifa ou a aceitação. DIGITS preserva o formato numérico e não garante um CEP cadastrado.

## Escopo

| Formato | Como identificar o campo |
|---|---|
| JSON compartilhado | Use o nome do contrato, como CotacaoRequest, e o nome exato do atributo. Para itens de ListaParcelas e ListaCoberturas use PropostaParcelaRequest e PropostaCoberturaRequest. |
| Exportação JSON ou XML | Use o id do perfil de exportação e o caminho exato de fields, incluindo a raiz XML e [] nas coleções. Exemplo SA-RetornoProposta e Retorno.Voucher. |
| XML legado SA | Use project SA, layout SOAP-SA e o nome de xmlFields. O fluxo genérico usa a folha do XML. Em um perfil de exportação use o caminho do perfil. |
| BATCH | Use o identificador completo do layout, record de dois caracteres, field exato e start com início em 1. As posições diferenciam campos homônimos. |

Os IDs dos projetos são SA, ACSA, ACHDI, ACAllianz e ACZurich. SA e ACSA são independentes. O escopo AC representa o contrato compartilhado. Nos contratos JSON genéricos, uma regra AC se aplica a todos os projetos AutoCompara. Para regras de uma seguradora use o ID específico. Quando o campo tiver uma regra específica e nenhum projeto for informado, o processamento é bloqueado. Um projeto diferente continua sujeito às próprias regras e às compartilhadas.

Nos layouts próprios o projeto precisa coincidir com o prefixo. Os layouts legados hdi-...-1589 e Speedy-Multicalculo pertencem a SA. O batch santander-emissao-propostas e os perfis AC- usam AC. A regra de um layout não migra automaticamente para outra versão.

## Tratamentos e limites

- NAME gera nomes comuns com Teste quando houver espaço. EMAIL usa domínios reservados de teste. Quando o nome e a parte anterior ao @ coincidem após normalização, o gerador usa a mesma base fictícia no lote.
- ADDRESS gera textos legíveis para logradouro, bairro, complemento e cidade. Não há validação geográfica de CEP, município e UF.
- Em JSON e XML, o comprimento do texto substituído pode mudar. Nos arquivos posicionais, as colunas e os comprimentos dos registros são preservados. PHONE usa o tratamento de telefone. DIGITS troca dígitos, preservando a formatação aceita.
- DOCUMENT trata CPF/CNPJ conforme os critérios existentes. PLATE e VIN tratam placa e chassi. REVIEW bloqueia o campo preenchido até revisão.
- Campos vazios, nulos ou com marcadores de zeros podem permanecer. Um tratamento incompatível pode bloquear o arquivo. Verifique também os vínculos entre registros.
- Uma regra adicional não pode solicitar PRESERVE, substituir uma proteção por outra mais fraca ou permitir uma exceção manual conflitante. Regras duplicadas, formatos, ações e posições inválidas bloqueiam a operação.
- newField só admite uma propriedade textual simples em um contrato JSON de inventário. Objetos, coleções novas, exportações de estrutura rígida, XML e mudanças físicas de batch exigem revisão do contrato. Um batch com posições deslocadas exige novo layout.
- O arquivo é obrigatório, tem limite de 1 MiB e usa a versão 1. Inicie a aplicação na raiz do projeto ou passe -Dspeedy.sensitiveRules=C:/caminho/sensitive-rules.json antes de -jar. O pacote beta inclui o arquivo ao lado do inicializador.
- A sanitização é seletiva. Dados operacionais e trechos ainda sem mapeamento podem permitir identificação. A validação local não certifica a aceitação pelo parceiro.
