import test from 'node:test';
import assert from 'node:assert/strict';
import {
    dateInput as formatarDataParaEntrada,
    journeyFromBundle as montarJornadaDoPacote,
    historyRecord as registroDoHistorico,
    formFromBundle as montarFormularioDoPacote
} from './bundleForm.js';

const produto = { channels: ['XML', 'BATCH'], profiles: ['RCF'] };

test('reopening preserves occurrence IDs and global customizations without mutating the saved bundle', () => {
    const pacote = {
        spec: {
            channel: 'XML',
            profile: 'RCF',
            options: { branch: '007' },
            overrides: { shared: 'value' },
            mutations: [{ id: 'EMPTY_LINE' }],
            journey: [{ id: 'original', movement: 'EMISSAO', options: { policyNumber: '123456' }, mutations: [] }]
        }
    };
    const estadoInicial = structuredClone(pacote);
    const itens = montarJornadaDoPacote(pacote, produto);

    assert.equal(itens[0].id, 'original');
    assert.equal(itens[0].channel, 'XML');
    assert.deepEqual(itens[0].options, { branch: '007', policyNumber: '123456' });
    assert.deepEqual(itens[0].mutations, []);
    assert.deepEqual(montarFormularioDoPacote(pacote, produto).mutations, [{ id: 'EMPTY_LINE' }]);
    itens[0].options.branch = '001';
    assert.deepEqual(pacote, estadoInicial);
});

test('legacy proposal and DOC steps reopen as one emission, repeated movements stay independent', () => {
    const itens = montarJornadaDoPacote(
        {
            spec: { channel: 'BATCH', profile: 'RCF', movements: ['EMISSAO', 'ENDOSSO', 'ENDOSSO'] },
            steps: [{ movement: 'EMISSAO' }, { movement: 'EMISSAO' }]
        },
        produto
    );
    assert.deepEqual(
        itens.map(ocorrencia => ocorrencia.movement),
        ['EMISSAO', 'ENDOSSO', 'ENDOSSO']
    );
    assert.equal(new Set(itens.map(ocorrencia => ocorrencia.id)).size, 3);
});

test('history accepts both database key casing and serialized dates', () => {
    assert.equal(formatarDataParaEntrada([2026, 10, 5]), '2026-10-05');
    assert.equal(formatarDataParaEntrada('2026-10-05'), '2026-10-05');
    assert.deepEqual(registroDoHistorico({ ID: 'id', KIND: 'BUNDLE', STATUS: 'GENERATED', CREATED_AT: 'date' }), {
        id: 'id',
        kind: 'BUNDLE',
        status: 'GENERATED',
        createdAt: 'date'
    });
});

test('legacy online emission retains its channel and continuity uses batch', () => {
    const itens = montarJornadaDoPacote(
        { spec: { channel: 'XML', profile: 'CASCO', movements: ['EMISSAO', 'ENDOSSO'] } },
        produto
    );
    assert.deepEqual(
        itens.map(ocorrencia => ocorrencia.channel),
        ['XML', 'BATCH']
    );
    assert.deepEqual(
        itens.map(ocorrencia => ocorrencia.profile),
        ['CASCO', 'CASCO']
    );
});

test('global journey mutations stay global and are not multiplied by restored occurrences', () => {
    const pacote = {
        spec: {
            journey: [
                { id: 'a', movement: 'EMISSAO', channel: 'XML', profile: 'RCF' },
                { id: 'b', movement: 'ENDOSSO', channel: 'BATCH', profile: 'RCF' }
            ],
            mutations: [{ id: 'MOVEMENT_REORDER', parameters: {} }]
        }
    };
    const restaurado = montarFormularioDoPacote(pacote, produto);

    assert.equal(restaurado.mutations.length, 1);
    assert.ok(restaurado.journey.every(item => item.mutations.length === 0));
    restaurado.mutations[0].parameters.changed = true;
    assert.deepEqual(pacote.spec.mutations[0].parameters, {});
});
