const rotulosDePagamento = {
    '01': 'Cartão',
    '02': 'Débito em conta',
    '04': 'Pagamento alternativo',
    '05': 'Boleto',
    '06': 'Financiamento'
};

function opcoesDePagamento(campos) {
    const campo = campos.find(
        campoAtual => /codigoformapagamento/i.test(campoAtual.key) && campoAtual.allowedValues?.length
    );
    return campo?.allowedValues || [];
}

function secoesDoMovimento(movimento) {
    const seguro = ['EMISSAO', 'RENOVACAO', 'ENDOSSO'].includes(movimento);

    return {
        insurance: seguro || movimento === 'COTACAO',
        insured: ['EMISSAO', 'RENOVACAO', 'COTACAO'].includes(movimento),
        vehicle: seguro || movimento === 'COTACAO',
        money: seguro,
        dates: seguro,
        effect: ['ENDOSSO', 'CANCELAMENTO'].includes(movimento),
        parcel: movimento === 'PARCELA',
        commission: ['COMISSAO', 'COTACAO'].includes(movimento)
    };
}

export {
    rotulosDePagamento as paymentLabels,
    opcoesDePagamento as paymentChoices,
    secoesDoMovimento as movementSections
};
