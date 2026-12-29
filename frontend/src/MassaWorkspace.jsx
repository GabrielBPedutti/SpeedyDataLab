import React, { useEffect, useRef, useState } from 'react';
import { decodeArtifact as decodificarArtefato } from './artifactEncoding';
import {
    workspaceFields as camposDaMassa,
    workspaceGroups as gruposDaMassa,
    workspaceFieldSections as secoesDeCamposDaMassa,
    caseEdits as edicoesDoCaso,
    changeWorkspaceField as alterarCampoDaMassa,
    revertCase as reverterCaso,
    downloadWorkspace as baixarMassa
} from './massaWorkspace.js';
import './massaWorkspace.css';
import {
    workspaceValueFormat as formatoDoValorDaMassa,
    displayScaled as formatarValorComEscala,
    sourceScaled as converterValorParaOrigem
} from './workspaceValueFormat.js';

export default function EditorDeMassa({
    workspace: areaDeTrabalho,
    onExport: aoExportar,
    onExit: aoSair,
    onContext: aoAlterarContexto,
    products: produtos = [],
    busy: isProcessando = false
}) {
    const casos = areaDeTrabalho.cases || [];
    const arquivos = areaDeTrabalho.files || [];
    const [idCaso, setIdCaso] = useState(casos[0]?.id || '');
    const [isSelecionandoCaso, setSelecionandoCaso] = useState(casos.length > 1);
    const [buscaDeCasos, setBuscaDeCasos] = useState('');
    const [idMovimento, setIdMovimento] = useState(casos[0]?.movements?.[0]?.id || '');
    const [expandidos, setExpandidos] = useState({});
    const [edicoes, setEdicoes] = useState({});
    const [busca, setBusca] = useState('');
    const [isExibindoArquivos, setExibindoArquivos] = useState(false);
    const [idArquivo, setIdArquivo] = useState(arquivos[0]?.id);
    const [isSalvando, setSalvando] = useState(false);
    const [erro, setErro] = useState('');
    const [avisosDeExportacao, setAvisosDeExportacao] = useState([]);
    const [rascunhos, setRascunhos] = useState({});
    const [errosDeEntrada, setErrosDeEntrada] = useState({});
    const [assuntoSelecionado, setAssuntoSelecionado] = useState('');
    const referenciasDosGrupos = useRef({});
    const arquivosAnteriores = useRef(null);
    const abrirPrimeiro = caso => {
        const primeiro = caso?.movements?.[0];
        const grupo = gruposDaMassa(primeiro)[0];

        return primeiro ? { [primeiro.id]: true, ...(grupo ? { [grupo.id]: true } : {}) } : {};
    };

    useEffect(() => {
        const isMesmoConjuntoDeArquivos =
            arquivosAnteriores.current?.length === arquivos.length &&
            arquivos.every(
                (arquivo, indice) =>
                    arquivo.id === arquivosAnteriores.current[indice].id &&
                    arquivo.contentBase64 === arquivosAnteriores.current[indice].contentBase64
            );
        arquivosAnteriores.current = arquivos;
        setIdCaso(casos[0]?.id || '');
        setSelecionandoCaso(casos.length > 1);
        setBuscaDeCasos('');
        setIdMovimento(casos[0]?.movements?.[0]?.id || '');
        setExpandidos(abrirPrimeiro(casos[0]));

        // Trocar o contexto do produto reagrupa os mesmos arquivos e deve preservar as edições locais.
        if (!isMesmoConjuntoDeArquivos) {
            setEdicoes({});
            setRascunhos({});
            setErrosDeEntrada({});
        }

        setBusca('');
        setExibindoArquivos(false);
        setIdArquivo(arquivos[0]?.id);
        setErro('');
        setAvisosDeExportacao([]);
    }, [areaDeTrabalho]);

    const casoAtivo = casos.find(candidato => candidato.id === idCaso) || casos[0];
    const movimentos = casoAtivo?.movements || [];
    const movimentoAtivo = movimentos.find(movimento => movimento.id === idMovimento) || movimentos[0];
    const idsSelecionados = new Set(movimentos.flatMap(movimento => movimento.files || []));
    const arquivosVisiveis = idsSelecionados.size
        ? arquivos.filter(arquivo => idsSelecionados.has(arquivo.id))
        : arquivos;
    const alteracoes = edicoesDoCaso(casoAtivo, edicoes);
    const isDesabilitado = isProcessando || isSalvando;
    const arquivoSelecionado = arquivosVisiveis.find(arquivo => arquivo.id === idArquivo) || arquivosVisiveis[0];
    const requerProduto = !casoAtivo?.product && movimentos.some(movimento => movimento.movement === 'VISTORIA');
    const casosVisiveis = casos.filter(candidato =>
        `${candidato.label || ''} ${candidato.proposal || ''} ${(candidato.proposals || []).join(' ')} ${candidato.policy || ''}`
            .toLocaleLowerCase('pt-BR')
            .includes(buscaDeCasos.toLocaleLowerCase('pt-BR'))
    );
    const hasAlteracoesNoMovimento = movimento =>
        (movimento.groups || []).some(grupo => (grupo.fields || []).some(campo => Object.hasOwn(edicoes, campo.id)));

    function selecionarCaso(id) {
        const proximo = casos.find(candidato => candidato.id === id);
        setIdCaso(id);
        setSelecionandoCaso(false);
        setIdMovimento(proximo?.movements?.[0]?.id || '');
        setExpandidos(abrirPrimeiro(proximo));
        setBusca('');
        setExibindoArquivos(false);
        setErro('');
        setAvisosDeExportacao([]);
    }

    function selecionarGrupo(movimento, grupo) {
        setAssuntoSelecionado(grupo.id);
        setIdMovimento(movimento.id);
        setExpandidos(anterior => ({ ...anterior, [movimento.id]: true, [grupo.id]: true }));
        setExibindoArquivos(false);
        setBusca('');
        requestAnimationFrame(() =>
            requestAnimationFrame(() =>
                referenciasDosGrupos.current[grupo.id]?.scrollIntoView({ behavior: 'smooth', block: 'start' })
            )
        );
    }

    async function baixar() {
        setSalvando(true);
        setErro('');
        setAvisosDeExportacao([]);

        try {
            const resultado = await aoExportar({ caseId: casoAtivo?.id || null, edits: alteracoes });
            baixarMassa(resultado);
            setAvisosDeExportacao(resultado.warnings || []);
        } catch (excecao) {
            setErro(excecao.message || 'Não foi possível baixar a massa.');
        } finally {
            setSalvando(false);
        }
    }

    async function selecionarProduto(produto) {
        if (!produto) {
            return;
        }

        setSalvando(true);
        setErro('');

        try {
            await aoAlterarContexto(produto);
        } catch (excecao) {
            setErro(excecao.message);
        } finally {
            setSalvando(false);
        }
    }

    const gruposFiltrados = gruposDaMassa(movimentoAtivo)
        .map(grupo => ({
            ...grupo,
            fields: (grupo.fields || []).filter(
                campo =>
                    !busca ||
                    `${grupo.label} ${campo.label} ${campo.name} ${campo.path}`
                        .toLocaleLowerCase('pt-BR')
                        .includes(busca.toLocaleLowerCase('pt-BR'))
            )
        }))
        .filter(grupo => grupo.fields.length);

    function renderizarCampos(grupo) {
        const secoes = secoesDeCamposDaMassa(grupo, Boolean(busca));

        return (
            <>
                <div className="massa-fields-grid">{secoes.main.map(controle)}</div>
                {secoes.more.length > 0 && (
                    <details className="massa-more-fields">
                        <summary>Mais campos ({secoes.more.length})</summary>
                        <div className="massa-fields-grid">{secoes.more.map(controle)}</div>
                    </details>
                )}
            </>
        );
    }

    function controle(campo) {
        const formato = formatoDoValorDaMassa(campo, arquivos);
        const valorBruto = edicoes[campo.id] ?? campo.value ?? '';
        const valor = rascunhos[campo.id] ?? formatarValorComEscala(valorBruto, formato.digits);
        const isModificado = Object.hasOwn(edicoes, campo.id);

        return (
            <label
                className={'massa-field ' + (isModificado ? 'massa-field-modified' : '')}
                key={campo.id}
                title={campo.name || campo.path}
            >
                <span>
                    {campo.label || campo.name}
                    {formato.unit ? ` (${formato.unit})` : null}
                    {campo.fileCount > 1 && <small className="massa-field-scope">{campo.fileCount} arquivos</small>}
                    {isModificado && <span className="massa-change-dot" aria-label="Alterado" />}
                </span>
                <div className="massa-input-row">
                    <input
                        aria-label={campo.label || campo.name}
                        value={valor}
                        readOnly={!campo.editable || requerProduto}
                        disabled={isDesabilitado || requerProduto}
                        type="text"
                        inputMode={['number', 'decimal'].includes(campo.type) ? 'decimal' : undefined}
                        maxLength={!formato.digits ? campo.width || undefined : undefined}
                        aria-invalid={!!errosDeEntrada[campo.id]}
                        onChange={evento => {
                            const valorExibido = evento.target.value;
                            setRascunhos(anterior => ({ ...anterior, [campo.id]: valorExibido }));

                            try {
                                const origem = converterValorParaOrigem(valorExibido, formato.digits, campo.value);
                                setEdicoes(anterior => alterarCampoDaMassa(anterior, campo, origem));
                                setErrosDeEntrada(anterior => ({ ...anterior, [campo.id]: '' }));
                            } catch (excecao) {
                                setErrosDeEntrada(anterior => ({ ...anterior, [campo.id]: excecao.message }));
                            }
                        }}
                    />
                    {isModificado && (
                        <button
                            type="button"
                            disabled={isDesabilitado}
                            className="massa-undo-field"
                            aria-label={'Desfazer ' + (campo.label || campo.name)}
                            title="Desfazer alteração"
                            onClick={() => {
                                setRascunhos(anterior => ({ ...anterior, [campo.id]: undefined }));
                                setErrosDeEntrada(anterior => ({ ...anterior, [campo.id]: '' }));
                                setEdicoes(anterior => alterarCampoDaMassa(anterior, campo, campo.value ?? ''));
                            }}
                        >
                            ↶
                        </button>
                    )}
                </div>
                {errosDeEntrada[campo.id] && <small role="alert">{errosDeEntrada[campo.id]}</small>}
                {!campo.editable && <small>Somente leitura</small>}
            </label>
        );
    }

    return (
        <section className="massa-workspace" aria-label="Massa carregada">
            <div className="massa-toolbar">
                <div>
                    <h2>{isSelecionandoCaso ? 'Escolha a proposta' : casoAtivo?.label || 'Massa carregada'}</h2>
                    <p>
                        {casoAtivo?.product}
                        {isSelecionandoCaso ? ' · ' + casos.length + ' propostas' : ''}
                    </p>
                </div>
                <div className="massa-toolbar-actions">
                    {aoSair && (
                        <button disabled={isDesabilitado} className="secondary" onClick={aoSair}>
                            Outra massa
                        </button>
                    )}
                    <button
                        disabled={
                            isDesabilitado ||
                            !arquivos.length ||
                            isSelecionandoCaso ||
                            requerProduto ||
                            camposDaMassa(casoAtivo).some(campo => errosDeEntrada[campo.id])
                        }
                        className="primary"
                        onClick={baixar}
                    >
                        {isSalvando ? 'Preparando…' : 'Baixar massa'}
                    </button>
                </div>
            </div>
            {requerProduto && (
                <label className="massa-case-picker">
                    Produto desta vistoria
                    <select
                        aria-label="Produto desta vistoria"
                        disabled={isDesabilitado}
                        value=""
                        onChange={evento => selecionarProduto(evento.target.value)}
                    >
                        <option value="">Selecione</option>
                        {produtos
                            .filter(produto => produto.movements.includes('VISTORIA'))
                            .map(produto => (
                                <option key={produto.id} value={produto.id}>
                                    {produto.label}
                                </option>
                            ))}
                    </select>
                </label>
            )}
            {erro && (
                <div className="error" role="alert">
                    {erro}
                </div>
            )}
            {avisosDeExportacao.length > 0 && (
                <div className="massa-notices" role="status">
                    {avisosDeExportacao.map((aviso, indice) => (
                        <p key={indice}>{aviso}</p>
                    ))}
                </div>
            )}
            {isSelecionandoCaso ? (
                <div className="massa-proposal-picker">
                    <div className="massa-editor-heading">
                        <h3>Escolha a proposta</h3>
                        <span>
                            {casosVisiveis.length} de {casos.length}
                        </span>
                    </div>
                    <label>
                        Buscar proposta ou apólice
                        <input
                            type="search"
                            value={buscaDeCasos}
                            onChange={evento => setBuscaDeCasos(evento.target.value)}
                            placeholder="Número da proposta ou da apólice"
                        />
                    </label>
                    <div className="massa-proposal-table">
                        <table>
                            <thead>
                                <tr>
                                    <th>Proposta</th>
                                    <th>Apólice</th>
                                    <th>Movimentos</th>
                                    <th />
                                </tr>
                            </thead>
                            <tbody>
                                {casosVisiveis.map(candidato => (
                                    <tr key={candidato.id}>
                                        <td>
                                            {candidato.proposal || candidato.label || '—'}
                                            {edicoesDoCaso(candidato, edicoes).length > 0 && (
                                                <span className="massa-change-dot" aria-label="Alterado" />
                                            )}
                                        </td>
                                        <td>{candidato.policy || '—'}</td>
                                        <td>{candidato.movements?.length || 0}</td>
                                        <td>
                                            <button
                                                className="secondary"
                                                disabled={isDesabilitado}
                                                aria-label={
                                                    'Abrir proposta ' +
                                                    (candidato.proposal || candidato.label || candidato.id)
                                                }
                                                onClick={() => selecionarCaso(candidato.id)}
                                            >
                                                Abrir
                                            </button>
                                        </td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                        {!casosVisiveis.length && <p className="massa-empty">Nenhuma proposta encontrada.</p>}
                    </div>
                </div>
            ) : (
                <>
                    {casos.length > 1 && (
                        <div className="massa-case-navigation">
                            <button
                                disabled={isDesabilitado}
                                className="secondary"
                                onClick={() => setSelecionandoCaso(true)}
                            >
                                Trocar proposta
                            </button>
                            <span>
                                {casoAtivo?.proposal ? 'Proposta ' + casoAtivo.proposal : casoAtivo?.label}
                                {casoAtivo?.policy ? ' · Apólice ' + casoAtivo.policy : ''}
                            </span>
                        </div>
                    )}
                    <div className="massa-columns">
                        <nav className="massa-navigation" aria-label="Movimentos da massa">
                            <div className="massa-nav-heading">
                                Movimentos <span>{movimentos.length}</span>
                            </div>
                            {movimentos.map((movimento, indice) => (
                                <div
                                    className={
                                        'massa-movement ' +
                                        (movimentoAtivo?.id === movimento.id && !isExibindoArquivos ? 'is-active' : '')
                                    }
                                    key={movimento.id}
                                >
                                    <div className="massa-movement-heading">
                                        <button
                                            disabled={isDesabilitado}
                                            className="massa-movement-toggle"
                                            aria-label={
                                                (expandidos[movimento.id] ? 'Recolher ' : 'Expandir ') +
                                                (movimento.label || movimento.movement)
                                            }
                                            aria-expanded={!!expandidos[movimento.id]}
                                            onClick={() =>
                                                setExpandidos(anterior => ({
                                                    ...anterior,
                                                    [movimento.id]: !anterior[movimento.id]
                                                }))
                                            }
                                        >
                                            {expandidos[movimento.id] ? '⌄' : '›'}
                                        </button>
                                        <button
                                            disabled={isDesabilitado}
                                            className="massa-movement-select"
                                            onClick={() => {
                                                setIdMovimento(movimento.id);
                                                setExibindoArquivos(false);
                                                setBusca('');
                                                setExpandidos(anterior => ({ ...anterior, [movimento.id]: true }));
                                            }}
                                        >
                                            <span>
                                                {indice + 1}. {movimento.label || movimento.movement}
                                            </span>
                                            {hasAlteracoesNoMovimento(movimento) && (
                                                <span className="massa-change-dot" aria-label="Alterado" />
                                            )}
                                        </button>
                                    </div>
                                    {expandidos[movimento.id] && (
                                        <div className="massa-subjects">
                                            {gruposDaMassa(movimento)
                                                .filter(grupo => grupo.fields?.length)
                                                .map(grupo => (
                                                    <button
                                                        disabled={isDesabilitado}
                                                        key={grupo.id}
                                                        aria-current={
                                                            assuntoSelecionado === grupo.id ? 'true' : undefined
                                                        }
                                                        style={
                                                            assuntoSelecionado === grupo.id
                                                                ? { background: '#d9e8cf', fontWeight: 600 }
                                                                : undefined
                                                        }
                                                        onClick={() => selecionarGrupo(movimento, grupo)}
                                                    >
                                                        {grupo.label}
                                                    </button>
                                                ))}
                                        </div>
                                    )}
                                </div>
                            ))}
                            <button
                                disabled={isDesabilitado}
                                className={'massa-files-button ' + (isExibindoArquivos ? 'is-active' : '')}
                                onClick={() => setExibindoArquivos(true)}
                            >
                                Arquivos <span>{arquivosVisiveis.length}</span>
                            </button>
                        </nav>
                        <div className="massa-editor">
                            {isExibindoArquivos || !movimentoAtivo ? (
                                <>
                                    <div className="massa-editor-heading">
                                        <h3>Arquivos da massa</h3>
                                    </div>
                                    {arquivosVisiveis.length > 0 && (
                                        <>
                                            <label>
                                                Arquivo
                                                <select
                                                    value={arquivoSelecionado?.id || ''}
                                                    onChange={evento => setIdArquivo(evento.target.value)}
                                                >
                                                    {arquivosVisiveis.map(arquivo => (
                                                        <option key={arquivo.id} value={arquivo.id}>
                                                            {arquivo.name}
                                                        </option>
                                                    ))}
                                                </select>
                                            </label>
                                            <p className="massa-file-metadata">
                                                {arquivoSelecionado?.encoding} · {arquivoSelecionado?.format}
                                            </p>
                                            <pre className="preview">
                                                {decodificarArtefato(arquivoSelecionado).slice(0, 16000)}
                                            </pre>
                                        </>
                                    )}
                                </>
                            ) : (
                                <>
                                    <div className="massa-editor-heading">
                                        <div>
                                            <h3>{movimentoAtivo.label || movimentoAtivo.movement}</h3>
                                            <p>
                                                {(movimentoAtivo.files || [])
                                                    .map(id => arquivos.find(arquivo => arquivo.id === id)?.name)
                                                    .filter(Boolean)
                                                    .join(' · ')}
                                            </p>
                                        </div>
                                        {alteracoes.length > 0 && (
                                            <button
                                                disabled={isDesabilitado}
                                                className="secondary"
                                                onClick={() => {
                                                    setEdicoes(anterior => reverterCaso(casoAtivo, anterior));
                                                    setRascunhos({});
                                                    setErrosDeEntrada({});
                                                }}
                                            >
                                                Desfazer alterações ({alteracoes.length})
                                            </button>
                                        )}
                                    </div>
                                    <label className="massa-field-search">
                                        Buscar campo
                                        <input
                                            type="search"
                                            value={busca}
                                            onChange={evento => setBusca(evento.target.value)}
                                            placeholder="Nome do campo"
                                        />
                                    </label>
                                    {gruposFiltrados.map(grupo => (
                                        <details
                                            key={grupo.id}
                                            ref={elemento => {
                                                referenciasDosGrupos.current[grupo.id] = elemento;
                                            }}
                                            className="massa-business-group"
                                            open={busca ? true : !!expandidos[grupo.id]}
                                            onToggle={evento => {
                                                if (!busca) {
                                                    const isGrupoAberto = evento.currentTarget.open;

                                                    setExpandidos(anterior =>
                                                        anterior[grupo.id] === isGrupoAberto
                                                            ? anterior
                                                            : { ...anterior, [grupo.id]: isGrupoAberto }
                                                    );
                                                }
                                            }}
                                        >
                                            <summary>
                                                {grupo.label}
                                                <span>{grupo.fields.length}</span>
                                            </summary>
                                            {renderizarCampos(grupo)}
                                        </details>
                                    ))}
                                    {!gruposFiltrados.length && (
                                        <p className="massa-empty">
                                            {busca
                                                ? 'Nenhum campo encontrado.'
                                                : 'Nenhum campo disponível para este movimento.'}
                                        </p>
                                    )}
                                </>
                            )}
                        </div>
                    </div>
                </>
            )}
        </section>
    );
}
