import React, { useState } from 'react';
import { Upload, FileText, Download } from 'lucide-react';
import './journeyLab.css';

async function ler(arquivo) {
    return new Promise((resolver, rejeitar) => {
        const leitor = new FileReader();
        leitor.onload = () => resolver(leitor.result.split(',')[1]);
        leitor.onerror = () => rejeitar(Error('Não foi possível ler a massa.'));
        leitor.readAsDataURL(arquivo);
    });
}

const isSuportado = entrada =>
    entrada.format === 'EMPTY' ||
    (Boolean(entrada.encoding) &&
        ['XML', 'JSON', 'BATCH', 'TEXT'].includes(entrada.format) &&
        (entrada.format === 'XML' || Boolean(entrada.contract || entrada.layout || entrada.candidates?.length)));

export default function CarregamentoDeCenario({
    busy: isProcessando,
    onLoad: aoCarregar,
    onInspect: aoInspecionar,
    onFileInspect: aoInspecionarArquivo,
    summary: resumo,
    audit: relatorio
}) {
    const [pendente, setPendente] = useState(null);
    const [indicesSelecionados, setIndicesSelecionados] = useState([]);
    const [grupo, setGrupo] = useState('');
    const [escolhas, setEscolhas] = useState({});
    const [isInspecionando, setInspecionando] = useState(false);
    const [erro, setErro] = useState('');

    async function inspecionar(evento) {
        const arquivos = Array.from(evento.target.files);
        evento.target.value = '';
        if (!arquivos.length) {
            return;
        }

        setErro('');
        setInspecionando(true);

        try {
            const arquivosZip = arquivos.filter(arquivo => /\.zip$/i.test(arquivo.name));
            if (arquivosZip.length && (arquivosZip.length !== 1 || arquivos.length !== 1)) {
                throw Error('Selecione um ZIP ou os arquivos separados.');
            }

            let requisicao;
            let entradas;
            const isZip = Boolean(arquivosZip.length);

            if (isZip) {
                requisicao = { zipBase64: await ler(arquivosZip[0]) };

                const inventario = await aoInspecionar(requisicao);

                if (inventario.manifest) {
                    await aoCarregar(async () => ({ ...requisicao, product: null }));
                    return;
                }

                entradas = inventario.entries;
            } else {
                requisicao = {
                    files: await Promise.all(
                        arquivos.map(async arquivo => ({ name: arquivo.name, contentBase64: await ler(arquivo) }))
                    )
                };
                // A seleção usa índices iniciados em 1, inclusive quando os arquivos chegam fora de um ZIP.
                entradas = await Promise.all(
                    requisicao.files.map(async (arquivo, indiceItem) => ({
                        ...(await aoInspecionarArquivo(arquivo)),
                        index: indiceItem + 1,
                        path: arquivo.name
                    }))
                );
                if (entradas.some(entrada => !isSuportado(entrada))) {
                    throw Error('Há arquivos sem contrato de sanitização. Selecione arquivos suportados.');
                }
                if (entradas.every(entrada => (entrada.candidates || []).length <= 1)) {
                    await aoCarregar(async () => requisicao);
                    return;
                }
            }

            setGrupo('');
            setEscolhas({});
            setPendente({ request: requisicao, entries: entradas, isZip });
            setIndicesSelecionados(entradas.filter(isSuportado).map(entrada => entrada.index));
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        } finally {
            setInspecionando(false);
        }
    }

    async function confirmar() {
        const entradas = pendente.entries
            .filter(entrada => indicesSelecionados.includes(entrada.index) && (entrada.candidates || []).length > 1)
            .map(entrada => ({
                index: entrada.index,
                [entrada.format === 'BATCH' ? 'layout' : 'contract']: escolhas[entrada.index]
            }));

        await aoCarregar(async () => ({
            ...pendente.request,
            ...(pendente.isZip ? { selectedEntries: indicesSelecionados, excludeOthers: true } : {}),
            entries: entradas
        }));
    }

    function relatorioDeAlteracoes() {
        const url = URL.createObjectURL(new Blob([JSON.stringify(relatorio, null, 2)], { type: 'application/json' }));
        const link = document.createElement('a');

        link.href = url;
        link.download = 'relatorio-importacao.json';
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    const divergenciasPendentes = pendente?.entries.some(
        entrada =>
            indicesSelecionados.includes(entrada.index) &&
            (entrada.candidates || []).length > 1 &&
            !escolhas[entrada.index]
    );
    const grupos = [...new Set(pendente?.entries.map(entrada => entrada.group).filter(Boolean) || [])];

    return (
        <>
            <div className="scenario-load">
                <label className="secondary load-button">
                    <Upload size={16} /> Carregar massa
                    <input
                        aria-label="Carregar massa"
                        type="file"
                        accept=".zip,.xml,.json,.txt"
                        multiple
                        disabled={isProcessando || isInspecionando}
                        onChange={inspecionar}
                    />
                </label>
                {resumo && <span role="status">{resumo}</span>}
            </div>
            {erro && (
                <p role="alert" className="error">
                    {erro}
                </p>
            )}
            {pendente && (
                <section className="import-selection">
                    <h2>
                        <FileText size={18} /> Arquivos da massa
                    </h2>
                    {pendente.isZip && <p>Arquivos desmarcados não serão carregados.</p>}
                    {grupos.length > 1 && (
                        <label>
                            Jornada
                            <select
                                aria-label="Jornada do ZIP"
                                value={grupo}
                                onChange={evento => {
                                    setGrupo(evento.target.value);
                                    setIndicesSelecionados(
                                        pendente.entries
                                            .filter(
                                                entrada =>
                                                    isSuportado(entrada) &&
                                                    (!evento.target.value ||
                                                        !entrada.group ||
                                                        String(entrada.group) === evento.target.value)
                                            )
                                            .map(entrada => entrada.index)
                                    );
                                }}
                            >
                                <option value="">Todas as jornadas</option>
                                {grupos.map((valor, indiceItem) => (
                                    <option key={valor} value={valor}>
                                        Cenário {indiceItem + 1}
                                    </option>
                                ))}
                            </select>
                        </label>
                    )}
                    <div className="import-entry-list">
                        {pendente.entries.map(entrada => (
                            <div key={entrada.index}>
                                <label>
                                    <input
                                        type="checkbox"
                                        checked={indicesSelecionados.includes(entrada.index)}
                                        disabled={isProcessando || !pendente.isZip || !isSuportado(entrada)}
                                        onChange={() =>
                                            setIndicesSelecionados(anterior =>
                                                anterior.includes(entrada.index)
                                                    ? anterior.filter(indiceItem => indiceItem !== entrada.index)
                                                    : [...anterior, entrada.index]
                                            )
                                        }
                                    />
                                    <span>
                                        {entrada.path}
                                        <small>
                                            {entrada.step != null ? 'Passo ' + entrada.step + ' · ' : ''}
                                            {entrada.reason || entrada.format}
                                        </small>
                                    </span>
                                </label>
                                {indicesSelecionados.includes(entrada.index) &&
                                    (entrada.candidates || []).length > 1 && (
                                        <label>
                                            Contrato de {entrada.path}
                                            <select
                                                aria-label={'Contrato de ' + entrada.path}
                                                value={escolhas[entrada.index] || ''}
                                                onChange={evento =>
                                                    setEscolhas(anterior => ({
                                                        ...anterior,
                                                        [entrada.index]: evento.target.value
                                                    }))
                                                }
                                            >
                                                <option value="">Selecione…</option>
                                                {entrada.candidates.map(candidato => (
                                                    <option key={candidato} value={candidato}>
                                                        {candidato}
                                                    </option>
                                                ))}
                                            </select>
                                        </label>
                                    )}
                            </div>
                        ))}
                    </div>
                    <div className="actions">
                        <button
                            disabled={isProcessando || !indicesSelecionados.length || divergenciasPendentes}
                            onClick={confirmar}
                        >
                            {pendente.isZip ? 'Carregar selecionados' : 'Carregar arquivos'}
                        </button>
                        <button className="secondary" disabled={isProcessando} onClick={() => setPendente(null)}>
                            Cancelar
                        </button>
                    </div>
                </section>
            )}
            {relatorio && (
                <details className="import-audit">
                    <summary>Sanitização da massa</summary>
                    {relatorio.warnings?.map((aviso, indice) => (
                        <p key={indice}>{aviso}</p>
                    ))}
                    <button onClick={relatorioDeAlteracoes}>
                        <Download size={15} /> Baixar relatório
                    </button>
                </details>
            )}
        </>
    );
}
