# Arquitetura do Speedy DataLab

O backend usa um módulo Maven. A classe `br.com.speedyofficer.datalab.Application` inicializa a aplicação. Os controladores em `server` e os comandos em `cli` são pontos de entrada. A lógica é organizada por funcionalidade. Consulte [API.md](API.md) para os contratos HTTP e [SENSITIVE-RULES.md](SENSITIVE-RULES.md) para as políticas externas.

## Como localizar uma alteração

| Necessidade | Comece por | Teste de referência |
| --- | --- | --- |
| Identificar arquivos e ZIPs | `FileSanitization`, `ZipSanitizer`, `MassaImporter` | `FileSanitizationTest`, `ZipSanitizerTest` |
| Ajustar o tratamento de um campo conhecido | `SensitiveRules`, `FieldPolicies`, `BuiltinPolicies` | `SensitiveRulesTest`, `TextShapeTest` |
| Conferir largura e posição de um registro | `PositionalVariants`, `Record13Layouts`, `BatchDiagnostic` | `BatchDiagnosticTest`, `HdiBatchRegressionTest` |
| Analisar um arquivo e mostrar seus dados | `WorkspaceReader`, `WorkspaceAnalyzer` | `MassaWorkspaceTest` |
| Exportar alterações em uma massa | `WorkspaceExporter`, `WorkspaceEditor` | `MassaLoadParityTest`, `WorkspaceSourceCoverageTest` |
| Associar propostas, pedidos, retornos e movimentos | `ScenarioNames`, `ScenarioPayloadParser`, `ScenarioAssembler` | `ScenarioImportTest` |
| Gerar um cenário ou editar artefatos importados | `Generator`, `ImportedArtifacts`, `ImportedArtifactEditor` | `GeneratorTest`, `JourneyGeneratorTest`, `ImportedArtifactsTest` |
| Alterar a API e mensagens de erro | `server/*Controller`, `ApiExceptionHandler` | `ApiSurfaceTest`, `ApiMvcTest` |

## Sanitização

`Sanitizer` mantém os contratos públicos e coordena o lote. A preparação valida exceções de preservação e reúne relações de documentos, tipos de pessoa e contas antes de trocar valores. Um único `SanitizationContext` contém as correspondências do lote. Cada chamada cria um novo contexto. Ao começar outro arquivo, a operação reinicia as edições e permissões específicas daquele conteúdo.

- `JsonSanitizer` e `XmlSanitizer` percorrem os campos. `XmlPayloadReader` concentra os cuidados de leitura XML. `LiteralPatcher` aplica edições pontuais.
- `BatchSanitizer` usa o layout e as variantes confirmadas. Preserve a largura em bytes, o encoding, os espaços e as quebras de linha. Não tente compensar divergências convertendo o arquivo.
- `ExportSanitizer` aplica perfis de exportação JSON/XML e verifica os logs estruturados. `ObservationSanitizer` trata mensagens reconhecidas e encaminha linhas posicionais embutidas ao mesmo processador batch.
- `FieldPolicies` classifica nomes e delega às políticas internas. Mantenha as regras externas independentes da fachada. A política de revisão continua bloqueando a exportação quando falta um tratamento seguro.

## Edição da massa

`MassaWorkspace` mantém os registros públicos da interface e delega a carga, a resolução de contexto e a exportação. `WorkspaceLoader` prepara a entrada. `WorkspaceReader` interpreta os arquivos e `WorkspaceAnalyzer` agrupa os dados nas operações. `WorkspaceData` reúne estruturas internas e `WorkspaceFields` trata os campos. `WorkspaceExporter` coordena a saída e `WorkspaceEditor` valida e aplica edições. `WorkspaceContent` contém operações compartilhadas sobre os conteúdos.

Preserve os DTOs aninhados de `MassaWorkspace`, usados por essas classes e pelo controlador. Os tipos públicos são parte do contrato de integração. Uma ferramenta que agrupe classes internas com a externa pode mostrar referências de volta à fachada por causa desses tipos.

## Importação e geração

`ScenarioImport` coordena a importação. `PayloadSource` transporta metadados da origem. `ScenarioNames` interpreta marcadores de passo e nomes conhecidos. `ScenarioPayloadParser` extrai itens e `ScenarioAssembler` associa pedidos e retornos em uma jornada ordenada. `ScenarioErrors` padroniza recusas de importação.

`Generator` seleciona o fluxo conforme a presença de originais importados e movimentos declarados.

1. `ImportedArtifacts` valida o cenário e coordena a reconstrução. `ImportedArtifactEditor` altera os intervalos permitidos e `ImportedValues` lê os metadados.
2. `JourneyGenerator` processa as ocorrências da jornada e seus vínculos.
3. `LegacyScenarioGenerator` atende cenários sem jornada explícita.

`BasePayloads` monta identidades, campos JSON e SOAP. `BatchPayloadWriter` escreve registros posicionais. `PayloadConventions` compartilha as convenções de layout. `ArtifactWriter` serializa artefatos e aplica mutações de geração. O catálogo e a leitura do registro 13 compartilham o mesmo mapeador em `CatalogJson`.

## Interface

Em `frontend/src`, `main.jsx` controla as abas, as requisições e o estado compartilhado. `Resultados.jsx` apresenta a campanha, a prévia das etapas e os detalhes da validação. `JourneyBuilder.jsx` edita as ocorrências, a origem da apólice, as opções de proposta e as mutações. As regras de vínculo e de ordenação ficam em `journey.js`.

`ScenarioLoad.jsx` inspeciona a entrada antes da carga. `MassaWorkspace.jsx` agrupa os campos para edição. A carga de cenário e a sanitização de ZIP compartilham o diagnóstico de `hdiReferences.js` e a revisão de `ReferenceReview.jsx`. Mantenha os identificadores das entradas mesmo quando o usuário seleciona apenas parte do lote.

Os nomes locais podem ser traduzidos sem alterar as chaves dos objetos da API. Os módulos de apoio mantêm os nomes de exportação usados pelos consumidores existentes.

## Como validar

Execute na raiz do projeto com JDK 17+, Maven, Python 3 e Node. Se houver uma aplicação usando o JAR de target, prefira uma cópia isolada para o build limpo ou encerre a instância antes de substituir o pacote.

```powershell
.\mvnw.cmd clean test
python -B scripts/check_architecture.py
$tests = Get-ChildItem frontend/src/*.test.js -File | Select-Object -ExpandProperty FullName
node --test $tests
```

A verificação usa o jdeps do JDK sobre `target/classes`. Ela confere a correspondência dos arquivos, ciclos entre pacotes e dependências de retorno específicas removidas nas fases R5 e R7. Recompile antes de executá-la. Dependências em tempo de execução ou por reflexão exigem testes próprios.

Em regressões com massas locais, compare os mesmos contratos, decisões por campo, motivos de bloqueio e bytes fora dos intervalos editados. Valores fictícios podem variar. Para comparar gerações determinísticas, fixe produto, seed, data, jornada e opções. Não grave dados pessoais ou payloads em relatórios. Nenhuma destas verificações exige executar uma proposta, acessar credenciais ou consultar bancos.
