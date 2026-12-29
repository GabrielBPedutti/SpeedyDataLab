import test from 'node:test';
import assert from 'node:assert/strict';
import {
    changeWorkspaceField as alterarCampoDaMassa,
    caseEdits as edicoesDoCaso,
    revertCase as reverterCaso,
    workspaceFieldSections as secoesDeCamposDaMassa
} from './massaWorkspace.js';

const isEditavel = { id: 'insured-1', value: 'Célia', editable: true };
const isBloqueado = { id: 'header', value: '001', editable: false };
const selecionado = { movements: [{ groups: [{ fields: [isEditavel, isBloqueado] }] }] };

test('only edits from the selected proposal are exported, including intentional empty values', () => {
    const edicoes = alterarCampoDaMassa({ 'other-proposal': 'Outro' }, isEditavel, '');
    assert.deepEqual(edicoesDoCaso(selecionado, edicoes), [{ fieldId: 'insured-1', value: '' }]);
});

test('undoing restores the sanitized baseline and preserves other proposals', () => {
    const edicoes = alterarCampoDaMassa({ 'other-proposal': 'Outro' }, isEditavel, 'Maria');
    assert.deepEqual(alterarCampoDaMassa(edicoes, isEditavel, 'Célia'), { 'other-proposal': 'Outro' });
    assert.deepEqual(reverterCaso(selecionado, edicoes), { 'other-proposal': 'Outro' });
});

test('read-only fields cannot enter export edits', () => {
    assert.deepEqual(alterarCampoDaMassa({}, isBloqueado, '002'), {});
    assert.deepEqual(edicoesDoCaso(selecionado, { header: '002' }), []);
});

test('vehicle essentials precede technical fields and all fields remain available', () => {
    const campos = Array.from({ length: 15 }, (_, indice) => ({
        id: 'technical-' + indice,
        name: 'IndicadorLogotipo' + indice
    }));
    campos.push({ id: 'plate', name: 'NumeroPlacaAuto20' }, { id: 'chassis', name: 'NumeroChassi20' });

    const grupo = { label: 'Veículo', fields: campos };
    const secoes = secoesDeCamposDaMassa(grupo);

    assert.deepEqual(
        secoes.main.slice(0, 2).map(campo => campo.id),
        ['plate', 'chassis']
    );
    assert.equal(secoes.main.length, 12);
    assert.equal(secoes.more.length, 5);
    assert.equal(new Set([...secoes.main, ...secoes.more].map(campo => campo.id)).size, campos.length);
    assert.equal(secoesDeCamposDaMassa(grupo, true).main.length, campos.length);
    assert.equal(secoesDeCamposDaMassa(grupo, true).more.length, 0);
    assert.equal(grupo.fields[0].id, 'technical-0');
});
