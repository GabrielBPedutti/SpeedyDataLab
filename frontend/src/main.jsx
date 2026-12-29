import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';
import './workspaceShell.css';
import { ResultadoCampanha, PreviaJornada } from './Resultados.jsx';
import Sanitizacao from './Sanitize';
import EditorDeJornada from './JourneyBuilder';
import CarregamentoDeCenario from './ScenarioLoad';
import EditorDeMassa from './MassaWorkspace.jsx';
import RevisaoDeReferencias from './ReferenceReview.jsx';
import { diagnoseHdi as diagnosticarReferenciasHdi } from './hdiReferences.js';
import { createMovement as criarMovimento, scenarioFromJourney as montarCenarioDaJornada } from './journey';
import { dateInput as formatarDataParaEntrada, formFromBundle as montarFormularioDoPacote } from './bundleForm';
import EstruturaDoLaboratorio from './LabShell';
import './lab.css';

async function chamarApi(caminho, corpo) {
    const resposta = await fetch(
        '/api' + caminho,
        corpo === undefined
            ? {}
            : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(corpo) }
    );
    const dados = await resposta.json();

    if (!resposta.ok) {
        throw Error(dados.error || dados.message || 'Falha na operação');
    }

    return dados;
}

function obterDataLocal() {
    const hoje = new Date();

    return [
        hoje.getFullYear(),
        String(hoje.getMonth() + 1).padStart(2, '0'),
        String(hoje.getDate()).padStart(2, '0')
    ].join('-');
}

