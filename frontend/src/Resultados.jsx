import React from 'react';
import { movementLabels as rotulos } from './journey';
import { decodeArtifact as decodificarArtefato } from './artifactEncoding';

const rotulosDeStatus = {
    GENERATED: 'Gerado',
    VALID: 'Válido',
    INVALID: 'Inválido',
    QUEUED: 'Na fila',
    RUNNING: 'Em andamento',
    COMPLETED: 'Concluída',
    CANCELLED: 'Cancelada',
    TIME_LIMIT: 'Tempo esgotado',
    STOPPED: 'Interrompida',
    FAILED: 'Falhou',
    STATIC_ACCEPTED: 'Validação aprovada',
    STATIC_REJECTED: 'Validação reprovada',
    INAPPLICABLE_COMBINATION: 'Combinação incompatível',
    PASSED: 'Aprovado',
    EXPECTED_REJECTION: 'Rejeição esperada',
    NORMALIZED: 'Normalizado',
    BUSINESS_FAILURE: 'Falha de negócio',
    ENVIRONMENT_FAILURE: 'Falha no ambiente',
    CRASH: 'Erro na execução',
    TIMEOUT: 'Tempo esgotado',
    DIVERGENCE: 'Divergência',
    DRY_RUN: 'Simulação'
};

const rotuloDeStatus = valor => rotulosDeStatus[valor] || valor;

export function ResultadoCampanha({ campanha, isProcessando, aoAtualizar, aoCancelar, aoAbrirPacote }) {
    return (
        <>
            <div className="section-title">
                <h2>Campanha</h2>
                {campanha && (
                    <button disabled={isProcessando} onClick={aoAtualizar}>
                        Atualizar
                    </button>
                )}
            </div>
            {campanha ? (
                <>
                    <span
                        className={'status ' + (['FAILED', 'STOPPED'].includes(campanha.status) ? 'status-error' : '')}
                    >
                        {rotuloDeStatus(campanha.status)}
                    </span>
                    <div className="metric">
                        {campanha.completed}
                        <small>casos processados</small>
                    </div>
                    <p>{Object.keys(campanha.groups || {}).length} grupos de resultados</p>
                    {['QUEUED', 'RUNNING'].includes(campanha.status) && (
                        <button disabled={isProcessando} onClick={aoCancelar}>
                            Cancelar após o caso atual
                        </button>
                    )}
                    <div className="case-list">
                        {campanha.cases?.map(casoAtual => (
                            <div key={casoAtual.index}>
                                <span>#{casoAtual.index + 1}</span>
                                <strong>{rotuloDeStatus(casoAtual.status)}</strong>
                                {casoAtual.bundleId && (
                                    <button disabled={isProcessando} onClick={() => aoAbrirPacote(casoAtual.bundleId)}>
                                        Abrir
                                    </button>
                                )}
                            </div>
                        ))}
                    </div>
                    {campanha.error && <p className="error">{campanha.error}</p>}
                </>
            ) : (
                <div className="empty">
                    <h3>Nenhuma campanha iniciada</h3>
                    <p>Configure a jornada e o limite de casos para iniciar.</p>
                </div>
            )}
        </>
    );
}

function descreverEtapa(passo, artefatos) {
    // A etapa de retorno da emissão tem prioridade mesmo quando inclui artefatos de outras direções.
    if (passo.id.endsWith('-02')) {
        return 'Apólice / DOC';
    }

    const hasDirecao = direcao =>
        passo.artifacts.some(nome => artefatos.find(artefato => artefato.name === nome)?.direction === direcao);

    if (hasDirecao('SOAP')) {
        return 'Proposta XML';
    }
    if (hasDirecao('IDA')) {
        return 'Proposta batch';
    }

    return hasDirecao('JAVA') ? 'Java' : 'Retorno batch';
}

