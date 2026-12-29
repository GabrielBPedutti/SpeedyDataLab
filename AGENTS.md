# Speedy DataLab — guia para agentes e desenvolvedores

## Escopo e segurança

O projeto é uma aplicação local para geração, inspeção e sanitização de massas do AutoCompara. Consulte [README.md](README.md) para iniciar o projeto e [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) para localizar os componentes antes de editar.

- Use arquivos fictícios nos exemplos e testes. Mantenha massas reais, dados de clientes, arquivos de ambiente, logs e capturas com dados sensíveis fora do repositório. O `.gitignore` não verifica o conteúdo de um arquivo.
- Não procure credenciais ou configurações de conexão, não execute consultas em bancos dos produtos e não altere dados sem autorização explícita para a operação. Não exponha segredos ou valores pessoais em relatórios, testes ou mensagens de erro.
- Preserve as mudanças locais dos demais desenvolvedores. Ao delegar trabalho, informe os mesmos limites de acesso, de edição e de Git aos subagentes.

## Continuidade local (opcional)

- Ao retomar o projeto, leia `docs/CONTEXT.md` e `docs/ROADMAP.md` se existirem. A ausência desses arquivos não bloqueia o trabalho. Não os crie automaticamente nem os inclua em commits ou pacotes.
- Ao concluir uma tarefa, atualize apenas o que mudou. Em `CONTEXT.md`, registre decisões duradouras, restrições e fontes. Separe hipóteses de fatos confirmados.
- Em `ROADMAP.md`, registre o marco verificado, o escopo dos testes e seus resultados, pendências, próxima ação e critérios de aceite. Distinga planos de entregas e resultados históricos de novas execuções.
- Preserve anotações locais. Não copie dados pessoais, payloads, segredos ou configurações. Em tarefas somente de leitura, informe eventuais atualizações necessárias sem editar os arquivos.

## Antes de integrar

- Leia `docs/API.md`: contratos, exemplos, efeitos locais, erros e limites.
- Descubra capacidades em `GET /api/catalog` e campos em `GET /api/generation/fields`. Não invente produtos, códigos, layouts, perfis ou mutações.
- Prefira `ScenarioSpec.journey` para novas integrações. IDs identificam ocorrências, não posições; mantenha-os ao reordenar. Movimentos repetidos são independentes.
- Informe seed e data explicitamente. Guarde spec, catalogHash e bundle; uma atualização de catálogo pode alterar o replay.
- Omita dados auxiliares para geração automática. Use `options` para escolhas do cenário e `overrides` com chaves do catálogo. Dados incoerentes são erros; negativos intencionais usam `mutations`.
- Preserve bytes de `contentBase64` ao salvar artefatos. Não reserialize nem normalize encoding/EOL após mutações.
- Consulte `ValidationResult.valid` e `RunResult.status`; HTTP 200 sozinho não representa sucesso funcional. Validação estática não certifica persistência nem aceite dos parceiros.
- Zurich termina no Java. Não adicione nem aguarde DOC/batch/Delphi.
- Não configure runners, restaure backups ou envie propostas sem autorização para esse trabalho. `dryRun` chama um runner externo e não é uma barreira técnica contra efeitos externos.
- Sanitização é seletiva, não garantia de anonimato. Não registre originais/base64 em logs nem versione arquivos reais; confira `report` e `warnings`. Repetições são coerentes dentro de um lote, não entre requisições.
- ZIP: use `/api/sanitize/zip/inspect` antes de `/api/sanitize/zip`. Revise cada entrada; contratos/layouts ambiguos e encoding desconhecido exigem selecao. Nao copie logs/responses/HTML/CSV/PDF sem politica: exclua explicitamente, mantendo `partial:true`, ou solicite amostra/contrato. Nomes originais do inventario podem identificar pessoas; nao os inclua em relatorios compartilhados. Veja `docs/ZIP-SANITIZER.md`.

## Desenvolver e verificar

Use JDK 17+, Maven, Node.js, npm e Python 3. Execute os comandos na raiz conforme a tarefa.

