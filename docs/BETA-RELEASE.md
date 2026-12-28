# Primeira beta de sanitizacao

Esta página registra a distribuição histórica do GeradorMassa. Seus nomes, hashes e resultados pertencem à versão original. A cópia SpeedyDataLab usa `speedy-datalab` e porta inicial 8096 nos novos pacotes.

Versao gerada: 0.1.0-beta.1 em 2026-10-08. Plataforma: Windows, Java 17 ou superior instalado.

O ZIP contem INICIAR.cmd e a pasta interno (JAR completo e inicializacao PowerShell). Nao inclui Java, Node, Maven, dados locais, arquivos reais ou configuracoes de runners. Cenarios e Fuzzing continuam disponiveis para QA.

O launcher tenta a porta27015 e escolhe uma livre se ocupada. Mantem uma instancia por pasta, verifica Java e abre o navegador somente apos a API responder. Fechar a janela termina o Java por Job Object do Windows. Arquivos locais sao criados em data/output dentro da pasta extraida.

Geracao autorizada: `scripts/package-beta.ps1 -Finalize`. Exige Git limpo e copia somente um commit fixo para output/beta-build, executando npm ci/build, todos os testes frontend e Maven package/test. O ZIP final inclui apenas tres arquivos previstos; hash do codigo, commit e hash do JAR ficam nos registros locais do build. ZIP/SHA256 ficam em output/releases.

Validacao da distribuicao: extrair em pasta com espacos, iniciar somente com Java17 e PowerShell (sem ferramentas de desenvolvimento), testar porta ocupada, segunda instancia, encerramento/reinicio, pagina das tres abas, sanitizer XML/JSON/TXT/ZIP e preservacao literal. Utilizar dados sinteticos. A validacao estatica nao certifica aceite nos parceiros.

## Evidencias desta versao

- Git estava limpo antes do build. Base: 44e2f7ac4b9fb989874e73e4f5df51dcec03b7f6. Todas as alteracoes funcionais revisadas foram commitadas.
- Build isolado: 209 testes Java e 24 testes frontend passaram; classes compiladas para Java17.
- ZIP: GeradorMassa-0.1.0-beta.1-windows.zip, 23.002.241 bytes. SHA256: 869b71ebc2820f4dce1f680071f2338337f45da45e4a46381e0ee9153b44a46a.
- Execucao real com Zulu17, PATH sem Node/Maven, pasta com espacos. Porta ocupada escolheu outra; segunda instancia bloqueada; encerramento do launcher terminou Java; reinicio na27015 passou. Java11 e Java ausente exibiram mensagens corretas.
- Smoke API, preservacao literal e ZIP estrito passaram no JAR extraido.
- Chrome no JAR extraido: tres abas presentes, XML/JSON/TXT/ZIP com sucesso, nomes acentuados e bytes de download iguais a resposta; nenhum erro de pagina. Favicon ausente retorna404, sem impacto no uso.
- Tres amostras locais autorizadas tambem sanitizaram no JAR/Java17. Originais permaneceram intactos, widths/encoding/EOL e bytes fora dos edits preservados. Nenhuma amostra foi incluida no pacote.
- O ZIP foi inspecionado: apenas INICIAR.cmd, interno/inicializacao.ps1 e interno/gerador-massa.jar. Java, bases de dados, logs e configuracoes locais nao incluidos.

Detalhes locais de build/testes estao em output/beta-build/0.1.0-beta.1; esses arquivos nao sao entregues nem versionados.

Pacote simplificado: nenhum TXT de documentacao/versao e distribuido. Os tres arquivos de runtime permaneceram byte a byte iguais aos ja validados com Java17.
