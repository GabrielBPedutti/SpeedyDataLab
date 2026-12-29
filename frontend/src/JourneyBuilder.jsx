import React, { useEffect, useRef, useState } from 'react';
import {
    Plus,
    ChevronDown,
    ChevronRight,
    GripVertical,
    ArrowUp,
    ArrowDown,
    Copy,
    Trash2,
    X,
    Play,
    Layers,
    Settings2
} from 'lucide-react';
import OpcoesDoCenario from './ScenarioOptions';
import CamposAvancados from './AdvancedFields';
import RotuloDoCampo, { FieldCatalog as CatalogoDeCampos } from './FieldLabel';
import { changeOption as alterarOpcao } from './scenarioEdits';
import { movementSections as secoesDoMovimento } from './scenarioChoices';
import { themes as temas, themedFields as agruparCamposPorTema } from './businessFields';
import './massaWorkspace.css';
import './journeyLab.css';
import {
    createMovement as criarMovimento,
    moveOccurrence as moverOcorrencia,
    journeyReferences as resolverReferenciasDaJornada,
    journeyInputIssue as validarEntradaDaJornada,
    movementChannels as canaisDoMovimento,
    movementLabels as rotulos
} from './journey';

const rotulosDeExpectativa = { EXPLORE: 'Explorar', REJECT: 'Rejeitar', NORMALIZE: 'Normalizar', ACCEPT: 'Aceitar' };

function CampoDeTexto({
    label: rotulo,
    value: valor,
    onChange: aoAlterar,
    type: tipo = 'text',
    placeholder: dica,
    ...restante
}) {
    return (
        <RotuloDoCampo label={rotulo}>
            <input
                type={tipo}
                value={valor ?? ''}
                placeholder={dica}
                onChange={evento => aoAlterar(evento.target.value)}
                {...restante}
            />
        </RotuloDoCampo>
    );
}

function ValorMonetario({ label: rotulo, value: valor, onChange: aoAlterar, placeholder: dica }) {
    return (
        <CampoDeTexto
            label={rotulo}
            type="number"
            step="0.01"
            min="0"
            placeholder={dica}
            value={valor === undefined ? '' : Number(valor) / 100}
            onChange={novoValor => aoAlterar(novoValor === '' ? undefined : Math.round(Number(novoValor) * 100))}
        />
    );
}

function ValorDoCampo({ field: campo, value: valor, onChange: aoAlterar }) {
    const opcoes = campo.allowedValues || [];

    if (opcoes.length) {
        return (
            <select aria-label={campo.label} value={valor ?? ''} onChange={evento => aoAlterar(evento.target.value)}>
                <option value="">Escolha um valor</option>
                {opcoes.map(novoValor => (
                    <option key={novoValor} value={novoValor}>
                        {novoValor}
                    </option>
                ))}
            </select>
        );
    }

    if (campo.type?.startsWith('List')) {
        return (
            <textarea
                aria-label={campo.label}
                rows="4"
                value={typeof valor === 'string' ? valor : JSON.stringify(valor ?? [])}
                onChange={evento => aoAlterar(evento.target.value)}
                placeholder="Coleção JSON"
            />
        );
    }

    return (
        <input
            aria-label={campo.label}
            value={valor ?? ''}
            maxLength={campo.maxLength || undefined}
            onChange={evento => aoAlterar(evento.target.value)}
            placeholder={campo.type === 'DATA' ? campo.format || 'DDMMAAAA' : campo.type || 'Valor'}
        />
    );
}

const rotulosDosCanais = { XML: 'XML / SOAP', JSON: 'JSON', BATCH: 'Arquivo batch' };
const rotulosDasCoberturas = { RCF: 'RCF — responsabilidade civil', CASCO: 'Casco + RCF' };
const movimentosComSegurado = ['EMISSAO', 'RENOVACAO', 'ENDOSSO'];

function usaApoliceDeOrigem(movimento) {
    return !['EMISSAO', 'COTACAO', 'CRIVO', 'VISTORIA'].includes(movimento);
}

