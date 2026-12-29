import { hasReferencePair as hasParDeReferencias } from './hdiReferences.js';

const contratosCompartilhados = new Set([
    'CotacaoRequest',
    'CrivoRequest',
    'PropostaRequest',
    'PropostaCoberturaRequest',
    'PropostaParcelaRequest',
    'VistoriaRequest'
]);

// Use só o diagnóstico público do serviço. Nomes e valores das entradas podem identificar o cliente.
function diagnosticoDaInspecao(entrada, valorPadrao = 'Formato ou política de sanitização não reconhecidos.') {
    const diagnostico = typeof entrada?.diagnostic === 'string' ? entrada.diagnostic.trim().replace(/\s+/g, ' ') : '';
    return diagnostico ? diagnostico.slice(0, 300) : valorPadrao;
}

function erroDeInspecaoDeArquivo(entrada) {
    if (!['JSON', 'XML', 'BATCH', 'TEXT', 'EMPTY'].includes(entrada?.format)) {
        return diagnosticoDaInspecao(entrada, 'O arquivo não possui um formato com política de sanitização.');
    }
    if (entrada.format === 'BATCH' && entrada.layout && entrada.diagnostic) {
        return diagnosticoDaInspecao(entrada);
    }
    if (entrada.format !== 'EMPTY' && !entrada.encoding) {
        return diagnosticoDaInspecao(entrada, 'Não foi possível identificar a codificação do arquivo.');
    }
    if (
        ((entrada.format === 'JSON' && !entrada.contract) || (entrada.format === 'BATCH' && !entrada.layout)) &&
        !(entrada.candidates || []).length
    ) {
        return diagnosticoDaInspecao(entrada, 'Não foi possível identificar o contrato ou layout do arquivo.');
    }

    return null;
}

function mensagemDeEntradasBloqueadas(entradas) {
    const linhas = entradas.slice(0, 5).map((entrada, posicao) => {
        const indice = Number.isSafeInteger(entrada?.index) && entrada.index >= 0 ? entrada.index : posicao + 1;
        return `Entrada ${indice}: ${diagnosticoDaInspecao(entrada, 'Formato, encoding ou contrato/layout não identificado.')}`;
    });
    const restantes = entradas.length - 5;

    return [
        'Exportação bloqueada. Revise as entradas não reconhecidas.',
        ...linhas,
        ...(restantes > 0 ? [`Mais ${restantes} entrada(s) bloqueada(s).`] : [])
    ].join('\n');
}

function opcoesDeProjeto(catalogo, contrato) {
    if (!contratosCompartilhados.has(contrato) || !Array.isArray(catalogo?.sensitiveRules?.rules)) {
        return [];
    }

    const escopos =
        contrato === 'PropostaRequest' ? [contrato, 'PropostaCoberturaRequest', 'PropostaParcelaRequest'] : [contrato];

    return catalogo.sensitiveRules.rules.some(
        regra => regra.format === 'JSON' && escopos.includes(regra.layout) && regra.project && regra.project !== 'AC'
    )
        ? ['ACSA', 'ACAllianz', 'ACHDI', 'ACZurich']
        : [];
}

async function carregarCatalogoDeProjetos(requisicao = fetch) {
    const resposta = await requisicao('/api/sanitize/catalog');
    if (!resposta.ok) {
        throw Error('Não foi possível consultar as regras de sanitização.');
    }

    return resposta.json();
}

async function enviarRequisicao(requisicao, caminho, corpo) {
    const resposta = await requisicao(caminho, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(corpo)
    });
    const dados = await resposta.json();

    if (!resposta.ok) {
        throw Error(dados.error || 'Falha ao processar o ZIP.');
    }

    return dados;
}

