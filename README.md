# Speedy DataLab

Aplicação local para gerar cenários fictícios, inspecionar e sanitizar arquivos do AutoCompara e editar massas de teste. A geração e a validação estática funcionam sem consultar os bancos dos produtos ou enviar propostas.

## Iniciar

Use JDK 17 ou superior, Maven, Node.js e npm. No PowerShell, a partir da raiz do repositório, execute os comandos abaixo.

```powershell
npm ci --prefix frontend
npm run build --prefix frontend
.\mvnw.cmd package
.\scripts\start.ps1
```

Abra [a interface local](http://127.0.0.1:8096). Repita o build do frontend após alterar a interface. Pare a instância ativa antes de substituir o JAR. Mantenha as configurações pessoais e as massas reais fora do Git.

Consulte o [guia de arquitetura](docs/ARCHITECTURE.md), os [contratos da API](docs/API.md) e as [orientações de desenvolvimento](AGENTS.md).

## CLI

```powershell
java -jar target/speedy-datalab-0.1.0.jar catalog
java -jar target/speedy-datalab-0.1.0.jar generate examples/sa-rcf.json
java -jar target/speedy-datalab-0.1.0.jar fuzz examples/fuzz-sa.json
java -jar target/speedy-datalab-0.1.0.jar replay IDENTIFICADOR
java -jar target/speedy-datalab-0.1.0.jar validate output/bundles/IDENTIFICADOR/manifest.json
java -jar target/speedy-datalab-0.1.0.jar reduce IDENTIFICADOR
```

Os pacotes em `output/bundles` preservam manifesto, valores resolvidos, arquivos originais em `base`, arquivos finais em `payloads`, hashes e validação. Mesma especificação, seed, data e catálogo produzem os mesmos arquivos. Uma atualização dos contratos pode alterar o resultado; o manifesto registra o hash do catálogo.

## Operação

Escolha o produto e monte uma sequência ordenada de ocorrências. Emissão → endosso → endosso → renovação → endosso → renovação → cancelamento, por exemplo. Cada ocorrência tem sua própria aba, canal, perfil, opções, campos do contrato e mutações; é possível adicionar, duplicar, remover e reordenar. As opções disponíveis vêm do catálogo do produto. Zurich oferece somente movimentos Java.

A emissão separa proposta XML/batch/JSON (Passo 01) e apólice/primeiro DOC (Passo 02, nos produtos com continuidade). A renovação cria uma nova apólice com referência completa à anterior; movimentos subsequentes herdam seu estado. Identificadores automáticos usam a seed e o ID estável da ocorrência. É possível selecionar outra ocorrência anterior como origem ou informar uma apólice existente no formato `04.001.904.123456`. Ordenação inválida e pré-condições ausentes são apontadas.

Nome, CPF/CNPJ com dígitos verificadores e dados auxiliares são automáticos. Controles de negócio ficam agrupados por finalidade; **Todos os campos do contrato** permite localizar e personalizar campos com tipo, tamanho, domínio e referência ao código. Campos de parcelas/coberturas aceitam índice específico ou todas as ocorrências. Valores incompatíveis e índices sem registros correspondentes são rejeitados antes das mutações. Personalizações de identificadores são propagadas quando correspondem à identidade da entidade; valores conflitantes são rejeitados.

API/CLI aceitam `ScenarioSpec.journey`, uma lista ordenada de `{id, movement, channel, profile, referenceStep, options, overrides, mutations}`. `referenceStep` aponta para um ID anterior; ausente, herda o estado vigente. As chaves de override são fornecidas por `GET /api/generation/fields?product=SA&movement=EMISSAO&channel=XML`: `request.PropostaRequest.Campo`, `request.PropostaCoberturaRequest.*.Campo` (ou índice iniciado em 1), `batch.VOLTA.CT.campo` (opcional `[1]`) e extensões `xml.Campo`. O contrato anterior com `movements` continua disponível para pacotes e clientes existentes.

Mutações estruturais e de bytes preservam a base. Alterações em campos JSON são aplicadas antes das corrupções de bytes, sem reserialização posterior. Campanhas estáticas usam limites, cancelamento e agrupamento por códigos de validação. Redução remove mutações mantendo a falha estática.

## Escopo e validação

O [inventário](docs/INVENTARIO.md) foi extraído das referências `main` locais, sem trocar branches ou modificar os oito projetos. As fontes, campos, políticas de preenchimento, domínios e layouts ficam em `src/main/resources/catalog`. Execute `python scripts/inventory.py` para atualizar.

SA oferece envelopes XML/SOAP e arquivos batch; AutoCompara oferece JSON e continuidade batch onde há layout. Zurich termina no Java. A GUI e a CLI usam o mesmo motor.

**A validação atual é estática.** Ela verifica regras de campos inventariadas, estrutura, encoding, datas e totais; não certifica todas as condições de negócio, cadastros necessários, persistência ou vínculos produzidos pelos sistemas reais. Os cenários de endosso, renovação e retornos precisam dessa certificação antes de serem considerados operacionalmente válidos. O XML tem validação de estrutura, sem um XSD completo certificado.

O executor é uma interface opcional para runners externos e fica desabilitado por padrão. Nesta etapa nenhum runner SA ou restauração automática está configurado. Resultados de fuzzing estático não indicam crash, timeout ou persistência parcial do sistema real.

## API

Consulte a [referência completa da API](docs/API.md) para endpoints, contratos, unidades, exemplos, efeitos locais, erros e limites. As [instruções para agentes](AGENTS.md) orientam integração e desenvolvimento. Com a aplicação iniciada, execute `.\scripts\api-smoke.ps1` para verificar geração, reprodução, validação de caso negativo e sanitização com dados sintéticos.

Metadados locais usam H2 em `data`; artefatos usam `output`. A aplicação escuta somente em localhost.

## Sanitização seletiva

A tela tambem importa **ZIPs de download** com inventario por entrada, escolha de contrato/layout/encoding, sanitizacao conjunta e exportacao com hierarquia. Nomes recebem indices por padrao. Entradas desconhecidas bloqueiam o lote ou podem ser excluidas explicitamente, gerando ZIP parcial sem seus originais. Consulte [suporte ZIP e coleta de amostras](docs/ZIP-SANITIZER.md) e [contratos da API](docs/API.md). Teste sintetico: `.\scripts\api-smoke-zip.ps1 -WriteFixture`.

A aba **Sanitizar** recebe arquivos JSON, XML/SOAP e batch com contrato/layout e encoding explícitos. É possível adicionar formatos diferentes ao mesmo lote. Documentos repetidos recebem a mesma substituição entre arquivos, incluindo CPF com padding e máscara; CPF/CNPJ recebem dígitos verificadores. Cartões recebem verificação Luhn. Nomes, contatos, endereços auxiliares, contas e tokens de cartão têm políticas de substituição; valores financeiros, coberturas, vigências e referências são preservados. Campos de localização e risco mantidos são sinalizados para revisão.

As classificações são regras iniciais por nomes dos campos inventariados, ainda sem certificação por produto. Não se deve interpretar todos os campos preservados como comprovadamente públicos ou necessários. Campos desconhecidos, atributos XML sem política, registros de tamanho divergente e encodings inválidos interrompem a operação. Anotações XML sem política podem bloquear a operação. Campos de preenchimento podem conter dados e permanecer no resultado. Revise os avisos. O processamento preserva o encoding, os terminadores e os comprimentos dos registros batch. Em JSON e XML, as edições são pontuais.

Os originais, nomes dos arquivos enviados e tabelas de correspondência não são persistidos pela ferramenta nem incluídos no histórico. O resultado fica em memória até ser baixado. O relatório contém somente número do arquivo, campo, ação e motivo. As substituições usam uma chave aleatória efêmera por lote; lotes separados produzem valores diferentes. Não há seed pública nem mapa reversível exportado.

Campos a preservar explicitamente podem ser indicados na GUI ou em `preserveFields`; essas exceções aparecem no relatório. A preservação de CEP, nascimento, placa, chassi e vínculos pode permitir reidentificação: **sanitização seletiva não garante anonimato**. Revise os resultados antes de compartilhar e valide as regras de negócio no ambiente apropriado.

API: `GET /api/sanitize/catalog` e `POST /api/sanitize`. Exemplo de corpo:

CPF/CNPJ não recebem sequências arbitrárias: o resultado é validado quanto à estrutura e dígitos verificadores. Máscaras, zeros de padding e relações entre filiais são mantidos. CNPJ alfanumérico segue o [manual da Receita Federal](https://www.gov.br/receitafederal/pt-br/centrais-de-conteudo/publicacoes/documentos-tecnicos/cnpj/manual-dv-cnpj.pdf). Valores vazios e placeholders de zeros permanecem ausentes; exceções de preservação explícita ficam fora da substituição. Validade estrutural não comprova inscrição cadastral, titularidade ou aceite de um parceiro.

Tipos ambíguos podem ser definidos em `documentTypes`, por exemplo `{"NumeroCPFCGC10":"CPF"}`, também disponível na GUI avançada. Um tipo incompatível com um campo explicitamente CPF/CNPJ é rejeitado. Documento sem tipo/estrutura reconhecível interrompe o lote.

```json
{
  "files": [{"format":"JSON", "contract":"CotacaoRequest", "encoding":"UTF-8", "contentBase64":"..."}],
  "preserveFields": []
}
```

Para batch, use `format: "BATCH"` e `layout`, por exemplo `SA-TProcesso`. Para XML, use `format: "XML"`; o motor aceita folhas reconhecidas do contrato e o `xmlEntrada` escapado do SOAP. Limite por lote: 50 arquivos e 16 MB.

CLI: `java -jar target/speedy-datalab-0.1.0.jar sanitize request.json diretorio-saida`. O JSON de entrada contém dados pessoais em base64, que não é criptografia; mantenha-o no destino local apropriado. O comando grava somente arquivos sanitizados e relatório no diretório de saída e não sobrescreve arquivos existentes.


## Regras de sanitização por projeto

[Como configurar campos sensíveis sem recompilar](docs/SENSITIVE-RULES.md)