function OrigemDaApolice({ ocorrencia, itens, indice, aoAtualizar }) {
    const opcoes = ocorrencia.options;
    const usaApoliceExistente = 'existingPolicy' in opcoes;

    function selecionarOrigem(origem) {
        const opcoesAtualizadas = { ...opcoes };

        // A presença da opção identifica a origem externa, mesmo enquanto o campo está vazio.
        if (origem === 'external') {
            opcoesAtualizadas.existingPolicy = '';
        } else {
            delete opcoesAtualizadas.existingPolicy;
        }

        aoAtualizar({
            referenceStep: ['auto', 'external'].includes(origem) ? null : origem,
            options: opcoesAtualizadas
        });
    }

    return (
        <>
            <label>
                Origem da apólice
                <select
                    value={usaApoliceExistente ? 'external' : ocorrencia.referenceStep || 'auto'}
                    onChange={evento => selecionarOrigem(evento.target.value)}
                >
                    <option value="auto">Apólice anterior da jornada</option>
                    {itens
                        .slice(0, indice)
                        .filter(ocorrenciaAnterior => movimentosComSegurado.includes(ocorrenciaAnterior.movement))
                        .map(ocorrenciaAnterior => (
                            <option key={ocorrenciaAnterior.id} value={ocorrenciaAnterior.id}>
                                {itens.indexOf(ocorrenciaAnterior) + 1}. {rotulos[ocorrenciaAnterior.movement]}
                            </option>
                        ))}
                    <option value="external">Informar apólice existente</option>
                </select>
            </label>
            {usaApoliceExistente && (
                <CampoDeTexto
                    label="Apólice existente"
                    required
                    pattern="04\.[0-9]{3}\.[0-9]{3}\.[0-9]{6}"
                    value={opcoes.existingPolicy}
                    onChange={valor => aoAtualizar({ options: { ...opcoes, existingPolicy: valor } })}
                    placeholder="04.001.904.000001"
                />
            )}
        </>
    );
}

function DadosDaNovaApolice({ tipoMovimento, limiteDoProduto, opcoes, aoAtualizarOpcao }) {
    return (
        <>
            <CampoDeTexto
                label="Número da proposta"
                value={opcoes.proposal}
                onChange={valor => aoAtualizarOpcao('proposal', valor)}
                placeholder="Automático"
            />
            {limiteDoProduto !== 'JAVA' && (
                <>
                    {tipoMovimento === 'EMISSAO' && (
                        <label className="check">
                            <input
                                type="checkbox"
                                checked={opcoes.includePolicyReturn !== false}
                                onChange={evento => aoAtualizarOpcao('includePolicyReturn', evento.target.checked)}
                            />
                            Incluir retorno de apólice (DOC)
                        </label>
                    )}
                    <div className="form-grid">
                        <CampoDeTexto
                            label="Sucursal"
                            value={opcoes.branch}
                            onChange={valor => aoAtualizarOpcao('branch', valor)}
                            placeholder="Automática"
                            maxLength={3}
                        />
                        <CampoDeTexto
                            label="Carteira"
                            value={opcoes.portfolio}
                            onChange={valor => aoAtualizarOpcao('portfolio', valor)}
                            placeholder="Automática"
                            maxLength={3}
                        />
                        <CampoDeTexto
                            label="Número da apólice"
                            value={opcoes.policyNumber}
                            onChange={valor => aoAtualizarOpcao('policyNumber', valor)}
                            placeholder="Automático"
                            maxLength={6}
                        />
                    </div>
                </>
            )}
        </>
    );
}

function OpcoesDaProposta({ ocorrencia, itens, indice, limiteDoProduto, aoAtualizar, aoAtualizarOpcao }) {
    const tipoMovimento = ocorrencia.movement;
    const opcoes = ocorrencia.options;
    const criaApolice = ['EMISSAO', 'RENOVACAO'].includes(tipoMovimento);

    return (
        <>
            {' '}
            {usaApoliceDeOrigem(tipoMovimento) && (
                <OrigemDaApolice ocorrencia={ocorrencia} itens={itens} indice={indice} aoAtualizar={aoAtualizar} />
            )}{' '}
            {criaApolice && (
                <DadosDaNovaApolice
                    tipoMovimento={tipoMovimento}
                    limiteDoProduto={limiteDoProduto}
                    opcoes={opcoes}
                    aoAtualizarOpcao={aoAtualizarOpcao}
                />
            )}{' '}
            {tipoMovimento === 'ENDOSSO' && (
                <CampoDeTexto
                    label="Número do endosso"
                    value={opcoes.endorsementNumber}
                    onChange={valor => aoAtualizarOpcao('endorsementNumber', valor)}
                    placeholder="Automático"
                />
            )}{' '}
            {tipoMovimento === 'CANCELAMENTO' && (
                <CampoDeTexto
                    label="Motivo do cancelamento (código do retorno)"
                    value={opcoes.cancelReason}
                    onChange={valor => aoAtualizarOpcao('cancelReason', valor)}
                    placeholder="Automático"
                    maxLength={2}
                />
            )}
            {movimentosComSegurado.includes(tipoMovimento) && (
                <CampoDeTexto
                    label="Comissão (%)"
                    type="number"
                    min="0"
                    max="100"
                    step="0.01"
                    value={opcoes.commissionBasisPoints === undefined ? '' : opcoes.commissionBasisPoints / 100}
                    onChange={valor =>
                        aoAtualizarOpcao(
                            'commissionBasisPoints',
                            valor === '' ? undefined : Math.round(Number(valor) * 100)
                        )
                    }
                    placeholder="Automática"
                />
            )}
        </>
    );
}

