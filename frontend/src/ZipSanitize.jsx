import AreaDeEnvio from './DropArea';
import React, { useState } from 'react';
import { diagnoseHdi as diagnosticarReferenciasHdi } from './hdiReferences.js';
import RevisaoDeReferencias from './ReferenceReview.jsx';
import {
    exportReviewedZip as exportarZipRevisado,
    sanitizeZip as sanitizarZip,
    sanitizedZipName as nomeDoZipSanitizado,
    inspectZip as inspecionarZip,
    loadProjectCatalog as carregarCatalogoDeProjetos,
    projectOptions as opcoesDeProjeto
} from './zipWorkflow.js';

function baixar(nome, conteudo, tipo) {
    const url = URL.createObjectURL(new Blob([conteudo], { type: tipo }));
    const link = document.createElement('a');

    link.href = url;
    link.download = nome;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function baixarZip(resultado) {
    baixar(
        resultado.name,
        Uint8Array.from(atob(resultado.contentBase64), caractere => caractere.charCodeAt(0)),
        'application/zip'
    );
}

export default function SanitizacaoDeZip() {
    const [etapa, setEtapa] = useState('');
    const [erro, setErro] = useState('');
    const [resultado, setResultado] = useState(null);
    const [pendente, setPendente] = useState(null);
    const [projetos, setProjetos] = useState({});
    const [revisao, setRevisao] = useState(null);

    function concluir(sanitizado, nome) {
        const { workspace: areaDeTrabalho, ...zip } = sanitizado;
        const dados = { ...zip, name: nomeDoZipSanitizado(nome) };
        const pares = areaDeTrabalho ? diagnosticarReferenciasHdi(areaDeTrabalho) : [];

        setPendente(null);
        if (pares.length) {
            const avisos = [...(areaDeTrabalho.warnings || []), ...(dados.warnings || [])];
            setRevisao({ workspace: { ...areaDeTrabalho, warnings: avisos }, pairs: pares, data: dados });

            return;
        }

        setResultado(dados);
        baixarZip(dados);
    }

    async function sanitizar(conteudoBase64, inventario, escolhas = []) {
        const sanitizado = await sanitizarZip(conteudoBase64, fetch, setEtapa, escolhas, inventario);
        concluir(sanitizado, pendente.name);
    }

    async function selecionar(arquivo) {
        setEtapa('Lendo ZIP…');
        setErro('');
        setResultado(null);
        setPendente(null);
        setProjetos({});

        try {
            const conteudoBase64 = await new Promise((resolver, rejeitar) => {
                const leitor = new FileReader();
                leitor.onload = () => resolver(leitor.result.split(',')[1]);
                leitor.onerror = () => rejeitar(Error('Não foi possível ler o ZIP.'));
                leitor.readAsDataURL(arquivo);
            });
            const inventario = await inspecionarZip(conteudoBase64, fetch, setEtapa);
            const json = inventario.entries.filter(entradaAtual => entradaAtual.format === 'JSON');
            const catalogo = json.length ? await carregarCatalogoDeProjetos() : null;
            const opcoes = json.filter(entradaAtual => opcoesDeProjeto(catalogo, entradaAtual.contract).length);

            if (opcoes.length) {
                setPendente({
                    contentBase64: conteudoBase64,
                    inventory: inventario,
                    options: opcoes,
                    catalog: catalogo,
                    name: arquivo.name
                });

                return;
            }

            const sanitizado = await sanitizarZip(conteudoBase64, fetch, setEtapa, [], inventario);

            concluir(sanitizado, arquivo.name);
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        } finally {
            setEtapa('');
        }
    }

    async function confirmar() {
        if (!pendente) {
            return;
        }

        setErro('');

        try {
            await sanitizar(
                pendente.contentBase64,
                pendente.inventory,
                Object.entries(projetos)
                    .filter(([, projeto]) => projeto)
                    .map(([indice, projeto]) => ({ index: Number(indice), project: projeto }))
            );
        } catch (erroCapturado) {
            setErro(erroCapturado.message);
        } finally {
            setEtapa('');
        }
    }

    function baixarRelatorio() {
        const { partial: isParcial, report: relatorioDeAlteracoes, edits: edicoes, warnings: avisos } = resultado;

        baixar(
            'relatorio-sanitizacao.json',
            JSON.stringify(
                {
                    partial: isParcial,
                    entries: resultado.entries.map(({ index: indice, action: acao }) => ({
                        index: indice,
                        action: acao
                    })),
                    report: relatorioDeAlteracoes,
                    edits: edicoes,
                    warnings: avisos
                },
                null,
                2
            ),
            'application/json'
        );
    }

    return (
        <section className="upload-body" aria-label="Sanitização de ZIP">
            {revisao ? (
                <RevisaoDeReferencias
                    workspace={revisao.workspace}
                    pairs={revisao.pairs}
                    onExport={({ edits: edicoes }) => exportarZipRevisado(revisao.workspace, edicoes)}
                    onCancel={() => setRevisao(null)}
                    onKeep={() => {
                        setResultado(revisao.data);
                        baixarZip(revisao.data);
                        setRevisao(null);
                    }}
                />
            ) : (
                <AreaDeEnvio zip stage={etapa} select={selecionar} />
            )}
            <p role="status" aria-live="polite">
                {etapa || (!erro && resultado ? 'ZIP processado. Download iniciado.' : '')}
            </p>
            {pendente && (
                <div className="form-grid">
                    {pendente.options.map(entradaAtual => (
                        <label key={entradaAtual.index}>
                            Entrada {entradaAtual.index} · Projeto
                            <select
                                value={projetos[entradaAtual.index] || ''}
                                disabled={Boolean(etapa)}
                                onChange={evento =>
                                    setProjetos(atual => ({ ...atual, [entradaAtual.index]: evento.target.value }))
                                }
                            >
                                <option value="">Automático</option>
                                {opcoesDeProjeto(pendente.catalog, entradaAtual.contract).map(projetoDisponivel => (
                                    <option key={projetoDisponivel} value={projetoDisponivel}>
                                        {projetoDisponivel}
                                    </option>
                                ))}
                            </select>
                        </label>
                    ))}
                    <div>
                        <button disabled={Boolean(etapa)} onClick={confirmar}>
                            Sanitizar ZIP
                        </button>
                        <button
                            className="secondary"
                            disabled={Boolean(etapa)}
                            onClick={() => {
                                setPendente(null);
                                setProjetos({});
                                setErro('');
                            }}
                        >
                            Cancelar
                        </button>
                    </div>
                </div>
            )}
            {erro && (
                <div className="error" role="alert">
                    <strong>Sanitização não concluída</strong>
                    <p style={{ whiteSpace: 'pre-line' }}>{erro}</p>
                </div>
            )}
            {resultado && (
                <>
                    <p role="status">
                        {resultado.entries.filter(entradaAtual => entradaAtual.action === 'SANITIZED').length} arquivos
                        sanitizados · {resultado.entries.filter(entradaAtual => entradaAtual.action === 'EMPTY').length}{' '}
                        vazios.
                    </p>
                    <button onClick={() => baixarZip(resultado)}>Baixar ZIP novamente</button>
                    <details>
                        <summary>Relatório de sanitização</summary>
                        <p>
                            {resultado.entries.length} arquivos processados. {(resultado.edits || []).length} trechos
                            alterados.
                        </p>
                        <button onClick={baixarRelatorio}>Baixar relatório</button>
                        <ul>
                            {(resultado.warnings || []).map((aviso, indiceItem) => (
                                <li key={indiceItem}>{aviso}</li>
                            ))}
                        </ul>
                    </details>
                </>
            )}
        </section>
    );
}
