import { themes as temas } from './businessFields.js';

const prioridades = {
    Proposta: [
        /numero.*proposta|codigodaproposta/,
        /numero.*apolice/,
        /sucursal/,
        /carteira/,
        /data.*inicio.*vigencia/,
        /data.*(?:fim|final|termino).*vigencia/,
        /numero.*endosso/,
        /tipo.*contrato/
    ],
    Segurado: [
        /^nome(?:segurado|cliente|razao)?\d*$|razaosocial/,
        /cpf|cnpj|cgc|numerodocumento/,
        /tipo.*pessoa/,
        /nascimento/,
        /email/,
        /telefone/,
        /cep/,
        /logradouro|endereco/,
        /numero.*(?:residencia|endereco)/,
        /bairro/,
        /cidade|municipio/,
        /estado|uf/
    ],
    Veículo: [
        /placa/,
        /chassi/,
        /anomodelo/,
        /anofabricacao/,
        /fipe/,
        /marca/,
        /modelo/,
        /uso|utilizacao/,
        /combustivel/,
        /cep.*(?:risco|pernoite)/,
        /categoria/,
        /bonus/
    ],
    Pagamento: [
        /premio.*liquido/,
        /iof/,
        /premio.*total|total.*premio/,
        /quantidadeparcelas|numerodeparcelas/,
        /forma.*pagamento/,
        /numero.*parcela/,
        /total.*parcela/,
        /vencimento/,
        /banco/,
        /agencia/,
        /contacorrente/
    ],
    Corretor: [
        /cnpj.*corretor/,
        /susep.*demais|demais.*susep/,
        /comissao.*demais/,
        /corretorprincipal/,
        /tipocorretor/,
        /susep/,
        /comissao/
    ],
    Coberturas: [
        /codigo.*cobertura/,
        /nome.*cobertura|descricao.*cobertura/,
        /valor.*segurado|importancia.*segurada/,
        /premio/,
        /franquia/
    ],
    Condutores: [/nome/, /cpf|cnpj|documento/, /nascimento/, /sexo/, /estadocivil/, /habilitacao/]
};

function camposDoGrupo(grupo) {
    const padroes = prioridades[grupo?.label] || [];
    const prioridade = campo => {
        const nome = String(campo.name || '')
            .normalize('NFD')
            .replace(/[\u0300-\u036f]/g, '')
            .toLowerCase()
            .replace(/[^a-z0-9]/g, '');
        const indice = padroes.findIndex(padrao => padrao.test(nome));

        return indice < 0 ? padroes.length : indice;
    };

    return [...(grupo?.fields || [])].sort((primeiro, segundo) => prioridade(primeiro) - prioridade(segundo));
}

function secoesDeCamposDaMassa(grupo, isBuscando = false) {
    const campos = camposDoGrupo(grupo);
    return isBuscando || grupo.label === 'Outros campos'
        ? { main: campos, more: [] }
        : { main: campos.slice(0, 12), more: campos.slice(12) };
}

function gruposDaMassa(movimento) {
    return [...(movimento?.groups || [])].sort((primeiro, segundo) => {
        const prioridade = grupo => (temas.includes(grupo.label) ? temas.indexOf(grupo.label) : temas.length);
        return prioridade(primeiro) - prioridade(segundo);
    });
}

function camposDaMassa(caso) {
    return (caso?.movements || []).flatMap(movimento => (movimento.groups || []).flatMap(grupo => grupo.fields || []));
}

function alterarCampoDaMassa(edicoes, campo, valor) {
    if (!campo.editable) {
        return edicoes;
    }

    const proximo = { ...edicoes };

    if (String(valor) === String(campo.value ?? '')) {
        delete proximo[campo.id];
    } else {
        proximo[campo.id] = String(valor);
    }

    return proximo;
}

function edicoesDoCaso(caso, edicoes) {
    return camposDaMassa(caso)
        .filter(campo => campo.editable && Object.hasOwn(edicoes, campo.id))
        .map(campo => ({ fieldId: campo.id, value: edicoes[campo.id] }));
}

function reverterCaso(caso, edicoes) {
    const proximo = { ...edicoes };

    for (const campo of camposDaMassa(caso)) {
        delete proximo[campo.id];
    }

    return proximo;
}

function baixarMassa(resultado) {
    if (!resultado?.contentBase64) {
        throw Error('A massa para download não foi retornada.');
    }

    const bytes = Uint8Array.from(atob(resultado.contentBase64), caractere => caractere.charCodeAt(0));
    const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }));
    const link = document.createElement('a');

    link.href = url;
    link.download = (resultado.name || 'massa.zip').replace(/.*[/\\]/, '');
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export {
    camposDoGrupo as workspaceGroupFields,
    secoesDeCamposDaMassa as workspaceFieldSections,
    gruposDaMassa as workspaceGroups,
    camposDaMassa as workspaceFields,
    alterarCampoDaMassa as changeWorkspaceField,
    edicoesDoCaso as caseEdits,
    reverterCaso as revertCase,
    baixarMassa as downloadWorkspace
};
