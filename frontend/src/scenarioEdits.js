function alterarOpcao(item, chave, valor) {
    const opcoes = { ...item.options };

    if (valor === undefined || valor === '') {
        delete opcoes[chave];
    } else {
        opcoes[chave] = valor;
    }

    if (chave === 'personType' && valor !== item.options.personType) {
        delete opcoes.document;
    }

    const substituicoes = Object.fromEntries(
        Object.entries(item.overrides || {}).filter(([campo]) => {
            const parcela =
                campo.match(/^request\.PropostaParcelaRequest\.(\d+)\./) ||
                campo.match(/^batch\.(?:IDA|VOLTA)\.(?:15|CR)\..*\[(\d+)\]$/);
            if (chave === 'installments' && Number.isInteger(valor) && parcela && Number(parcela[1]) > valor) {
                return false;
            }
            if (
                chave === 'startDate' &&
                /^(?:request\.PropostaParcelaRequest\.|batch\.(?:IDA|VOLTA)\.(?:15|CR)\.)/.test(campo) &&
                /data.*vencimento/i.test(campo)
            ) {
                return false;
            }

            return true;
        })
    );

    return { options: opcoes, overrides: substituicoes };
}

export { alterarOpcao as changeOption };