function EditorDeMutacoes({ disponiveis, aplicadas, idSelecionado, aoSelecionar, aoAlterar }) {
    function adicionarMutacao() {
        aoAlterar([
            ...aplicadas,
            { id: idSelecionado, artifact: null, target: null, parameters: {}, expectation: 'EXPLORE' }
        ]);
        aoSelecionar('');
    }

    function alterarMutacao(indice, alteracoes) {
        // A mesma mutação pode ocorrer várias vezes. A edição usa a posição da ocorrência.
        aoAlterar(aplicadas.map((mutacao, posicao) => (posicao === indice ? { ...mutacao, ...alteracoes } : mutacao)));
    }

    return (
        <details className="occurrence-mutations">
            <summary>Mutações · {aplicadas.length}</summary>
            <label>
                Mutação
                <select value={idSelecionado} onChange={evento => aoSelecionar(evento.target.value)}>
                    <option value="">Selecione</option>
                    {disponiveis.map(mutacao => (
                        <option key={mutacao.id} value={mutacao.id}>
                            {mutacao.category} · {mutacao.description}
                        </option>
                    ))}
                </select>
            </label>
            <button disabled={!idSelecionado} onClick={adicionarMutacao}>
                Adicionar mutação
            </button>
            {aplicadas.map((mutacao, indiceMutacao) => (
                <div className="override-row" key={indiceMutacao}>
                    <div className="override-heading">
                        <strong>{mutacao.id}</strong>
                        <button
                            aria-label={'Remover mutação ' + mutacao.id}
                            onClick={() => aoAlterar(aplicadas.filter((_, posicao) => posicao !== indiceMutacao))}
                        >
                            <X size={15} />
                        </button>
                    </div>
                    <CampoDeTexto
                        label="Alvo (campo / registro), opcional"
                        value={mutacao.target || ''}
                        onChange={valor => alterarMutacao(indiceMutacao, { target: valor || null })}
                    />
                    <label>
                        Expectativa
                        <select
                            value={mutacao.expectation}
                            onChange={evento => alterarMutacao(indiceMutacao, { expectation: evento.target.value })}
                        >
                            {Object.entries(rotulosDeExpectativa).map(([valor, rotulo]) => (
                                <option key={valor} value={valor}>
                                    {rotulo}
                                </option>
                            ))}
                        </select>
                    </label>
                    <label>
                        Parâmetros (JSON)
                        {/* O texto pode estar incompleto durante a edição. */}
                        <textarea
                            rows="2"
                            value={mutacao.parameterText ?? JSON.stringify(mutacao.parameters)}
                            onChange={evento => alterarMutacao(indiceMutacao, { parameterText: evento.target.value })}
                        />
                    </label>
                </div>
            ))}
        </details>
    );
}