function Aplicacao() {
    const [areaDeTrabalho, setAreaDeTrabalho] = useState(null);
    const [revisao, setRevisao] = useState([]);
    const [resumoDeImportacao, setResumoDeImportacao] = useState('');
    const [versaoFormulario, setVersaoFormulario] = useState(0);
    const [auditoriaDeImportacao, setAuditoriaDeImportacao] = useState(null);

    const [jornada, setJornada] = useState([
        {
            id: 'movement-1',
            movement: 'EMISSAO',
            channel: 'XML',
            profile: 'RCF',
            referenceStep: null,
            options: {},
            overrides: {},
            mutations: []
        }
    ]);
    const [mutacoesGlobais, setMutacoesGlobais] = useState([]);

    const [catalogo, setCatalogo] = useState(null);
    const [aba, setAba] = useState('sanitize');
    const [produto, setProduto] = useState('SA');
    const [semente, setSemente] = useState('1589');
    const [dataReferencia, setDataReferencia] = useState(obterDataLocal);

    const [pacote, setPacote] = useState(null);
    const [validacao, setValidacao] = useState(null);
    const [erro, setErro] = useState('');
    const [isProcessando, setProcessando] = useState(false);

    const [campanha, setCampanha] = useState(null);
    const [limiteDeCasos, setLimiteDeCasos] = useState(30);
    const [artefatoEmPrevia, setPrevia] = useState(null);

    async function carregarCatalogoInicial() {
        setProcessando(true);
        setErro('');

        try {
            setCatalogo(await chamarApi('/catalog'));
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        } finally {
            setProcessando(false);
        }
    }

    useEffect(() => {
        carregarCatalogoInicial();
    }, []);

    useEffect(() => {
        if (!campanha || !['QUEUED', 'RUNNING'].includes(campanha.status)) {
            return;
        }

        const temporizadorDaCampanha = setTimeout(
            () =>
                chamarApi('/campaigns/' + campanha.id)
                    .then(setCampanha)
                    .catch(erroCapturado => setErro(erroCapturado.message)),
            800
        );

        return () => clearTimeout(temporizadorDaCampanha);
    }, [campanha]);

    function hasAlteracoesNaJornada() {
        if (pacote || mutacoesGlobais.length || jornada.length > 1) {
            return true;
        }

        const produtoAtual = catalogo.products.find(candidato => candidato.id === produto);

        return jornada.some(item => {
            if (Object.keys(item.options).length || Object.keys(item.overrides).length || item.mutations.length) {
                return true;
            }

            const padrao = criarMovimento(produtoAtual, item.movement);
            return item.channel !== padrao.channel || item.profile !== padrao.profile;
        });
    }

    function selecionarProduto(id) {
        if (id === produto) {
            return;
        }

        if (hasAlteracoesNaJornada() && !window.confirm('Trocar o produto substitui a jornada atual. Continuar?')) {
            return;
        }

        setMutacoesGlobais([]);

        const produtoSelecionado = catalogo.products.find(produtoDoCatalogo => produtoDoCatalogo.id === id);

        setJornada([criarMovimento(produtoSelecionado)]);
        setProduto(id);
        setPacote(null);
        setValidacao(null);
        setPrevia(null);
        setErro('');
        setResumoDeImportacao('');
        setAuditoriaDeImportacao(null);
        setAreaDeTrabalho(null);
    }

    function especificacao() {
        return { ...montarCenarioDaJornada(produto, jornada, semente, dataReferencia), mutations: mutacoesGlobais };
    }

    function limparResultados() {
        setPacote(null);
        setPrevia(null);
        setValidacao(null);
    }

    function alterarJornada(proximo) {
        setJornada(proximo);
        limparResultados();
    }

    async function abrirPacote(pacoteGerado) {
        const produtoSelecionado = catalogo.products.find(
            produtoDoCatalogo => produtoDoCatalogo.id === pacoteGerado.spec.product
        );
        if (!produtoSelecionado) {
            throw Error('O produto deste cenário não está disponível no catálogo atual.');
        }

        const restaurado = montarFormularioDoPacote(pacoteGerado, produtoSelecionado);

        setProduto(produtoSelecionado.id);
        setJornada(restaurado.journey);
        setMutacoesGlobais(restaurado.mutations);
        setResumoDeImportacao('');
        setAuditoriaDeImportacao(null);
        setAreaDeTrabalho(null);
        setSemente(String(pacoteGerado.spec.seed));
        setDataReferencia(formatarDataParaEntrada(pacoteGerado.spec.referenceDate));
        setPacote(pacoteGerado);
        setPrevia(pacoteGerado.artifacts[0]);
        setValidacao(null);
        setAba('scenario');
        setValidacao(await chamarApi('/validate', pacoteGerado));
    }

    async function executar(acao) {
        setProcessando(true);
        setErro('');

        try {
            await acao();
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        } finally {
            setProcessando(false);
        }
    }

    async function gerar() {
        const pacoteGerado = await chamarApi('/generate', especificacao());
        setPacote(pacoteGerado);
        setValidacao(null);
        setPrevia(pacoteGerado.artifacts[0]);
        setValidacao(await chamarApi('/validate', pacoteGerado));
    }

    async function carregarCenario(ler) {
        await executar(async () => {
            const requisicao = await ler();
            const importado = await chamarApi('/generation/workspace', {
                ...requisicao,
                product: requisicao.product === undefined ? produto : requisicao.product,
                seed: Number(semente),
                referenceDate: dataReferencia
            });

            setRevisao(diagnosticarReferenciasHdi(importado));
            setAreaDeTrabalho(importado);
            limparResultados();
            setAba('scenario');
            setVersaoFormulario(anterior => anterior + 1);
            setAuditoriaDeImportacao({ report: importado.report, warnings: importado.warnings });
            setResumoDeImportacao('Massa sanitizada · ' + importado.files.length + ' arquivos');
        });
    }

    async function exportarMassa(requisicao) {
        const { files: arquivos, catalogHash: hashDoCatalogo, productContext: contextoDoProduto } = areaDeTrabalho;

        return chamarApi('/generation/workspace/export', {
            workspace: { files: arquivos, catalogHash: hashDoCatalogo, productContext: contextoDoProduto },
            ...requisicao
        });
    }

    async function contextoDaMassa(produto) {
        const resolvido = await chamarApi('/generation/workspace/context', {
            workspace: areaDeTrabalho,
            product: produto
        });
        setAreaDeTrabalho(resolvido);

        return resolvido;
    }

    function sairDaMassa() {
        setAreaDeTrabalho(null);
        setResumoDeImportacao('');
        setAuditoriaDeImportacao(null);
        setErro('');
        limparResultados();
        setVersaoFormulario(anterior => anterior + 1);
    }

    async function gerarVariacoes() {
        const cenarioBase = especificacao();
        const idsDasMutacoes = [
            ...new Set([
                ...cenarioBase.mutations.map(mutacaoAtual => mutacaoAtual.id),
                ...cenarioBase.journey.flatMap(ocorrencia => ocorrencia.mutations.map(mutacaoAtual => mutacaoAtual.id))
            ])
        ];

        // A campanha aplica uma mutação por vez. Retirá-las da base evita aplicar a mesma regra duas vezes.
        cenarioBase.mutations = [];
        cenarioBase.journey = cenarioBase.journey.map(ocorrencia => ({ ...ocorrencia, mutations: [] }));

        const { id } = await chamarApi('/campaigns', {
            base: cenarioBase,
            seed: Number(semente),
            maxCases: Number(limiteDeCasos),
            maxMutations: 1,
            durationSeconds: 60,
            execute: false,
            mutationIds: idsDasMutacoes
        });

        setCampanha({ id, status: 'QUEUED', completed: 0, cases: [], groups: {} });
    }

    async function reduzirFalha() {
        const pacoteReduzido = await chamarApi('/bundles/' + pacote.id + '/reduce', {});
        setPacote(pacoteReduzido);
        setPrevia(pacoteReduzido.artifacts[0]);
        setValidacao(null);
        setValidacao(await chamarApi('/validate', pacoteReduzido));
    }

    if (!catalogo) {
        return (
            <main className="loading">
                <h1>Speedy DataLab</h1>
                <p role={erro ? 'alert' : 'status'}>{erro || 'Carregando catálogo…'}</p>
                {erro && (
                    <button disabled={isProcessando} onClick={carregarCatalogoInicial}>
                        Tentar novamente
                    </button>
                )}
            </main>
        );
    }

    return (
        <EstruturaDoLaboratorio
            tab={aba}
            navigate={id => {
                setErro('');
                setAba(id);
            }}
        >
            {erro && (
                <div role="alert" className="error">
                    {erro}
                </div>
            )}
            <div hidden={aba !== 'scenario'}>
                <CarregamentoDeCenario
                    key={versaoFormulario}
                    busy={isProcessando}
                    onLoad={carregarCenario}
                    onInspect={requisicao => chamarApi('/generation/import-scenario/inspect', requisicao)}
                    onFileInspect={requisicao => chamarApi('/sanitize/file/inspect', requisicao)}
                    summary={resumoDeImportacao}
                    audit={auditoriaDeImportacao}
                />
                {areaDeTrabalho &&
                    (revisao.length ? (
                        <RevisaoDeReferencias
                            key={versaoFormulario}
                            workspace={areaDeTrabalho}
                            pairs={revisao}
                            busy={isProcessando}
                            onExport={exportarMassa}
                            onCancel={sairDaMassa}
                            onKeep={() => setRevisao([])}
                        />
                    ) : (
                        <EditorDeMassa
                            workspace={areaDeTrabalho}
                            onExport={exportarMassa}
                            onExit={sairDaMassa}
                            onContext={contextoDaMassa}
                            products={catalogo.products}
                            busy={isProcessando}
                        />
                    ))}
            </div>
            {((aba === 'scenario' && !areaDeTrabalho) || aba === 'fuzz') && (
                <div className="content-grid journey-content">
                    {mutacoesGlobais.length > 0 && (
                        <details className="catalog">
                            <summary>Mutações globais do cenário · {mutacoesGlobais.length}</summary>
                            {mutacoesGlobais.map((mutacao, indice) => (
                                <div className="actions" key={indice}>
                                    <span>
                                        {catalogo.mutations.find(mutacaoAtual => mutacaoAtual.id === mutacao.id)
                                            ?.description || mutacao.id}
                                    </span>
                                    <button
                                        disabled={isProcessando}
                                        onClick={() => {
                                            setMutacoesGlobais(anterior =>
                                                anterior.filter((_, indiceItem) => indiceItem !== indice)
                                            );
                                            limparResultados();
                                        }}
                                    >
                                        Remover
                                    </button>
                                </div>
                            ))}
                        </details>
                    )}
                    <EditorDeJornada
                        key={versaoFormulario}
                        catalog={catalogo}
                        product={produto}
                        onProduct={selecionarProduto}
                        items={jornada}
                        onChange={alterarJornada}
                        seed={semente}
                        onSeed={novoValor => {
                            setSemente(novoValor);
                            limparResultados();
                        }}
                        date={dataReferencia}
                        onDate={novoValor => {
                            setDataReferencia(novoValor);
                            limparResultados();
                        }}
                        busy={isProcessando || (aba === 'fuzz' && ['RUNNING', 'QUEUED'].includes(campanha?.status))}
                        onGenerate={() => executar(gerar)}
                        mode={aba}
                        onFuzz={() => executar(gerarVariacoes)}
                        caseLimit={limiteDeCasos}
                        onCaseLimit={setLimiteDeCasos}
                    />
                    <section className="results">
                        {aba === 'fuzz' ? (
                            <ResultadoCampanha
                                campanha={campanha}
                                isProcessando={isProcessando}
                                aoAtualizar={() =>
                                    executar(async () => setCampanha(await chamarApi('/campaigns/' + campanha.id)))
                                }
                                aoCancelar={() => executar(() => chamarApi('/campaigns/' + campanha.id + '/cancel'))}
                                aoAbrirPacote={idPacote =>
                                    executar(async () => abrirPacote(await chamarApi('/bundles/' + idPacote)))
                                }
                            />
                        ) : (
                            <PreviaJornada
                                pacote={pacote}
                                validacao={validacao}
                                artefatoEmPrevia={artefatoEmPrevia}
                                isProcessando={isProcessando}
                                aoSelecionar={setPrevia}
                                aoReduzir={() => executar(reduzirFalha)}
                            />
                        )}
                    </section>
                </div>
            )}
            <div hidden={aba !== 'sanitize'}>
                <Sanitizacao />
            </div>
        </EstruturaDoLaboratorio>
    );
}

createRoot(document.getElementById('root')).render(<Aplicacao />);