```powershell
# Na primeira instalação ou após mudanças no lockfile
npm ci --prefix frontend
npm run build --prefix frontend
$tests = Get-ChildItem frontend/src/*.test.js -File | Select-Object -ExpandProperty FullName
node --test $tests
.\mvnw.cmd test
.\mvnw.cmd package
.\scripts\start.ps1
# Com a API local já iniciada:
.\scripts\api-smoke.ps1
.\scripts\api-smoke-literal.ps1
```

Não rode duas instâncias contra o mesmo H2. No Windows, pare a instância antes de substituir o JAR aberto. `start.ps1` configura o diretório de sockets utilizado pelo runtime local.

## Organização Java

Mantenha um único módulo Maven e a raiz `br.com.speedyofficer.datalab`. `Application` permanece na raiz para a descoberta dos componentes Spring. Organize cada classe pela funcionalidade que ela atende.

| Pacote | Responsabilidade |
| --- | --- |
| `server` | Rotas HTTP, entrada e resposta da API, tratamento de erros |
| `cli` | Comandos locais e formatos de saída |
| `model` | Contratos compartilhados de cenário e tipos de `Model` |
| `catalog` | Contratos, layouts posicionais, variantes, seleção e diagnóstico |
| `identity` | Dados fictícios, documentos, contas, veículos e formatos |
| `payload` | Leitura de envelopes, edição literal e campos compartilhados |
| `sanitization` | Coordenação do lote, substituições e políticas de anonimização |
| `files` | Inspeção e processamento de arquivo avulso ou ZIP |
| `scenario` | Importação e interpretação de cenários e movimentos |
| `workspace` | Agrupamento, edição, contexto e exportação da massa |
| `generation` | Gerador, jornadas, artefatos importados e mutações |
| `validation` | Verificação de cenários e artefatos |
| `storage` | Armazenamento e exportação de pacotes gerados |
| `execution` | Campanhas e coordenação dos executores existentes |

### Responsabilidades internas

Consulte [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) para o mapa de classes, fluxos e testes. Preserve as fachadas e seus contratos públicos.

- Em `sanitization`, mantenha o processamento por formato separado de `Sanitizer`. Crie um `SanitizationContext` por lote. Use `FieldPolicies` para classificação compartilhada.
- Em `workspace`, separe leitura, análise e edição. Preserve os DTOs de `MassaWorkspace` e reutilize a análise na carga e na exportação.
- Em `scenario`, identifique os passos em `ScenarioNames` e monte os vínculos em `ScenarioAssembler`. Em `generation`, deixe a escolha do fluxo em `Generator` e a escrita posicional em `BatchPayloadWriter`.

### Convenções para novas alterações

- Aplique o padrão de legibilidade da Speedy ao código mantido pela equipe, incluindo frontend, backend, testes e scripts. Dê nomes descritivos em português a funções, variáveis e parâmetros. Prefira verbos para ações e nomes que indiquem o papel de cada dado. Use prefixos convencionais como `is`, `has`, `get` e `set` quando ajudarem a leitura (por exemplo, `isValido` em vez de `ehValido`).
- Evite nomes de uma ou duas letras, salvo convenções claras como `id` ou índices de laços simples. Preserve nomes exigidos por bibliotecas, contratos públicos, campos serializados, nomes de parâmetros externos e siglas do domínio.
- Separe grupos de instruções relacionados por uma linha em branco. Quebre expressões longas em pontos naturais e extraia uma função quando o nome puder explicar uma regra complexa. Mantenha expressões curtas juntas. Comente em português decisões pouco óbvias, restrições de integração e casos especiais, sem repetir a instrução.

