import test from 'node:test';
import assert from 'node:assert/strict';
import {
    diagnoseHdi as diagnosticarReferenciasHdi,
    planReferences as planejarReferencias,
    validateCopy as validarCopia
} from './hdiReferences.js';
import { sanitizeZip as sanitizarZip } from './zipWorkflow.js';

function criarMassaDeTeste({
    duplicate: isDuplicado = false,
    insurer: seguradora = '46',
    same: isMesmoValor = false
} = {}) {
    const cotacao = {
        CodigoSeguradora: 46,
        NumeroDocumento: '52998224725',
        Placa: 'ABC1234',
        NumeroCalculo: 101,
        NumeroCotacaoAutocompara: 'grupo-1'
    };
    const proposta = {
        CodigoSeguradora: seguradora,
        NumeroCPFCGC10: cotacao.NumeroDocumento,
        NumeroPlacaAuto20: cotacao.Placa,
        NumeroCalculoAutocompara21: isMesmoValor ? 101 : 202,
        NumeroCotacaoAutocompara21: isMesmoValor ? 'grupo-1' : 'grupo-2',
        NumeroProposta05: '00321'
    };
    const arquivos = [];
    const campos = [];

    function adicionar(contrato, dados, prefixo = '') {
        const id = 'arquivo-' + (arquivos.length + 1);

        arquivos.push({
            id,
            contract: contrato,
            encoding: 'UTF-8',
            name: id,
            contentBase64: btoa(JSON.stringify(dados))
        });

        for (const [nome, valor] of Object.entries(dados)) {
            const caminho = prefixo + '/' + nome;

            campos.push({
                name: nome,
                path: caminho,
                id: id + ':' + caminho,
                value: String(valor),
                editable: true,
                type: typeof valor
            });
        }
    }

    adicionar('ACHDI-CotacaoRequest', cotacao);
    adicionar('AC-PropostaRequest', proposta);
    if (isDuplicado) {
        adicionar('ACHDI-CotacaoRequest', cotacao);
    }

    const casos = [{ product: 'ACHDI', movements: [{ groups: [{ fields: campos }] }] }];

    return { files: arquivos, cases: casos, add: adicionar };
}

test('HDI reconhece pares entre casos e separa outros produtos e candidatos ambíguos', () => {
    assert.equal(diagnosticarReferenciasHdi(criarMassaDeTeste({ same: true })).length, 0);
    assert.equal(diagnosticarReferenciasHdi(criarMassaDeTeste({ insurer: '142' })).length, 0);

    const pares = diagnosticarReferenciasHdi(criarMassaDeTeste({ duplicate: true }));

    assert.equal(pares.length, 2);
    assert.ok(pares.every(par => par.ambiguous));

    const massaDeTeste = criarMassaDeTeste();
    const campos = massaDeTeste.cases[0].movements[0].groups[0].fields;

    massaDeTeste.cases.push({ product: 'ACHDI', movements: [{ groups: [{ fields: campos.splice(5) }] }] });
    assert.equal(diagnosticarReferenciasHdi(massaDeTeste)[0].ambiguous, false);
});

test('SOAP de proposta usa o número do corretor e preserva o identificador interno', () => {
    const massaDeTeste = criarMassaDeTeste();

    massaDeTeste.add(
        'ACHDI-SOAP-ConfPropostaSantander',
        { NumPropCorretor: '00456', NumCotacaoExterno: '999' },
        '/Envelope[0]/Body[1]/ConfPropostaSantander[2]/dsEntrada[3]/Documento[4]'
    );

    const [par] = diagnosticarReferenciasHdi(massaDeTeste);

    assert.equal(par.refs[0].suggested, '101');
    assert.equal(par.refs[2].suggested, '00456');
    assert.equal(par.ambiguous, true);
});

test('confirmação SOAP isolada não substitui automaticamente o cálculo da cotação', () => {
    const massaDeTeste = criarMassaDeTeste({ same: true });
    const dados = { NumCotacaoExterno: '303', 'Cliente/CPFCNPJ': '52998224725', 'Automovel/Placa': 'ABC1234' };

    massaDeTeste.add(
        'ACHDI-SOAP-ConfPropostaSantanderResponse',
        dados,
        '/Envelope[0]/Body[1]/ConfPropostaSantanderResponse[2]/dsSaida[3]/Documento[4]'
    );
    assert.equal(diagnosticarReferenciasHdi(massaDeTeste)[0].ambiguous, true);
    massaDeTeste.add(
        'ACHDI-SOAP-CalcularCotacaoSantanderResponse',
        dados,
        '/Envelope[0]/Body[1]/CalcularCotacaoSantanderResponse[2]/dsSaida[3]/Documento[4]'
    );

    const [par] = diagnosticarReferenciasHdi(massaDeTeste);

    assert.equal(par.ambiguous, false);
    assert.equal(par.refs[0].suggested, '303');

    const edicoes = planejarReferencias(par, { calc: '303', group: 'grupo-1', proposal: '321' });

    assert.deepEqual(
        edicoes.map(edicaoAtual => edicaoAtual.index),
        [1, 2]
    );
});

test('prévia valida limites, verifica a cópia e rejeita alterações adicionais', () => {
    const massaDeTeste = criarMassaDeTeste();
    const [par] = diagnosticarReferenciasHdi(massaDeTeste);
    const valores = { calc: '303', group: 'grupo-novo', proposal: '00011' };

    for (const calculo of ['0', '1.5', '-1', '9223372036854775808']) {
        assert.throws(() => planejarReferencias(par, { ...valores, calc: calculo }));
    }

    assert.throws(() => planejarReferencias(par, { ...valores, group: 'x'.repeat(37) }));

    const edicoes = planejarReferencias(par, valores);

    assert.equal(edicoes.length, 5);

    const arquivos = massaDeTeste.files.map(arquivo => {
        const dados = JSON.parse(atob(arquivo.contentBase64));

        for (const edicaoAtual of edicoes.filter(edicao => edicao.fieldId.startsWith(arquivo.id + ':'))) {
            dados[edicaoAtual.field.name] =
                edicaoAtual.field.type === 'number' ? Number(edicaoAtual.value) : edicaoAtual.value;
        }

        return { ...arquivo, contentBase64: btoa(JSON.stringify(dados)) };
    });
    const resultado = { files: arquivos, contentBase64: 'eA==' };

    validarCopia(massaDeTeste, resultado, edicoes);
    arquivos[0].contentBase64 = btoa(atob(arquivos[0].contentBase64).replace('ABC1234', 'DEF5678'));
    assert.throws(() => validarCopia(massaDeTeste, resultado, edicoes));
    assert.throws(() => validarCopia(massaDeTeste, { ...resultado, files: [] }, edicoes));
});

test('ZIP com pedidos passa pela revisão antes do download', async () => {
    const areaDeTrabalho = criarMassaDeTeste();
    const entradas = areaDeTrabalho.files.map((arquivo, indiceItem) => ({
        ...arquivo,
        format: 'JSON',
        index: indiceItem + 1,
        action: 'SANITIZED'
    }));
    const requisicao = async caminho => {
        assert.equal(caminho, '/api/generation/workspace/zip-review');

        return {
            ok: true,
            json: async () => ({
                result: { partial: false, entries: entradas, contentBase64: 'eA==' },
                workspace: areaDeTrabalho
            })
        };
    };
    const resposta = await sanitizarZip('eA==', requisicao, undefined, [], { entries: entradas });

    assert.equal(diagnosticarReferenciasHdi(resposta.workspace).length, 1);
});
