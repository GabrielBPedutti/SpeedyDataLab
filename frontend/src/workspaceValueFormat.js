const normalizar = valor =>
    String(valor || '')
        .toLowerCase()
        .replace(/[^a-z0-9]/g, '');

const valorMonetario =
    /^(?:valorpremioliquido|valordopremioliquido|valoriof|valordoiof|valortotalpremio|valordopremiototal|valortotalparcela|valorseguradocobertura|valorpremiocobertura|valorfranquia|valordaprimeiraparcela|valordasdemaisparcelas|valordovencimento|valorliquido|valoradicional|valordaimportanciasegurada|valordopremio)(?:\d{2})?$/;

function formatoDoValorDaMassa(campo, arquivos) {
    const arquivo = arquivos.find(candidato => campo.id?.startsWith(candidato.id + ':'));
    const nome = normalizar(campo.name);
    const isValorInteiro = campo.value === '' || /^-?\d+$/.test(String(campo.value ?? ''));

    if (!arquivo || !isValorInteiro) {
        return { unit: '', digits: 0 };
    }

    const xmlLegado = arquivo.format === 'XML' && /\d{2}$/.test(nome) && String(campo.path).includes('xmlEntrada');
    const jsonLegado =
        arquivo.format === 'JSON' &&
        /^(?:SAHDIPropostaRequest|AC-PropostaRequest|PropostaRequest)$/.test(arquivo.contract || '') &&
        /\d{2}$/.test(nome);

    if (xmlLegado && /^percentualcomissao(?:demais|santander)?28$/.test(nome)) {
        return { unit: '%', digits: 8 };
    }
    if (
        valorMonetario.test(nome) &&
        (xmlLegado || jsonLegado || (arquivo.format === 'BATCH' && ['number', 'decimal'].includes(campo.type)))
    ) {
        return { unit: 'R$', digits: 2 };
    }

    return { unit: '', digits: 0 };
}

function formatarValorComEscala(valorBruto, casasDecimais) {
    if (valorBruto === '' || !casasDecimais) {
        return String(valorBruto ?? '');
    }
    if (!/^-?\d+$/.test(String(valorBruto))) {
        return String(valorBruto);
    }

    const valor = BigInt(valorBruto);
    const isNegativo = valor < 0n;
    const valorAbsoluto = (isNegativo ? -valor : valor).toString().padStart(casasDecimais + 1, '0');

    return (isNegativo ? '-' : '') + valorAbsoluto.slice(0, -casasDecimais) + '.' + valorAbsoluto.slice(-casasDecimais);
}

function converterValorParaOrigem(valorExibido, casasDecimais, valorOriginal = '') {
    if (valorExibido === '') {
        return '';
    }
    if (!casasDecimais) {
        return valorExibido;
    }

    const correspondencia = String(valorExibido).match(/^(-?)(\d+)(?:[.,](\d*))?$/);

    if (
        !correspondencia ||
        ((correspondencia[3] || '').length > casasDecimais && !/^0*$/.test(correspondencia[3].slice(casasDecimais)))
    ) {
        throw Error('Informe um valor com até ' + casasDecimais + ' casas decimais.');
    }

    const valor =
        BigInt(correspondencia[2] + (correspondencia[3] || '').slice(0, casasDecimais).padEnd(casasDecimais, '0')) *
        (correspondencia[1] ? -1n : 1n);

    // Se o usuário não mudou o valor, preserve os zeros à esquerda do arquivo de origem.
    if (/^-?\d+$/.test(String(valorOriginal)) && valor === BigInt(valorOriginal)) {
        return String(valorOriginal);
    }

    return valor.toString();
}

export {
    formatoDoValorDaMassa as workspaceValueFormat,
    formatarValorComEscala as displayScaled,
    converterValorParaOrigem as sourceScaled
};
