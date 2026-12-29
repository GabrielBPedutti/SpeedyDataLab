import AreaDeEnvio from './DropArea';
import React, { useState } from 'react';
import {
    loadProjectCatalog as carregarCatalogoDeProjetos,
    projectOptions as opcoesDeProjeto,
    fileInspectionError as erroDeInspecaoDeArquivo
} from './zipWorkflow.js';

function baixar(nome, bytes, tipo) {
    const url = URL.createObjectURL(new Blob([bytes], { type: tipo }));
    const link = document.createElement('a');

    link.href = url;
    link.download = nome;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function baixarArquivo(arquivo) {
    const nome = arquivo.name.replace(/.*[/\\]/, '');

    baixar(
        nome,
        Uint8Array.from(atob(arquivo.contentBase64), caractere => caractere.charCodeAt(0)),
        'application/octet-stream'
    );
}

function ler(arquivo) {
    return new Promise((resolver, rejeitar) => {
        const leitor = new FileReader();
        leitor.onload = () => resolver(leitor.result.split(',')[1]);
        leitor.onerror = () => rejeitar(Error('Não foi possível ler o arquivo.'));
        leitor.readAsDataURL(arquivo);
    });
}

function rotuloDoCandidato(candidato) {
    return candidato
        .replace(/-TProcesso$/, ' · Proposta (envio)')
        .replace(/-TProcessamentoTipado\d+Apolice$/, ' · Apólice / DOC')
        .replace(/-TProcessamentoTipado\d+PropostasRecusadas$/, ' · Recusa')
        .replace(/-TProcessamentoTipado\d+ParcelaComissao$/, ' · Parcela ou comissão')
        .replace(/-TProcessamentoTipado\d+Parcela$/, ' · Parcela')
        .replace(/-TProcessamentoTipado\d+Comissao$/, ' · Comissão');
}

async function enviarRequisicao(caminho, corpo) {
    const resposta = await fetch(caminho, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(corpo)
    });
    let dados;

    try {
        dados = await resposta.json();
    } catch {
        throw Error('Não foi possível processar o arquivo.');
    }
    if (!resposta.ok) {
        throw Error(dados.error || dados.message || 'Não foi possível sanitizar o arquivo.');
    }

    return dados;
}