- Distribua os endpoints sob /api entre CatalogController, ImportController, WorkspaceController, SanitizationController, GenerationController, BundleController, CampaignController e ExecutionController. Centralize erros HTTP em ApiExceptionHandler e mantenha o acesso ao histórico em storage.ExecutionHistory.
- Ao alterar rotas ou respostas de erro, atualize docs/API.md, ApiSurfaceTest e ApiMvcTest. Use dados fictícios e colaboradores simulados nos testes HTTP.
- Mantenha as regras compartilhadas pela API e pela CLI nos pacotes funcionais. Preserve as rotas, os formatos de entrada e saída, os contratos serializados e os caminhos absolutos dos recursos em `/catalog`.
- Evite ciclos entre pacotes, referências dos serviços a `server` ou `cli` e pacotes genéricos de utilitários. Dê visibilidade pública somente aos contratos que atravessam pacotes. Mantenha detalhes internos com acesso de pacote ou privado.
- Use quatro espaços, chaves de abertura na mesma linha e blocos com chaves em condicionais e laços. Separe métodos por uma linha em branco e instruções em linhas próprias. Prefira linhas de até 120 caracteres, preservando literais, exemplos e documentos posicionais.
- Mantenha os projetos SA, AC-SA, HDI, Allianz e Zurich distintos. Prefira políticas externas para campos existentes. Valide novas variantes de layout antes de alterar posições. Preserve a consistência de substituições dentro de um lote e o isolamento entre requisições.
- Espelhe o pacote em `src/test/java`. Reutilize dados fictícios e auxiliares de teste em `support`. Evite ampliar a API de produção apenas para permitir testes. A GUI de jornadas permanece em `frontend/src/JourneyBuilder.jsx`.

### Validação de refatorações

- Após compilar, execute `python -B scripts/check_architecture.py` com o JDK no PATH. A verificação lê as classes em `target/classes` e sinaliza ciclos entre pacotes, referências às entradas e dependências de retorno proibidas.
- Depois de mover pacotes, faça uma compilação limpa ou use uma cópia isolada sem `target` anterior. Classes antigas podem interferir na descoberta do Spring. Confira também o nome da classe principal e referências qualificadas em ferramentas auxiliares.
- Rode a suíte Java e todos os arquivos `frontend/src/*.test.js`. Compare o conjunto de rotas de `ApiSurfaceTest`, a saída de catálogo em `CliRegressionTest` e os testes de integridade de lote em `HdiBatchRegressionTest`.
- Para mudanças de sanitização, compare os mesmos casos antes e depois em memória. Verifique detecção, bloqueios, campos tratados, coerência das substituições e bytes fora das edições. Use somente metadados agregados nos relatórios. Os valores fictícios podem variar entre execuções.
- O script `scripts/inventory.py` lê as referências locais dos projetos de origem. Informe `--repos-root` para usar o diretório de repositórios da sua máquina. Atualize o inventário apenas quando a tarefa exigir, sem modificar os repositórios consultados. Ao mudar contratos, atualize os exemplos e a documentação correspondente.
- Prefira `preserveFieldPaths` por contrato e caminho a exceções globais em `preserveFields`. Em JSON e XML, preserve os bytes fora dos intervalos de edição, inclusive decimais, escapes, BOM e finais de linha. Respeite os bloqueios de revisão, mensagens e registros sem política. A remoção explícita de texto livre é uma operação distinta.

## Histórico e entrega

- Confira o diff e os arquivos preparados antes de cada commit. Separe alterações coerentes e preserve o trabalho de outras pessoas. Não inclua configurações pessoais ou artefatos gerados.
- Sugira mensagens em português, iniciadas por verbo no gerúndio, como “Corrigindo vínculo da apólice na renovação”. Evite prefixos automáticos e números de tarefas inventados. Reserve “Gerando versão” para uma versão efetivamente gerada.
- Ao concluir uma tarefa, sugira uma mensagem por mudança pronta para versionamento. Se ainda não for o momento, diga o que falta. Se o commit já foi solicitado e realizado, informe o identificador e a mensagem.
- Altere o Git local apenas a pedido. Antes de qualquer alteração remota, exija solicitação específica, informe repositório, branch ou tag, operação e efeito esperado, e aguarde confirmação explícita. A autorização para um commit local não inclui publicação. Essa regra também vale para subagentes.