async function inspecionarZip(conteudoBase64, requisicao = fetch, aoMudarEtapa = () => {}) {
    aoMudarEtapa('Verificando arquivos…');

    const inventario = await enviarRequisicao(requisicao, '/api/sanitize/zip/inspect', {
        contentBase64: conteudoBase64
    });

    if (!inventario.entries?.length) {
        throw Error('O ZIP não contém arquivos.');
    }

    const divergenciasPendentes = inventario.entries.filter(
        entradaAtual =>
            entradaAtual.format !== 'EMPTY' &&
            (!['JSON', 'XML', 'BATCH', 'TEXT'].includes(entradaAtual.format) ||
                !entradaAtual.encoding ||
                (entradaAtual.format === 'JSON' && !entradaAtual.contract) ||
                (entradaAtual.format === 'BATCH' && !entradaAtual.layout) ||
                (entradaAtual.format === 'BATCH' && entradaAtual.diagnostic) ||
                (entradaAtual.candidates || []).length > 1)
    );

    if (divergenciasPendentes.length) {
        throw Error(mensagemDeEntradasBloqueadas(divergenciasPendentes));
    }

    return inventario;
}

async function sanitizarZip(
    conteudoBase64,
    requisicao = fetch,
    aoMudarEtapa = () => {},
    projetos = [],
    inventario = null
) {
    inventario = inventario || (await inspecionarZip(conteudoBase64, requisicao, aoMudarEtapa));
    aoMudarEtapa('Sanitizando arquivos…');

    const corpo = { contentBase64: conteudoBase64, preservePaths: true, copyUnsupported: false };
    const entradas = projetos
        .filter(
            entradaAtual =>
                entradaAtual.project &&
                inventario.entries.some(
                    item =>
                        item.index === entradaAtual.index &&
                        item.format === 'JSON' &&
                        contratosCompartilhados.has(item.contract)
                )
        )
        .map(({ index: indice, project: projeto }) => ({ index: indice, project: projeto }));

    if (entradas.length) {
        corpo.entries = entradas;
    }

    // A revisão deve usar os mesmos bytes sanitizados. Uma segunda requisição geraria outras substituições.
    const revisao = hasParDeReferencias(inventario.entries);
    const resposta = await enviarRequisicao(
        requisicao,
        revisao ? '/api/generation/workspace/zip-review' : '/api/sanitize/zip',
        corpo
    );

    if (revisao && resposta.workspace?.files?.length !== inventario.entries.length) {
        throw Error('Revisão incompleta do ZIP.');
    }

    const resultado = revisao ? resposta.result : resposta;
    const indices = new Set(resultado.entries?.map(entradaAtual => entradaAtual.index));

    if (
        resultado.partial !== false ||
        !resultado.contentBase64 ||
        !Array.isArray(resultado.entries) ||
        resultado.entries.length !== inventario.entries.length ||
        indices.size !== inventario.entries.length ||
        inventario.entries.some(entradaAtual => !indices.has(entradaAtual.index)) ||
        resultado.entries.some(entradaAtual => !['SANITIZED', 'EMPTY'].includes(entradaAtual.action))
    ) {
        throw Error('Exportação bloqueada. O serviço retornou um ZIP incompleto ou com arquivos sem sanitização.');
    }

    try {
        atob(resultado.contentBase64);
    } catch {
        throw Error('Exportação bloqueada. O ZIP retornado é inválido.');
    }

    return revisao ? { ...resultado, workspace: resposta.workspace } : resultado;
}

function exportarZipRevisado(areaDeTrabalho, edicoes, requisicao = fetch) {
    const { files: arquivos, catalogHash: hashDoCatalogo, productContext: contextoDoProduto } = areaDeTrabalho;

    return enviarRequisicao(requisicao, '/api/generation/workspace/export', {
        workspace: { files: arquivos, catalogHash: hashDoCatalogo, productContext: contextoDoProduto },
        caseId: null,
        edits: edicoes
    });
}

function nomeDoZipSanitizado(nomeOriginal) {
    return nomeOriginal.replace(/\.zip$/i, '') + '_processado.zip';
}

export {
    diagnosticoDaInspecao as inspectionDiagnostic,
    erroDeInspecaoDeArquivo as fileInspectionError,
    mensagemDeEntradasBloqueadas as blockedEntriesMessage,
    opcoesDeProjeto as projectOptions,
    carregarCatalogoDeProjetos as loadProjectCatalog,
    inspecionarZip as inspectZip,
    sanitizarZip as sanitizeZip,
    exportarZipRevisado as exportReviewedZip,
    nomeDoZipSanitizado as sanitizedZipName
};
