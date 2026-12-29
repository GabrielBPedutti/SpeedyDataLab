import { createMovement as criarMovimento } from './journey.js';

function formatarDataParaEntrada(valor) {
    if (typeof valor === 'string') {
        return valor.slice(0, 10);
    }
    if (Array.isArray(valor) && valor.length === 3) {
        return valor
            .map((novoValor, indiceItem) => (indiceItem ? String(novoValor).padStart(2, '0') : String(novoValor)))
            .join('-');
    }

    return '';
}

function montarJornadaDoPacote(pacote, produto) {
    const especificacao = pacote.spec;
    const ocorrencias = especificacao.journey?.length
        ? especificacao.journey
        : (especificacao.movements?.length ? especificacao.movements : ['EMISSAO']).map((movimento, indice) => ({
              ...criarMovimento(produto, movimento, 'history-' + (indice + 1)),
              profile: especificacao.profile || produto.profiles[0],
              ...(movimento === 'EMISSAO'
                  ? { channel: especificacao.channel || criarMovimento(produto, movimento).channel }
                  : {})
          }));

    return ocorrencias.map(item => ({
        ...item,
        channel: item.channel || especificacao.channel,
        profile: item.profile || especificacao.profile,
        options: { ...(especificacao.options || {}), ...(item.options || {}) },
        overrides: { ...(especificacao.overrides || {}), ...(item.overrides || {}) },
        mutations: [...(item.mutations || [])]
    }));
}

function registroDoHistorico(registro) {
    return {
        id: registro.id ?? registro.ID,
        kind: registro.kind ?? registro.KIND,
        status: registro.status ?? registro.STATUS,
        createdAt: registro.created_at ?? registro.CREATED_AT
    };
}

function montarFormularioDoPacote(pacote, produto) {
    return { journey: montarJornadaDoPacote(pacote, produto), mutations: structuredClone(pacote.spec.mutations || []) };
}

export {
    formatarDataParaEntrada as dateInput,
    montarJornadaDoPacote as journeyFromBundle,
    registroDoHistorico as historyRecord,
    montarFormularioDoPacote as formFromBundle
};
