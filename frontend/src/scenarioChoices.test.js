import test from 'node:test';
import assert from 'node:assert/strict';
import { paymentChoices as opcoesDePagamento, movementSections as secoesDoMovimento } from './scenarioChoices.js';

test('payment choices come from active channel fields, not a global guessed domain', () => {
    assert.deepEqual(
        opcoesDePagamento([{ key: 'batch.IDA.06.codigoFormaPagamento', allowedValues: ['02', '05', '06'] }]),
        ['02', '05', '06']
    );
    assert.deepEqual(
        opcoesDePagamento([
            { key: 'request.PropostaRequest.CodigoFormaPagamento06', allowedValues: ['01', '02', '04', '05'] }
        ]),
        ['01', '02', '04', '05']
    );
    assert.deepEqual(opcoesDePagamento([]), []);
});

test('movement forms show meaningful choices and avoid insurance fields on financial/cancellation movements', () => {
    assert.equal(secoesDoMovimento('EMISSAO').insured, true);
    assert.equal(secoesDoMovimento('ENDOSSO').vehicle, true);
    assert.equal(secoesDoMovimento('RENOVACAO').dates, true);
    assert.equal(secoesDoMovimento('CANCELAMENTO').money, false);
    assert.equal(secoesDoMovimento('CANCELAMENTO').effect, true);
    assert.equal(secoesDoMovimento('PARCELA').parcel, true);
    assert.equal(secoesDoMovimento('PARCELA').vehicle, false);
    assert.equal(secoesDoMovimento('COMISSAO').commission, true);
    assert.equal(secoesDoMovimento('COTACAO').insurance, true);
    assert.equal(secoesDoMovimento('COTACAO').commission, true);
    assert.equal(secoesDoMovimento('COTACAO').money, false);
});
