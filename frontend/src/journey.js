const rotulosDosMovimentos = {
    EMISSAO: 'Emissão',
    COTACAO: 'Cotação',
    CRIVO: 'Crivo',
    VISTORIA: 'Vistoria',
    ENDOSSO: 'Endosso',
    CANCELAMENTO: 'Cancelamento',
    RENOVACAO: 'Renovação',
    PARCELA: 'Parcela',
    COMISSAO: 'Comissão',
    RECUSA: 'Recusa'
};

function moverOcorrencia(itens, id, idDestino, isDepois = false) {
    const origem = itens.find(item => item.id === id);
    if (!origem || id === idDestino || !itens.some(item => item.id === idDestino)) {
        return itens;
    }

    const proximo = itens.filter(item => item.id !== id);

    proximo.splice(proximo.findIndex(item => item.id === idDestino) + (isDepois ? 1 : 0), 0, origem);

    return proximo;
}

const movimentosJava = ['COTACAO', 'CRIVO', 'VISTORIA'];

function canaisDoMovimento(produto, movimento) {
    if (movimentosJava.includes(movimento)) {
        return produto.channels.filter(canal => canal === 'JSON');
    }
    if (movimento !== 'EMISSAO') {
        return produto.channels.filter(canal => canal === 'BATCH');
    }

    return produto.channels;
}

function criarMovimento(produto, movimento = 'EMISSAO', id = 'movement-1') {
    const canais = canaisDoMovimento(produto, movimento);

    return {
        id,
        movement: movimento,
        channel: canais.includes('XML') ? 'XML' : canais[0],
        profile: produto.profiles[0],
        referenceStep: null,
        options: {},
        overrides: {},
        mutations: []
    };
}

function resolverReferenciasDaJornada(itens) {
    let movimentoAtivo = null;
    let isCancelado = false;

    return itens.map((item, indice) => {
        // O vínculo segue o ID da ocorrência, mas só pode apontar para etapas anteriores da jornada.
        const explicito = item.referenceStep
            ? itens.slice(0, indice).find(etapaAnterior => etapaAnterior.id === item.referenceStep)
            : null;
        const origem = item.options.existingPolicy ? null : explicito || movimentoAtivo;
        let problema =
            item.referenceStep && !explicito ? 'A referência aponta para uma ocorrência posterior ou removida.' : '';
        const requerApolice = item.channel !== 'JSON' && !['EMISSAO', 'RECUSA'].includes(item.movement);

        if (requerApolice && !origem && !item.options.existingPolicy) {
            problema = 'Adicione uma emissão anterior ou informe uma apólice existente.';
        }
        if (requerApolice && isCancelado && !item.referenceStep && !item.options.existingPolicy) {
            problema = 'A apólice vigente está cancelada. Revise a referência.';
        }

        const linha = { item, index: indice, source: origem, issue: problema };

        if (['EMISSAO', 'RENOVACAO'].includes(item.movement)) {
            movimentoAtivo = item;
            isCancelado = false;
        }
        if (item.movement === 'CANCELAMENTO') {
            isCancelado = true;
        }

        return linha;
    });
}

function montarCenarioDaJornada(produto, itens, semente, dataDeReferencia) {
    if (!itens.length) {
        throw Error('Adicione pelo menos um movimento.');
    }

    const problema = validarEntradaDaJornada(itens);

    if (problema) {
        throw Error(problema.message);
    }
    if (itens.length > 100) {
        throw Error('A jornada aceita até 100 ocorrências.');
    }
    if (
        !/^\d{4}-\d{2}-\d{2}$/.test(dataDeReferencia) ||
        !Number.isFinite(Date.parse(dataDeReferencia)) ||
        new Date(dataDeReferencia).toISOString().slice(0, 10) !== dataDeReferencia
    ) {
        throw Error('Informe uma data de referência válida.');
    }

    if (!/^-?\d+$/.test(semente) || !Number.isSafeInteger(Number(semente))) {
        throw Error('Seed deve ser um inteiro seguro.');
    }

    const ids = new Set();

    for (const item of itens) {
        if (ids.has(item.id)) {
            throw Error('Identificador de ocorrência duplicado.');
        }

        ids.add(item.id);
    }

    const problemas = resolverReferenciasDaJornada(itens).filter(referenciaAtual => referenciaAtual.issue);

    if (problemas.length) {
        throw Error(
            `${problemas[0].index + 1}. ${rotulosDosMovimentos[problemas[0].item.movement]}: ${problemas[0].issue}`
        );
    }

    const jornada = itens.map(item => ({
        ...item,
        overrides: Object.fromEntries(
            Object.entries(item.overrides).map(([chave, valor]) => [
                chave,
                typeof valor === 'string' && /\.Lista[^.]*$/.test(chave) ? JSON.parse(valor) : valor
            ])
        ),
        mutations: item.mutations.map(({ parameterText: textoDosParametros, ...dadosMutacao }) => ({
            ...dadosMutacao,
            parameters: textoDosParametros === undefined ? dadosMutacao.parameters : JSON.parse(textoDosParametros)
        }))
    }));

    return {
        product: produto,
        channel: itens[0].channel,
        profile: itens[0].profile,
        movements: itens.map(ocorrencia => ocorrencia.movement),
        seed: Number(semente),
        referenceDate: dataDeReferencia,
        isolated: false,
        options: {},
        overrides: {},
        mutations: [],
        journey: jornada
    };
}

function validarEntradaDaJornada(itens) {
    const regras = {
        installments: [1, 12, 'Quantidade de parcelas'],
        premiumCents: [1, 1000000000, 'Prêmio líquido'],
        commissionBasisPoints: [0, 10000, 'Comissão'],
        materialLimitCents: [0, 100000000000, 'Danos materiais'],
        bodilyLimitCents: [0, 100000000000, 'Danos corporais']
    };

    for (const [indice, item] of itens.entries()) {
        for (const [chave, [minimo, maximo, rotulo]] of Object.entries(regras)) {
            const valor = item.options?.[chave];
            if (item.options?.__sourceArtifacts && Object.is(valor, item.options.__sourceOptions?.[chave])) {
                continue;
            }
            if (valor !== undefined && (!Number.isSafeInteger(valor) || valor < minimo || valor > maximo)) {
                return {
                    id: item.id,
                    message:
                        indice +
                        1 +
                        '. ' +
                        rotulosDosMovimentos[item.movement] +
                        ': revise ' +
                        rotulo.toLowerCase() +
                        '.'
                };
            }
        }
    }

    return null;
}

export {
    rotulosDosMovimentos as movementLabels,
    moverOcorrencia as moveOccurrence,
    canaisDoMovimento as movementChannels,
    criarMovimento as createMovement,
    resolverReferenciasDaJornada as journeyReferences,
    montarCenarioDaJornada as scenarioFromJourney,
    validarEntradaDaJornada as journeyInputIssue
};
