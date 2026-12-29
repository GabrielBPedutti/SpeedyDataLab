import test from 'node:test';
import assert from 'node:assert/strict';
import { changeOption as alterarOpcao } from './scenarioEdits.js';

test('reducing imported installments removes only fields of deleted installment rows', () => {
    const item = {
        options: { installments: 3 },
        overrides: {
            'batch.VOLTA.CR.dataDoVencimentoFormatoDDMMAAAA[3]': '05122026',
            'batch.VOLTA.CR.dataDoVencimentoFormatoDDMMAAAA[2]': '05112026',
            'request.PropostaParcelaRequest.3.DataVencimento15': '2026-12-05',
            'batch.IDA.15.codigoFormaPagamento[3]': '05',
            'batch.VOLTA.CC.codigoFranquia[3]': '0'
        }
    };
    const resultado = alterarOpcao(item, 'installments', 2);

    assert.equal(resultado.options.installments, 2);
    assert.deepEqual(Object.keys(resultado.overrides), [
        'batch.VOLTA.CR.dataDoVencimentoFormatoDDMMAAAA[2]',
        'batch.VOLTA.CC.codigoFranquia[3]'
    ]);
    assert.equal(Object.keys(item.overrides).length, 5);
});

test('changing imported start date recalculates installment dates and PF/PJ changes clear incompatible document', () => {
    const item = {
        options: { personType: '1', document: '123', startDate: '2026-10-05' },
        overrides: {
            'request.PropostaParcelaRequest.1.DataVencimento15': '2026-10-05',
            'request.PropostaRequest.DataExpedicao13': '2020-01-01'
        }
    };
    assert.deepEqual(Object.keys(alterarOpcao(item, 'startDate', '2026-11-01').overrides), [
        'request.PropostaRequest.DataExpedicao13'
    ]);
    assert.equal(alterarOpcao(item, 'personType', '2').options.document, undefined);
});
