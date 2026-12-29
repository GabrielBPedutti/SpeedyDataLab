import test from 'node:test';
import assert from 'node:assert/strict';
import {
    workspaceValueFormat as formatoDoValorDaMassa,
    displayScaled as formatarValorComEscala,
    sourceScaled as converterValorParaOrigem
} from './workspaceValueFormat.js';

test('cent values round trip without Number precision loss', () => {
    assert.equal(formatarValorComEscala('9007199254740993123', 2), '90071992547409931.23');
    assert.equal(converterValorParaOrigem('90071992547409931,23', 2), '9007199254740993123');
    assert.equal(converterValorParaOrigem('1.00', 2, '000100'), '000100');
    assert.equal(converterValorParaOrigem('', 2), '');
    assert.throws(() => converterValorParaOrigem('1.234', 2));
});

test('percentage scales retain eight literal decimal places', () => {
    assert.equal(formatarValorComEscala('1500000000', 8), '15.00000000');
    assert.equal(converterValorParaOrigem('12.34567890', 8), '1234567890');
});

test('only known cents contracts gain monetary units', () => {
    const campo = {
        id: 'arquivo-1:a',
        name: 'ValorTotalParcela15',
        path: 'xmlEntrada.ValorTotalParcela15',
        value: '12345',
        type: 'number'
    };
    assert.equal(formatoDoValorDaMassa(campo, [{ id: 'arquivo-1', format: 'XML' }]).digits, 2);
    assert.equal(
        formatoDoValorDaMassa({ ...campo, path: 'Speedy.ValorTotalParcela15' }, [{ id: 'arquivo-1', format: 'XML' }])
            .digits,
        0
    );
    assert.equal(
        formatoDoValorDaMassa(campo, [{ id: 'arquivo-1', format: 'JSON', contract: 'AC-PropostaResponse' }]).digits,
        0
    );
    assert.equal(
        formatoDoValorDaMassa({ ...campo, value: '123.45' }, [{ id: 'arquivo-1', format: 'BATCH' }]).digits,
        0
    );
});