export default function SanitizacaoDeArquivo() {
    const [etapa, setEtapa] = useState('');
    const [erro, setErro] = useState('');
    const [resultado, setResultado] = useState(null);
    const [pendente, setPendente] = useState(null);
    const [escolha, setEscolha] = useState('');
    const [catalogo, setCatalogo] = useState(null);
    const [projeto, setProjeto] = useState('');

    async function sanitizar(entradaOriginal, entrada, selecionado, projetoSelecionado) {
        setEtapa('Sanitizando arquivo…');

        const corpo = { ...entradaOriginal };

        if (selecionado) {
            corpo[entrada.format === 'BATCH' ? 'layout' : 'contract'] = selecionado;
        }
        if (projetoSelecionado) {
            corpo.project = projetoSelecionado;
        }

        const dados = await enviarRequisicao('/api/sanitize/file', corpo);

        if (
            dados.files?.length !== 1 ||
            typeof dados.files[0].contentBase64 !== 'string' ||
            typeof dados.files[0].name !== 'string' ||
            !dados.files[0].name
        ) {
            throw Error('O serviço não retornou um arquivo sanitizado.');
        }

        const sanitizado = dados.files[0];

        // Decodifique antes de trocar o resultado para preservar a última saída em caso de resposta inválida.
        atob(sanitizado.contentBase64);
        setResultado(dados);
        setPendente(null);
        setEscolha('');
        baixarArquivo(sanitizado);
    }

    async function selecionar(arquivo) {
        setEtapa('Lendo arquivo…');
        setErro('');
        setPendente(null);
        setEscolha('');
        setProjeto('');
        setCatalogo(null);

        try {
            const entradaOriginal = { name: arquivo.name, contentBase64: await ler(arquivo) };
            setEtapa('Verificando arquivo…');

            const inspecionado = await enviarRequisicao('/api/sanitize/file/inspect', entradaOriginal);
            const entrada = inspecionado.entry || inspecionado;
            const erroDeInspecao = erroDeInspecaoDeArquivo(entrada);

            if (erroDeInspecao) {
                throw Error(erroDeInspecao);
            }

            let regras = null;

            if (entrada.format === 'JSON') {
                regras = await carregarCatalogoDeProjetos();
                setCatalogo(regras);
            }

            const isMultiplo = (entrada.candidates || []).length > 1;

            if (isMultiplo || opcoesDeProjeto(regras, entrada.contract || entrada.candidates?.[0]).length) {
                setPendente({ input: entradaOriginal, entry: entrada, multiple: isMultiplo });
                if (!isMultiplo) {
                    setEscolha(entrada.contract || entrada.candidates?.[0] || '');
                }

                return;
            }

            await sanitizar(entradaOriginal, entrada);
        } catch (erroCapturado) {
            setErro(erroCapturado.message || 'Não foi possível sanitizar o arquivo.');
        } finally {
            setEtapa('');
        }
    }

    async function confirmar() {
        if (!pendente || (pendente.multiple && !escolha)) {
            return;
        }

        setErro('');

        try {
            await sanitizar(pendente.input, pendente.entry, pendente.multiple ? escolha : null, projeto);
        } catch (erroCapturado) {
            setErro(erroCapturado.message || 'Não foi possível sanitizar o arquivo.');
        } finally {
            setEtapa('');
        }
    }

    function baixarRelatorio() {
        const { format: formato, encoding: codificacao, contract: contrato, layout } = resultado.files[0];

        baixar(
            'relatorio-sanitizacao.json',
            JSON.stringify(
                {
                    format: formato,
                    encoding: codificacao,
                    contract: contrato,
                    layout,
                    report: resultado.report || [],
                    warnings: resultado.warnings || []
                },
                null,
                2
            ),
            'application/json'
        );
    }

    return (
        <section className="upload-body" aria-label="Sanitização de arquivo">
            <AreaDeEnvio stage={etapa} select={selecionar} />
            <p role="status" aria-live="polite">
                {etapa ||
                    (pendente
                        ? 'Revise as opções de sanitização.'
                        : !erro && resultado
                          ? 'Arquivo sanitizado. Download iniciado.'
                          : '')}
            </p>
            {pendente && (
                <div className="form-grid">
                    {pendente.multiple && (
                        <label>
                            {pendente.entry.format === 'BATCH' ? 'Layout do arquivo' : 'Contrato do arquivo'}
                            <select
                                aria-label={
                                    pendente.entry.format === 'BATCH' ? 'Layout do arquivo' : 'Contrato do arquivo'
                                }
                                title={escolha || undefined}
                                disabled={Boolean(etapa)}
                                value={escolha}
                                onChange={evento => {
                                    setEscolha(evento.target.value);
                                    setProjeto('');
                                }}
                            >
                                <option value="">Selecione…</option>
                                {pendente.entry.candidates.map(candidato => (
                                    <option key={candidato} value={candidato} title={candidato}>
                                        {rotuloDoCandidato(candidato)}
                                    </option>
                                ))}
                            </select>
                        </label>
                    )}
                    {pendente.entry.format === 'JSON' && opcoesDeProjeto(catalogo, escolha).length > 0 && (
                        <label>
                            Projeto
                            <select
                                value={projeto}
                                disabled={Boolean(etapa)}
                                onChange={evento => setProjeto(evento.target.value)}
                            >
                                <option value="">Automático</option>
                                {opcoesDeProjeto(catalogo, escolha).map(projetoDisponivel => (
                                    <option key={projetoDisponivel} value={projetoDisponivel}>
                                        {projetoDisponivel}
                                    </option>
                                ))}
                            </select>
                        </label>
                    )}
                    <div>
                        <button disabled={(pendente.multiple && !escolha) || Boolean(etapa)} onClick={confirmar}>
                            Sanitizar arquivo
                        </button>
                        <button
                            className="secondary"
                            disabled={Boolean(etapa)}
                            onClick={() => {
                                setPendente(null);
                                setEscolha('');
                                setProjeto('');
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
                    <p>{erro}</p>
                    {resultado && <p>O resultado anterior continua disponível.</p>}
                </div>
            )}
            {resultado && (
                <>
                    <p>
                        <strong>{erro || pendente ? 'Último arquivo sanitizado' : 'Arquivo sanitizado'}</strong> ·{' '}
                        {['BATCH', 'TEXT', 'EMPTY'].includes(resultado.files[0].format)
                            ? 'TXT'
                            : resultado.files[0].format}{' '}
                        · {resultado.files[0].encoding}
                    </p>
                    <p className="hint">Sanitização seletiva. Confira o relatório e os avisos antes de compartilhar.</p>
                    <button disabled={Boolean(etapa)} onClick={() => baixarArquivo(resultado.files[0])}>
                        Baixar arquivo novamente
                    </button>
                    <details>
                        <summary>Relatório de sanitização</summary>
                        <p>
                            {
                                (resultado.report || []).filter(alteracao =>
                                    ['REPLACE', 'CLEAR'].includes(alteracao.action)
                                ).length
                            }{' '}
                            campos com substituição ou remoção.
                        </p>
                        <button disabled={Boolean(etapa)} onClick={baixarRelatorio}>
                            Baixar relatório
                        </button>
                        <ul>
                            {(resultado.warnings || []).map((aviso, indice) => (
                                <li key={indice}>{aviso}</li>
                            ))}
                        </ul>
                    </details>
                </>
            )}
        </section>
    );
}