export default function EditorDeJornada({
    catalog: catalogo,
    product: produto,
    onProduct: aoAlterarProduto,
    items: itens,
    onChange: aoAlterar,
    seed: semente,
    onSeed: aoAlterarSemente,
    date: dataReferencia,
    onDate: aoAlterarData,
    busy: isProcessando,
    onGenerate: aoGerar,
    mode: modo = 'scenario',
    onFuzz: aoGerarVariacoes,
    caseLimit: limiteDeCasos,
    onCaseLimit: aoAlterarLimite
}) {
    const produtoAtual = catalogo.products.find(produtoDoCatalogo => produtoDoCatalogo.id === produto);
    const [idOcorrenciaSelecionada, setIdOcorrenciaSelecionada] = useState(itens[0]?.id);
    const [tipoParaAdicionar, setTipoParaAdicionar] = useState('ENDOSSO');

    const [cache, setCache] = useState({});
    const [erroDosCampos, setErroDosCampos] = useState('');
    const [tentativaDeCarga, setTentativaDeCarga] = useState(0);
    const [problemaDeEntrada, setProblemaDeEntrada] = useState('');
    const [busca, setBusca] = useState('');
    const [chaveCampo, setChaveCampo] = useState('');
    const [idMutacao, setIdMutacao] = useState('');

    const [idArrastado, setIdArrastado] = useState(null);
    const [destinoDoArraste, setDestinoDoArraste] = useState(null);
    const [movimentosExpandidos, setMovimentosExpandidos] = useState({});
    const sequencia = useRef(1);
    const referenciaFormulario = useRef(null);

    const movimentoAtivo = itens.find(ocorrencia => ocorrencia.id === idOcorrenciaSelecionada) || itens[0];
    const linhasDaJornada = resolverReferenciasDaJornada(itens);
    const indice = itens.indexOf(movimentoAtivo);
    const linha = linhasDaJornada[indice];
    const canais = movimentoAtivo ? canaisDoMovimento(produtoAtual, movimentoAtivo.movement) : [];
    const chaveDoCache = movimentoAtivo ? `${produto}/${movimentoAtivo.movement}/${movimentoAtivo.channel}` : '';
    const campos = cache[chaveDoCache] || [];

    useEffect(() => {
        setIdOcorrenciaSelecionada(itens[0]?.id);
        setBusca('');
        setChaveCampo('');
    }, [produto]);

    useEffect(() => {
        setErroDosCampos('');
        if (!movimentoAtivo || cache[chaveDoCache]) {
            return;
        }

        // A troca de movimento pode ocorrer antes da resposta. Ignore retornos de seleções anteriores.
        let isRequisicaoAtiva = true;
        const parametros = new URLSearchParams({
            product: produto,
            movement: movimentoAtivo.movement,
            channel: movimentoAtivo.channel
        });

        fetch('/api/generation/fields?' + parametros)
            .then(async respostaCampos => {
                const dadosDosCampos = await respostaCampos.json();
                if (!respostaCampos.ok) {
                    throw Error(dadosDosCampos.error || 'Falha ao ler contrato');
                }

                return dadosDosCampos;
            })
            .then(dadosDosCampos => {
                if (isRequisicaoAtiva) {
                    setCache(anterior => ({ ...anterior, [chaveDoCache]: dadosDosCampos }));
                }
            })
            .catch(erroCapturado => {
                if (isRequisicaoAtiva) {
                    setErroDosCampos(erroCapturado.message);
                }
            });

        return () => {
            isRequisicaoAtiva = false;
        };
    }, [chaveDoCache, cache, tentativaDeCarga]);

    useEffect(() => {
        setProblemaDeEntrada('');
    }, [itens, semente, dataReferencia]);

    function enviarFormulario(acao) {
        const problema = validarEntradaDaJornada(itens);

        if (problema) {
            setIdOcorrenciaSelecionada(problema.id);
            setProblemaDeEntrada(problema.message);

            return;
        }

        const invalido = movimentoAtivo?.options.__sourceArtifacts
            ? null
            : [...referenciaFormulario.current.querySelectorAll('input,select,textarea')].find(
                  controle => !controle.checkValidity()
              );

        if (invalido) {
            for (let elementoPai = invalido.parentElement; elementoPai; elementoPai = elementoPai.parentElement) {
                if (elementoPai.tagName === 'DETAILS') {
                    elementoPai.open = true;
                }
            }

            invalido.reportValidity();
            invalido.focus();

            return;
        }

        acao();
    }

    function atualizar(alteracoesParciais) {
        aoAlterar(
            itens.map(ocorrencia =>
                ocorrencia.id === movimentoAtivo.id ? { ...ocorrencia, ...alteracoesParciais } : ocorrencia
            )
        );
    }

    function trocarFormato(canal) {
        const temPersonalizacoes = Object.keys(movimentoAtivo.overrides).length || movimentoAtivo.mutations.length;
        if (
            temPersonalizacoes &&
            !window.confirm('Trocar o formato remove campos personalizados e mutações deste movimento. Continuar?')
        ) {
            return;
        }

        atualizar({ channel: canal, overrides: {}, mutations: [] });
    }

    function atualizarOpcaoAtiva(chave, valor) {
        atualizar(alterarOpcao(movimentoAtivo, chave, valor));
    }

    function substituirValorDoCampo(chave, valor) {
        atualizar({ overrides: { ...movimentoAtivo.overrides, [chave]: valor } });
    }

    function gerarProximoId() {
        let id;

        do {
            id = 'movement-' + ++sequencia.current;
        } while (itens.some(ocorrencia => ocorrencia.id === id));

        return id;
    }

    function adicionarMovimento() {
        if (itens.length >= 100) {
            return;
        }

        const tipo = produtoAtual.movements.includes(tipoParaAdicionar) ? tipoParaAdicionar : produtoAtual.movements[0];
        const item = criarMovimento(produtoAtual, tipo, gerarProximoId());

        aoAlterar([...itens, item]);
        setIdOcorrenciaSelecionada(item.id);
        setBusca('');
        setChaveCampo('');
    }

    function duplicarMovimento() {
        if (itens.length >= 100) {
            return;
        }

        const item = JSON.parse(JSON.stringify(movimentoAtivo));

        item.id = gerarProximoId();
        if (['EMISSAO', 'RENOVACAO'].includes(item.movement)) {
            delete item.options.policyNumber;
            delete item.options.proposal;
        }

        aoAlterar([...itens.slice(0, indice + 1), item, ...itens.slice(indice + 1)]);
        setIdOcorrenciaSelecionada(item.id);
    }

    function reordenar(direcao) {
        const proximo = [...itens];
        [proximo[indice], proximo[indice + direcao]] = [proximo[indice + direcao], proximo[indice]];
        aoAlterar(proximo);
    }

    function aoArrastarSobre(evento, id) {
        if (!idArrastado || idArrastado === id) {
            return;
        }

        evento.preventDefault();
        evento.dataTransfer.dropEffect = 'move';

        const limites = evento.currentTarget.getBoundingClientRect();

        setDestinoDoArraste({ id, after: evento.clientY > limites.top + limites.height / 2 });
    }

    function soltar(evento, id) {
        evento.preventDefault();

        const origem = idArrastado;
        const isDepois = destinoDoArraste?.id === id && destinoDoArraste.after;

        setIdArrastado(null);
        setDestinoDoArraste(null);
        if (origem) {
            aoAlterar(moverOcorrencia(itens, origem, id, isDepois));
        }
    }

    function selecionarOcorrencia(id) {
        setIdOcorrenciaSelecionada(id);
        setChaveCampo('');
        setBusca('');
        setIdMutacao('');
    }

    function assuntos(item) {
        const secoes = secoesDoMovimento(item.movement);
        const encontrado = new Set(
            agruparCamposPorTema(cache[`${produto}/${item.movement}/${item.channel}`] || []).map(campo => campo.theme)
        );

        if (secoes.insured || movimentosComSegurado.includes(item.movement)) {
            encontrado.add('Segurado');
        }
        if (secoes.money || secoes.parcel) {
            encontrado.add('Pagamento');
        }
        if (secoes.vehicle) {
            encontrado.add('Veículo');
        }
        if (secoes.insurance) {
            encontrado.add('Coberturas');
        }
        if (secoes.effect || secoes.dates) {
            encontrado.add('Proposta');
        }
        if (secoes.commission) {
            encontrado.add('Corretor');
        }

        return temas.filter(tema => encontrado.has(tema));
    }

    function abrirAssunto(item, assunto) {
        selecionarOcorrencia(item.id);
        setMovimentosExpandidos(anterior => ({ ...anterior, [item.id]: true }));
        // Aguarda a renderização da ocorrência antes de abrir e localizar o assunto no formulário.
        requestAnimationFrame(() =>
            requestAnimationFrame(() => {
                const correspondencias = [...referenciaFormulario.current.querySelectorAll('[data-subject]')].filter(
                    elemento => elemento.dataset.subject === assunto
                );

                for (const elemento of correspondencias) {
                    elemento.open = true;

                    for (
                        let elementoPai = elemento.parentElement;
                        elementoPai;
                        elementoPai = elementoPai.parentElement
                    ) {
                        if (elementoPai.tagName === 'DETAILS') {
                            elementoPai.open = true;
                        }
                    }
                }

                correspondencias[0]?.scrollIntoView({ behavior: 'smooth', block: 'start' });
            })
        );
    }

    function remover() {
        aoAlterar(itens.filter(ocorrencia => ocorrencia.id !== movimentoAtivo.id));
        setIdOcorrenciaSelecionada(itens[indice + 1]?.id || itens[indice - 1]?.id);
    }

    const filtrados = campos.filter(campoDoCatalogo =>
        `${campoDoCatalogo.label} ${campoDoCatalogo.key} ${campoDoCatalogo.group}`
            .toLowerCase()
            .includes(busca.toLowerCase())
    );
    const grupos = [...new Set(filtrados.map(campoDoCatalogo => campoDoCatalogo.group))];
    const formatos = new Set([movimentoAtivo?.channel, 'JOURNEY']);
    // A emissão fora do fluxo Zurich também aceita mutações nos artefatos batch.
    if (produto !== 'ACZurich' && movimentoAtivo?.movement === 'EMISSAO') {
        formatos.add('BATCH');
    }

    const mutacoes = catalogo.mutations.filter(mutacaoDisponivel =>
        mutacaoDisponivel.formats.some(formatoAceito => formatos.has(formatoAceito))
    );
    const opcoesDeEntrada = movimentoAtivo?.options || {};
    const isCatalogoPronto = !!cache[chaveDoCache];
    const textoDeOrigem = linha?.source
        ? `${itens.indexOf(linha.source) + 1}. ${rotulos[linha.source.movement]} · ${linha.source.options.policyNumber || 'apólice automática'}`
        : opcoesDeEntrada.existingPolicy || 'Sem apólice anterior';

    return (
        <CatalogoDeCampos.Provider value={campos}>
            <section className="journey-composer composer">
                <fieldset disabled={isProcessando} ref={referenciaFormulario}>
                    <div className="section-title">
                        <h2>
                            <Layers size={19} /> Jornada
                        </h2>
                        <span className="count">
                            {itens.length} {itens.length === 1 ? 'movimento' : 'movimentos'}
                        </span>
                    </div>
                    {problemaDeEntrada && (
                        <div className="error" role="alert">
                            {problemaDeEntrada}
                        </div>
                    )}
                    <div className="journey-product">
                        <span className="journey-label">Produto</span>
                        <div className="product-grid">
                            {catalogo.products.map(produtoDoCatalogo => (
                                <button
                                    key={produtoDoCatalogo.id}
                                    className={'product ' + (produto === produtoDoCatalogo.id ? 'chosen' : '')}
                                    onClick={() => aoAlterarProduto(produtoDoCatalogo.id)}
                                >
                                    {produtoDoCatalogo.label}
                                    <small>
                                        {produtoDoCatalogo.boundary === 'JAVA' ? 'Fluxo Java' : 'Online + batch'}
                                    </small>
                                </button>
                            ))}
                        </div>
                    </div>
                    <details className="generation-settings">
                        <summary>
                            <Settings2 size={16} /> Dados da geração
                        </summary>
                        <div className="journey-global">
                            <CampoDeTexto label="Seed" required value={semente} onChange={aoAlterarSemente} />
                            <CampoDeTexto
                                label="Data de referência"
                                required
                                value={dataReferencia}
                                onChange={aoAlterarData}
                                type="date"
                            />
                        </div>
                    </details>
                    <div className="journey-add">
                        <label>
                            Adicionar movimento
                            <select
                                value={
                                    produtoAtual.movements.includes(tipoParaAdicionar)
                                        ? tipoParaAdicionar
                                        : produtoAtual.movements[0]
                                }
                                onChange={evento => setTipoParaAdicionar(evento.target.value)}
                            >
                                {produtoAtual.movements.map(tipoMovimento => (
                                    <option key={tipoMovimento} value={tipoMovimento}>
                                        {rotulos[tipoMovimento]}
                                    </option>
                                ))}
                            </select>
                        </label>
                        <button className="secondary" disabled={itens.length >= 100} onClick={adicionarMovimento}>
                            <Plus size={16} /> Adicionar
                        </button>
                    </div>
                    <div className="journey-workspace">
                        <div className="movement-list" role="group" aria-label="Movimentos da jornada">
                            {linhasDaJornada.map(({ item, index: indice, source: origem, issue: problema }) => (
                                <div className="synthetic-movement-group" key={item.id}>
                                    <div className="synthetic-movement-row">
                                        <button
                                            className="synthetic-subject-toggle"
                                            aria-label={
                                                (movimentosExpandidos[item.id] ? 'Recolher ' : 'Expandir ') +
                                                rotulos[item.movement]
                                            }
                                            aria-expanded={!!movimentosExpandidos[item.id]}
                                            onClick={() =>
                                                setMovimentosExpandidos(anterior => ({
                                                    ...anterior,
                                                    [item.id]: !anterior[item.id]
                                                }))
                                            }
                                        >
                                            {movimentosExpandidos[item.id] ? (
                                                <ChevronDown size={16} />
                                            ) : (
                                                <ChevronRight size={16} />
                                            )}
                                        </button>
                                        <button
                                            key={item.id}
                                            id={'tab-' + item.id}
                                            draggable={!isProcessando}
                                            onDragStart={evento => {
                                                setIdArrastado(item.id);
                                                evento.dataTransfer.effectAllowed = 'move';
                                                evento.dataTransfer.setData('text/plain', item.id);
                                            }}
                                            onDragOver={evento => aoArrastarSobre(evento, item.id)}
                                            onDrop={evento => soltar(evento, item.id)}
                                            onDragEnd={() => {
                                                setIdArrastado(null);
                                                setDestinoDoArraste(null);
                                            }}
                                            className={
                                                'movement-tab ' +
                                                (movimentoAtivo?.id === item.id ? 'chosen ' : '') +
                                                (idArrastado === item.id ? 'dragging ' : '') +
                                                (destinoDoArraste?.id === item.id
                                                    ? destinoDoArraste.after
                                                        ? 'drop-after'
                                                        : 'drop-before'
                                                    : '')
                                            }
                                            title="Arraste para reordenar"
                                            aria-pressed={movimentoAtivo?.id === item.id}
                                            aria-controls="movement-panel"
                                            onClick={() => selecionarOcorrencia(item.id)}
                                        >
                                            <span className="movement-grip" aria-hidden="true">
                                                <GripVertical size={16} />
                                            </span>
                                            <span className="movement-index">{indice + 1}</span>
                                            <span>
                                                <strong>{rotulos[item.movement]}</strong>
                                                <small>
                                                    {item.channel} ·{' '}
                                                    {problema
                                                        ? 'Revisar referência'
                                                        : item.movement === 'RENOVACAO'
                                                          ? 'Nova apólice'
                                                          : origem
                                                            ? `Apólice da etapa ${itens.indexOf(origem) + 1}`
                                                            : Object.keys(item.options).length
                                                              ? 'Dados definidos'
                                                              : 'Dados automáticos'}
                                                </small>
                                            </span>
                                            {problema && <span aria-label="Referência precisa de revisão">!</span>}
                                        </button>
                                    </div>
                                    {movimentosExpandidos[item.id] && (
                                        <div className="synthetic-subject-list">
                                            {assuntos(item).map(assunto => (
                                                <button key={assunto} onClick={() => abrirAssunto(item, assunto)}>
                                                    {assunto}
                                                </button>
                                            ))}
                                        </div>
                                    )}
                                </div>
                            ))}
                        </div>
                        <div
                            className="movement-editor"
                            role="region"
                            id="movement-panel"
                            aria-labelledby={movimentoAtivo ? 'tab-' + movimentoAtivo.id : undefined}
                        >
                            {movimentoAtivo ? (
                                <>
                                    <div className="movement-heading">
                                        <h3>
                                            {indice + 1}. {rotulos[movimentoAtivo.movement]}
                                        </h3>
                                        <div className="movement-actions">
                                            <button
                                                disabled={indice <= 0}
                                                onClick={() => reordenar(-1)}
                                                aria-label="Mover movimento para cima"
                                            >
                                                <ArrowUp size={15} />
                                            </button>
                                            <button
                                                disabled={indice >= itens.length - 1}
                                                onClick={() => reordenar(1)}
                                                aria-label="Mover movimento para baixo"
                                            >
                                                <ArrowDown size={15} />
                                            </button>
                                            <button disabled={itens.length >= 100} onClick={duplicarMovimento}>
                                                <Copy size={14} /> Duplicar
                                            </button>
                                            <button onClick={remover}>
                                                <Trash2 size={14} /> Remover
                                            </button>
                                        </div>
                                    </div>

                                    <div className="form-grid">
                                        {canais.length > 1 && (
                                            <label>
                                                Formato da proposta
                                                <select
                                                    value={movimentoAtivo.channel}
                                                    onChange={evento => trocarFormato(evento.target.value)}
                                                >
                                                    {canais.map(canal => (
                                                        <option key={canal} value={canal}>
                                                            {rotulosDosCanais[canal] || canal}
                                                        </option>
                                                    ))}
                                                </select>
                                            </label>
                                        )}
                                        {produtoAtual.profiles.length > 1 &&
                                            movimentosComSegurado.includes(movimentoAtivo.movement) && (
                                                <label>
                                                    Cobertura
                                                    <select
                                                        value={movimentoAtivo.profile}
                                                        onChange={evento => atualizar({ profile: evento.target.value })}
                                                    >
                                                        {produtoAtual.profiles.map(perfil => (
                                                            <option key={perfil} value={perfil}>
                                                                {Object.hasOwn(rotulosDasCoberturas, perfil)
                                                                    ? rotulosDasCoberturas[perfil]
                                                                    : perfil}
                                                            </option>
                                                        ))}
                                                    </select>
                                                </label>
                                            )}
                                    </div>
                                    {linha?.source && usaApoliceDeOrigem(movimentoAtivo.movement) && (
                                        <div className="reference-card">
                                            <small>Apólice de origem</small>
                                            <strong>{textoDeOrigem}</strong>
                                        </div>
                                    )}
                                    {linha?.issue && (
                                        <div className="error" role="status">
                                            {linha.issue}
                                        </div>
                                    )}
                                    <OpcoesDoCenario
                                        grouped
                                        movement={movimentoAtivo.movement}
                                        options={opcoesDeEntrada}
                                        option={atualizarOpcaoAtiva}
                                        fields={campos}
                                        personTypes={catalogo.domains?.TipoPessoaProposta || []}
                                    />
                                    <details className="business-fields">
                                        <summary>Personalização avançada</summary>
                                        {erroDosCampos && (
                                            <p role="alert" className="error">
                                                {erroDosCampos}
                                                <button
                                                    onClick={() =>
                                                        setTentativaDeCarga(tentativaAnterior => tentativaAnterior + 1)
                                                    }
                                                >
                                                    Tentar novamente
                                                </button>
                                            </p>
                                        )}
                                        {!isCatalogoPronto && !erroDosCampos && <p>Carregando campos…</p>}
                                        <CamposAvancados
                                            fields={campos}
                                            overrides={movimentoAtivo.overrides}
                                            onChange={substituicoes => atualizar({ overrides: substituicoes })}
                                            imported={Boolean(movimentoAtivo.options.__sourceArtifacts)}
                                            extras={{
                                                Proposta: (
                                                    <OpcoesDaProposta
                                                        ocorrencia={movimentoAtivo}
                                                        itens={itens}
                                                        indice={indice}
                                                        limiteDoProduto={produtoAtual.boundary}
                                                        aoAtualizar={atualizar}
                                                        aoAtualizarOpcao={atualizarOpcaoAtiva}
                                                    />
                                                ),
                                                Segurado: (
                                                    <>
                                                        {movimentosComSegurado.includes(movimentoAtivo.movement) && (
                                                            <CampoDeTexto
                                                                label="Data de nascimento"
                                                                type="date"
                                                                value={opcoesDeEntrada.birthDate}
                                                                onChange={novoValor =>
                                                                    atualizarOpcaoAtiva('birthDate', novoValor)
                                                                }
                                                            />
                                                        )}
                                                    </>
                                                )
                                            }}
                                        />
                                    </details>
                                    <EditorDeMutacoes
                                        disponiveis={mutacoes}
                                        aplicadas={movimentoAtivo.mutations}
                                        idSelecionado={idMutacao}
                                        aoSelecionar={setIdMutacao}
                                        aoAlterar={novasMutacoes => atualizar({ mutations: novasMutacoes })}
                                    />
                                </>
                            ) : (
                                <div className="empty">
                                    <h3>Adicione o primeiro movimento</h3>
                                </div>
                            )}
                        </div>
                    </div>
                    {produto === 'ACZurich' && <p className="hint">Zurich: somente Java, sem retorno batch.</p>}
                    {modo === 'fuzz' ? (
                        <>
                            <CampoDeTexto
                                label="Limite de casos"
                                required
                                type="number"
                                min="1"
                                max="10000"
                                value={limiteDeCasos}
                                onChange={aoAlterarLimite}
                            />
                            <button
                                className="primary"
                                disabled={isProcessando || !itens.length}
                                onClick={() => enviarFormulario(aoGerarVariacoes)}
                            >
                                <Play size={16} /> Iniciar campanha
                            </button>
                        </>
                    ) : (
                        <button
                            className="primary"
                            disabled={isProcessando || !itens.length}
                            onClick={() => enviarFormulario(aoGerar)}
                        >
                            <Play size={16} /> {isProcessando ? 'Gerando…' : 'Gerar cenário'}
                        </button>
                    )}
                </fieldset>
            </section>
        </CatalogoDeCampos.Provider>
    );
}
