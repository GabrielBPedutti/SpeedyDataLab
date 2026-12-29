import test from 'node:test';
import assert from 'node:assert/strict';
import {diagnoseHdi, planReferences, validateCopy} from './hdiReferences.js';
import {sanitizeZip} from './zipWorkflow.js';

function fixture({duplicate = false, insurer = '46', same = false} = {}) {
    const quote = {CodigoSeguradora: 46, NumeroDocumento: '52998224725', Placa: 'ABC1234',
        NumeroCalculo: 101, NumeroCotacaoAutocompara: 'grupo-1'};
    const proposal = {CodigoSeguradora: insurer, NumeroCPFCGC10: quote.NumeroDocumento,
        NumeroPlacaAuto20: quote.Placa, NumeroCalculoAutocompara21: same ? 101 : 202,
        NumeroCotacaoAutocompara21: same ? 'grupo-1' : 'grupo-2', NumeroProposta05: '00321'};
    const files = [];
    const fields = [];
    function add(contract, data, prefix = '') {
        const id = 'arquivo-' + (files.length + 1);
        files.push({id, contract, encoding: 'UTF-8', name: id, contentBase64: btoa(JSON.stringify(data))});
        for (const [name, value] of Object.entries(data)) {
            const path = prefix + '/' + name;
            fields.push({name, path, id: id + ':' + path, value: String(value), editable: true, type: typeof value});
        }
    }
    add('ACHDI-CotacaoRequest', quote);
    add('AC-PropostaRequest', proposal);
    if (duplicate) add('ACHDI-CotacaoRequest', quote);
    const cases = [{product: 'ACHDI', movements: [{groups: [{fields}]}]}];
    return {files, cases, add};
}

test('HDI reconhece pares entre casos e separa outros produtos e candidatos ambíguos', () => {
    assert.equal(diagnoseHdi(fixture({same: true})).length, 0);
    assert.equal(diagnoseHdi(fixture({insurer: '142'})).length, 0);
    const pairs = diagnoseHdi(fixture({duplicate: true}));
    assert.equal(pairs.length, 2);
    assert.ok(pairs.every(pair => pair.ambiguous));
    const w = fixture();
    const fields = w.cases[0].movements[0].groups[0].fields;
    w.cases.push({product: 'ACHDI', movements: [{groups: [{fields: fields.splice(5)}]}]});
    assert.equal(diagnoseHdi(w)[0].ambiguous, false);
});

test('SOAP de proposta usa o número do corretor e preserva o identificador interno', () => {
    const w = fixture();
    w.add('ACHDI-SOAP-ConfPropostaSantander', {NumPropCorretor: '00456', NumCotacaoExterno: '999'},
        '/Envelope[0]/Body[1]/ConfPropostaSantander[2]/dsEntrada[3]/Documento[4]');
    const [pair] = diagnoseHdi(w);
    assert.equal(pair.refs[0].suggested, '101');
    assert.equal(pair.refs[2].suggested, '00456');
    assert.equal(pair.ambiguous, true);
});

test('confirmação SOAP isolada não substitui automaticamente o cálculo da cotação', () => {
    const w = fixture({same: true});
    const data = {NumCotacaoExterno: '303', 'Cliente/CPFCNPJ': '52998224725', 'Automovel/Placa': 'ABC1234'};
    w.add('ACHDI-SOAP-ConfPropostaSantanderResponse', data,
        '/Envelope[0]/Body[1]/ConfPropostaSantanderResponse[2]/dsSaida[3]/Documento[4]');
    assert.equal(diagnoseHdi(w)[0].ambiguous, true);
    w.add('ACHDI-SOAP-CalcularCotacaoSantanderResponse', data,
        '/Envelope[0]/Body[1]/CalcularCotacaoSantanderResponse[2]/dsSaida[3]/Documento[4]');
    const [pair] = diagnoseHdi(w);
    assert.equal(pair.ambiguous, false);
    assert.equal(pair.refs[0].suggested, '303');
    const edits = planReferences(pair, {calc: '303', group: 'grupo-1', proposal: '321'});
    assert.deepEqual(edits.map(edit => edit.index), [1, 2]);
});

test('prévia valida limites, verifica a cópia e rejeita alterações adicionais', () => {
    const w = fixture();
    const [pair] = diagnoseHdi(w);
    const values = {calc: '303', group: 'grupo-novo', proposal: '00011'};
    for (const calc of ['0', '1.5', '-1', '9223372036854775808']) {
        assert.throws(() => planReferences(pair, {...values, calc}));
    }
    assert.throws(() => planReferences(pair, {...values, group: 'x'.repeat(37)}));
    const edits = planReferences(pair, values);
    assert.equal(edits.length, 5);
    const files = w.files.map(file => {
        const data = JSON.parse(atob(file.contentBase64));
        for (const edit of edits.filter(e => e.fieldId.startsWith(file.id + ':'))) {
            data[edit.field.name] = edit.field.type === 'number' ? Number(edit.value) : edit.value;
        }
        return {...file, contentBase64: btoa(JSON.stringify(data))};
    });
    const result = {files, contentBase64: 'eA=='};
    validateCopy(w, result, edits);
    files[0].contentBase64 = btoa(atob(files[0].contentBase64).replace('ABC1234', 'DEF5678'));
    assert.throws(() => validateCopy(w, result, edits));
    assert.throws(() => validateCopy(w, {...result, files: []}, edits));
});

test('ZIP com pedidos passa pela revisão antes do download', async () => {
    const workspace = fixture();
    const entries = workspace.files.map((file, i) => ({...file, format: 'JSON', index: i+1, action: 'SANITIZED'}));
    const request = async path => {
        assert.equal(path, '/api/generation/workspace/zip-review');
        return {ok: true, json: async () => ({result: {partial: false, entries, contentBase64: 'eA=='}, workspace})};
    };
    const response = await sanitizeZip('eA==', request, undefined, [], {entries});
    assert.equal(diagnoseHdi(response.workspace).length, 1);
});
