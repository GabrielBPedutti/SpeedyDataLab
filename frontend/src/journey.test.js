import test from 'node:test';
import assert from 'node:assert/strict';
import {
    createMovement as criarMovimento,
    moveOccurrence as moverOcorrencia,
    journeyReferences as resolverReferenciasDaJornada,
    journeyInputIssue as validarEntradaDaJornada,
    movementChannels as canaisDoMovimento,
    scenarioFromJourney as montarCenarioDaJornada
} from './journey.js';

const sa = {
    id: 'SA',
    channels: ['XML', 'BATCH'],
    profiles: ['RCF'],
    movements: ['EMISSAO', 'ENDOSSO', 'RENOVACAO', 'CANCELAMENTO']
};

test('repeated movements retain occurrence IDs and correct renewal source', () => {
    const itens = ['EMISSAO', 'ENDOSSO', 'ENDOSSO', 'RENOVACAO', 'ENDOSSO', 'RENOVACAO', 'CANCELAMENTO'].map(
        (movimentoAtual, indiceItem) => criarMovimento(sa, movimentoAtual, 'movement-' + (indiceItem + 1))
    );
    const linhasDaJornada = resolverReferenciasDaJornada(itens);

    assert.equal(linhasDaJornada[4].source.id, 'movement-4');
    assert.equal(linhasDaJornada[6].source.id, 'movement-6');
    assert.ok(linhasDaJornada.every(referenciaAtual => !referenciaAtual.issue));

    const especificacao = montarCenarioDaJornada('SA', itens, '1589', '2026-09-30');

    assert.equal(especificacao.journey.length, 7);
    assert.equal(especificacao.movements.filter(movimentoAtual => movimentoAtual === 'ENDOSSO').length, 3);
});

test('invalid reorder and missing explicit reference are reported', () => {
    const emissao = criarMovimento(sa);
    const fim = criarMovimento(sa, 'ENDOSSO', 'end');

    assert.throws(() => montarCenarioDaJornada('SA', [fim, emissao], '1', '2026-09-30'), /emissão anterior/);
    fim.referenceStep = 'removed';
    assert.ok(resolverReferenciasDaJornada([emissao, fim])[1].issue.includes('removida'));
});

test('Zurich only offers Java movements and mutation parameters are parsed', () => {
    assert.deepEqual(canaisDoMovimento({ channels: ['JSON'] }, 'ENDOSSO'), []);

    const item = criarMovimento(sa);

    item.mutations = [{ id: 'FIELD_VALUE', parameters: {}, parameterText: '{"value":"99"}' }];
    assert.deepEqual(montarCenarioDaJornada('SA', [item], '1', '2026-09-30').journey[0].mutations[0].parameters, {
        value: '99'
    });
});

test('drag reorder preserves settings and explicit references in both directions', () => {
    const itens = ['EMISSAO', 'ENDOSSO', 'ENDOSSO', 'RENOVACAO'].map((movimentoAtual, indiceItem) =>
        criarMovimento(sa, movimentoAtual, 'm' + indiceItem)
    );
    itens[1].options.endorsementNumber = '17';
    itens[2].referenceStep = 'm0';

    const reordenados = moverOcorrencia(itens, 'm1', 'm3', true);

    assert.deepEqual(
        reordenados.map(ocorrencia => ocorrencia.id),
        ['m0', 'm2', 'm3', 'm1']
    );
    assert.equal(reordenados[3], itens[1]);
    assert.equal(reordenados[3].options.endorsementNumber, '17');
    assert.equal(reordenados[1].referenceStep, 'm0');
    assert.deepEqual(
        moverOcorrencia(reordenados, 'm1', 'm2').map(ocorrencia => ocorrencia.id),
        itens.map(ocorrencia => ocorrencia.id)
    );
    assert.equal(moverOcorrencia(itens, 'missing', 'm1'), itens);
    assert.equal(moverOcorrencia(itens, 'm1', 'm1'), itens);
    assert.deepEqual(
        itens.map(ocorrencia => ocorrencia.id),
        ['m0', 'm1', 'm2', 'm3']
    );
});

test('missing or impossible reference dates are rejected before generation', () => {
    for (const dataReferencia of ['', '2026-02-30', 'not-a-date']) {
        assert.throws(
            () => montarCenarioDaJornada('SA', [criarMovimento(sa)], '1', dataReferencia),
            /data de referência/
        );
    }
});

test('invalid numeric choices in an unselected movement are rejected before generation', () => {
    const itens = [criarMovimento(sa, 'EMISSAO', 'first'), criarMovimento(sa, 'ENDOSSO', 'second')];
    itens[0].options.installments = 0;
    assert.equal(validarEntradaDaJornada(itens).id, 'first');
    assert.throws(() => montarCenarioDaJornada('SA', itens, '1', '2026-10-05'), /parcelas/);
    itens[0].options.installments = 2;
    assert.equal(validarEntradaDaJornada(itens), null);
});

test('unchanged imported negative values can replay while new invalid edits are rejected', () => {
    const item = criarMovimento(sa);

    item.options = {
        commissionBasisPoints: 20000,
        __sourceArtifacts: [{}],
        __sourceOptions: { commissionBasisPoints: 20000 }
    };
    assert.equal(validarEntradaDaJornada([item]), null);
    item.options.commissionBasisPoints = 20001;
    assert.equal(validarEntradaDaJornada([item]).id, item.id);
});