function EtapasDaJornada({ pacote }) {
    return (
        <ol className="journey">
            {pacote.steps.map((passo, indice) => {
                // Os dois sentidos podem compartilhar a identidade da ocorrência que originou o passo.
                const identidade = pacote.resolved[passo.id + '.identity'];
                const idOcorrencia = passo.id.replace(/-0[12]$/, '');
                const apolice = identidade?.policyFull || pacote.resolved[idOcorrencia + '.identity']?.policyFull;

                return (
                    <li key={passo.id}>
                        <span>{indice + 1}</span>
                        <div>
                            <strong>
                                {rotulos[passo.movement] || passo.movement} · {descreverEtapa(passo, pacote.artifacts)}
                            </strong>
                            <small>{apolice || passo.id}</small>
                            {identidade?.previousPolicy && <small>Anterior: {identidade.previousPolicy}</small>}
                        </div>
                    </li>
                );
            })}
        </ol>
    );
}

export function PreviaJornada({ pacote, validacao, artefatoEmPrevia, isProcessando, aoSelecionar, aoReduzir }) {
    const conteudoDaPrevia = pacote && artefatoEmPrevia ? decodificarArtefato(artefatoEmPrevia) : '';

    return (
        <>
            <div className="section-title">
                <h2>Prévia da jornada</h2>
                {pacote && <span className="count">{pacote.steps.length} etapas</span>}
            </div>
            {pacote ? (
                <>
                    <div
                        className={'status ' + (validacao ? (validacao.valid ? '' : 'status-error') : 'status-pending')}
                        role="status"
                    >
                        {validacao
                            ? validacao.valid
                                ? 'Validação estática aprovada'
                                : 'Validação estática reprovada'
                            : 'Validação pendente'}
                    </div>
                    <p className="hint">A validação estática não confirma o aceite no sistema de destino.</p>
                    <EtapasDaJornada pacote={pacote} />
                    <div className="artifact-tabs">
                        {pacote.artifacts.map(artefatoAtual => (
                            <button
                                key={artefatoAtual.name}
                                className={artefatoEmPrevia?.name === artefatoAtual.name ? 'selected' : ''}
                                onClick={() => aoSelecionar(artefatoAtual)}
                            >
                                {pacote.steps.findIndex(passoAtual =>
                                    passoAtual.artifacts.includes(artefatoAtual.name)
                                ) + 1}{' '}
                                · {artefatoAtual.direction} · {rotulos[artefatoAtual.movement]}
                            </button>
                        ))}
                    </div>
                    {artefatoEmPrevia && (
                        <>
                            <div className="file-label">{artefatoEmPrevia.name}</div>
                            <pre className="preview">{conteudoDaPrevia.slice(0, 16000)}</pre>
                            {conteudoDaPrevia.length > 16000 && (
                                <p className="hint">
                                    Prévia limitada a 16.000 caracteres. O ZIP contém o arquivo completo.
                                </p>
                            )}
                        </>
                    )}
                    <div className="actions">
                        <a className="secondary" href={'/api/bundles/' + pacote.id + '/export'}>
                            Baixar pacote ZIP ↓
                        </a>
                        <button disabled={isProcessando || validacao?.valid !== false} onClick={aoReduzir}>
                            Reduzir falha
                        </button>
                    </div>
                    {validacao && !validacao.valid && (
                        <details>
                            <summary>Detalhes da validação</summary>
                            <ul>
                                {validacao.checks
                                    .filter(verificacao => verificacao.severity === 'ERROR')
                                    .slice(0, 30)
                                    .map((verificacao, indiceItem) => (
                                        <li key={indiceItem}>
                                            {verificacao.code}: {verificacao.message}
                                        </li>
                                    ))}
                            </ul>
                        </details>
                    )}
                </>
            ) : (
                <div className="empty">
                    <h3>Nenhum cenário gerado</h3>
                    <p>Configure a jornada e clique em Gerar cenário.</p>
                </div>
            )}
        </>
    );
}
