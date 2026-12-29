import React, { useState } from 'react';
import { AlertTriangle, CheckCircle, Download } from 'lucide-react';
import { planReferences as planejarReferencias, validateCopy as validarCopia } from './hdiReferences.js';
import { downloadWorkspace as baixarMassa } from './massaWorkspace.js';
import './referenceReview.css';

function obterSugestoes(par) {
    return Object.fromEntries(par.refs.map(referencia => [referencia.key, referencia.suggested]));
}

function mascararValor(valor) {
    return valor ? '••••' + (valor.length > 4 ? valor.slice(-4) : '') : 'Ausente';
}

export default function RevisaoDeReferencias({
    workspace: areaDeTrabalho,
    pairs: pares,
    onKeep: aoManter,
    onCancel: aoCancelar,
    onExport: aoExportar,
    busy: isProcessando
}) {
    const [indiceDoPar, setIndiceDoPar] = useState(0);
    const par = pares[indiceDoPar];
    const [valores, setValores] = useState(() => obterSugestoes(par));
    const [passo, setPasso] = useState('inspect');
    const [alteracoes, setAlteracoes] = useState([]);
    const [erro, setErro] = useState('');
    const [isSalvando, setSalvando] = useState(false);
    const [copia, setCopia] = useState(null);
    const [isValorVisivel, setValorVisivel] = useState(false);
    const isDesabilitado = isSalvando || isProcessando;
    const divergenciasPendentes = par.refs.filter(referencia =>
        referencia.options.some(
            opcao => referencia.normalize(opcao.value) !== referencia.normalize(valores[referencia.key])
        )
    );

    function visualizarAlteracoes(proximo) {
        setErro('');

        try {
            setAlteracoes(planejarReferencias(par, proximo));
            setValores(proximo);
            setPasso('preview');
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        }
    }

    async function prepararCopia() {
        setSalvando(true);
        setErro('');

        try {
            const edicoes = alteracoes.map(({ fieldId: idCampo, value: valor }) => ({
                fieldId: idCampo,
                value: valor
            }));

            // O par pode cruzar casos. Sem filtro de caso, a cópia inclui todas as entradas sanitizadas.
            const resultado = await aoExportar({ caseId: null, edits: edicoes });

            validarCopia(areaDeTrabalho, resultado, alteracoes);
            setCopia(resultado);
            setPasso('ready');
        } catch (erroCapturado) {
            setErro(erroCapturado.message || 'Não foi possível validar a cópia.');
        } finally {
            setSalvando(false);
        }
    }

    function baixarRelatorio() {
        const relatorio = {
            arquivos: par.count,
            alteracoes: alteracoes.map(({ index: indice, field: campo }) => ({ entrada: indice, campo: campo.name })),
            divergenciasComEvidencias: divergenciasPendentes.map(referencia => referencia.label),
            outrosParesSemRevisao: pares.length - 1
        };
        const url = URL.createObjectURL(new Blob([JSON.stringify(relatorio, null, 2)], { type: 'application/json' }));
        const link = document.createElement('a');

        link.href = url;
        link.download = 'relatorio-referencias.json';
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    function gerarReferencias() {
        const numeros = crypto.getRandomValues(new Uint32Array(2));
        const referenciasGeradas = {
            calc: '8' + String(numeros[0]).padStart(14, '0'),
            group: crypto.randomUUID(),
            proposal: '9' + String(numeros[1]).padStart(11, '0')
        };

        setValores(
            Object.fromEntries(
                par.refs.map(referencia => [
                    referencia.key,
                    referencia.options.length ? valores[referencia.key] : referenciasGeradas[referencia.key]
                ])
            )
        );
        setErro('');
    }

    const isPronto = passo === 'ready';
    const isRevisando = passo === 'preview' || isPronto;
    const avisos = [...new Set([...(areaDeTrabalho.warnings || []), ...(isPronto ? copia.warnings || [] : [])])];

    return (
        <section className="reference-review" aria-labelledby="reference-title">
            <header>
                {isPronto ? <CheckCircle size={22} /> : <AlertTriangle size={22} />}
                <h2 id="reference-title">
                    {isPronto
                        ? 'Cópia conferida'
                        : isRevisando
                          ? 'Prévia das alterações'
                          : 'Referências divergentes na massa HDI'}
                </h2>
            </header>
            {avisos.length > 0 && (
                <details>
                    <summary>Avisos do lote ({avisos.length})</summary>
                    <ul>
                        {avisos.map((aviso, indice) => (
                            <li key={indice}>{aviso}</li>
                        ))}
                    </ul>
                </details>
            )}
            {!isRevisando && (
                <>
                    <p>A proposta pode buscar outra cotação ou perder o vínculo com a vistoria e o crivo.</p>
                    {pares.length > 1 && (
                        <label>
                            Par para revisão
                            <select
                                disabled={isDesabilitado}
                                value={indiceDoPar}
                                onChange={evento => {
                                    const indice = Number(evento.target.value);
                                    setIndiceDoPar(indice);
                                    setValores(obterSugestoes(pares[indice]));
                                    setErro('');
                                }}
                            >
                                {pares.map((item, indiceItem) => (
                                    <option value={indiceItem} key={indiceItem}>
                                        Cotação {item.quote.index} · Proposta {item.proposal.index}
                                    </option>
                                ))}
                            </select>
                        </label>
                    )}
                    <div className="reference-table">
                        <table>
                            <thead>
                                <tr>
                                    <th>Referência</th>
                                    <th>Cotação · {par.quote.index}</th>
                                    <th>Proposta · {par.proposal.index}</th>
                                    <th>Conferência</th>
                                </tr>
                            </thead>
                            <tbody>
                                {par.refs.map(referencia => (
                                    <tr key={referencia.key}>
                                        <th>{referencia.label}</th>
                                        <td>
                                            {referencia.key === 'proposal'
                                                ? '—'
                                                : mascararValor(par.quote[referencia.key]?.value)}
                                        </td>
                                        <td>{mascararValor(par.proposal[referencia.key]?.value)}</td>
                                        <td className={referencia.mismatch ? 'reference-alert' : ''}>
                                            {referencia.mismatch ? 'Divergente' : 'Consistente'}
                                            {referencia.options.map(opcaoAtual => (
                                                <small key={opcaoAtual.label}>
                                                    {opcaoAtual.label} · {mascararValor(opcaoAtual.value)}
                                                </small>
                                            ))}
                                        </td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                    {par.ambiguous && (
                        <p className="reference-alert">
                            Vínculo ambíguo. Confira as entradas e escolha os valores manualmente.
                        </p>
                    )}
                    {passo === 'manual' && (
                        <div className="reference-inputs">
                            {par.refs.map(referencia => (
                                <label key={referencia.key}>
                                    {referencia.label}
                                    <input
                                        value={valores[referencia.key]}
                                        disabled={isDesabilitado}
                                        autoComplete="off"
                                        onChange={evento =>
                                            setValores({ ...valores, [referencia.key]: evento.target.value })
                                        }
                                    />
                                    <select
                                        aria-label={'Origem de ' + referencia.label}
                                        disabled={isDesabilitado}
                                        value=""
                                        onChange={evento =>
                                            setValores({ ...valores, [referencia.key]: evento.target.value })
                                        }
                                    >
                                        <option value="" disabled>
                                            Usar valor de uma entrada
                                        </option>
                                        {referencia.targets.map(campoAtual => (
                                            <option key={campoAtual.id} value={campoAtual.value}>
                                                {campoAtual.id.startsWith(par.quote.file.id + ':')
                                                    ? 'Cotação'
                                                    : 'Proposta'}{' '}
                                                · {mascararValor(campoAtual.value)}
                                            </option>
                                        ))}
                                        {referencia.options.map(opcaoAtual => (
                                            <option key={opcaoAtual.label} value={opcaoAtual.value}>
                                                {opcaoAtual.label} · {mascararValor(opcaoAtual.value)}
                                            </option>
                                        ))}
                                    </select>
                                </label>
                            ))}
                        </div>
                    )}
                    {passo === 'manual' && par.refs.some(referencia => !referencia.options.length) && (
                        <button className="secondary" disabled={isDesabilitado} onClick={gerarReferencias}>
                            Gerar referências fictícias sem retorno associado
                        </button>
                    )}
                </>
            )}
            {isRevisando && (
                <>
                    <p>O ZIP inclui os {par.count} arquivos sanitizados. A correção abrange o par selecionado.</p>
                    <button className="secondary" onClick={() => setValorVisivel(!isValorVisivel)}>
                        {isValorVisivel ? 'Ocultar valores' : 'Mostrar valores'}
                    </button>
                    <div className="reference-table">
                        <table>
                            <thead>
                                <tr>
                                    <th>Entrada</th>
                                    <th>Campo</th>
                                    <th>Atual</th>
                                    <th>Novo</th>
                                </tr>
                            </thead>
                            <tbody>
                                {alteracoes.map(({ fieldId: idCampo, field: campo, value: valor, index: indice }) => (
                                    <tr key={idCampo}>
                                        <td>{indice}</td>
                                        <th>{campo.name}</th>
                                        <td>{isValorVisivel ? campo.value : mascararValor(campo.value)}</td>
                                        <td>{isValorVisivel ? valor : mascararValor(valor)}</td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                    {divergenciasPendentes.length > 0 && (
                        <p className="reference-alert" role="alert">
                            Ainda há diferenças com outras entradas em{' '}
                            {divergenciasPendentes.map(referenciaAtual => referenciaAtual.label).join(', ')}.
                        </p>
                    )}
                    {pares.length > 1 && (
                        <p>Outros pares precisam de revisão. Confira a cópia antes de reutilizá-la.</p>
                    )}
                    {isPronto && (
                        <p role="status">As {alteracoes.length} alterações foram conferidas nos arquivos de saída.</p>
                    )}
                </>
            )}
            {erro && (
                <p role="alert" className="error">
                    {erro}
                </p>
            )}
            <div className="reference-actions">
                {passo === 'inspect' && (
                    <button
                        disabled={isDesabilitado || par.ambiguous}
                        onClick={() => visualizarAlteracoes(obterSugestoes(par))}
                    >
                        Corrigir automaticamente
                    </button>
                )}
                {passo === 'manual' ? (
                    <button disabled={isDesabilitado} onClick={() => visualizarAlteracoes(valores)}>
                        Ver prévia
                    </button>
                ) : (
                    <button
                        className="secondary"
                        disabled={isDesabilitado}
                        onClick={() => {
                            setErro('');
                            setPasso('manual');
                        }}
                    >
                        Revisar manualmente
                    </button>
                )}
                {passo === 'preview' && (
                    <button disabled={isDesabilitado} onClick={prepararCopia}>
                        {isSalvando ? 'Conferindo…' : 'Aplicar e validar cópia'}
                    </button>
                )}
                {isPronto && (
                    <>
                        <button
                            disabled={isDesabilitado}
                            onClick={() => baixarMassa({ ...copia, name: 'massa-reconstruida.zip' })}
                        >
                            <Download size={16} /> Baixar cópia
                        </button>
                        <button disabled={isDesabilitado} className="secondary" onClick={baixarRelatorio}>
                            Baixar relatório
                        </button>
                    </>
                )}
                <button disabled={isDesabilitado} className="secondary" onClick={aoManter}>
                    Manter referências originais
                </button>
                <button disabled={isDesabilitado} className="secondary" onClick={aoCancelar}>
                    Cancelar
                </button>
            </div>
        </section>
    );
}
