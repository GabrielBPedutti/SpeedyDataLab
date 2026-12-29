import test from 'node:test';
import assert from 'node:assert/strict';
import {
    blockedEntriesMessage as mensagemDeEntradasBloqueadas,
    fileInspectionError as erroDeInspecaoDeArquivo,
    inspectZip as inspecionarZip,
    projectOptions as opcoesDeProjeto,
    sanitizeZip as sanitizarZip
} from './zipWorkflow.js';

test('individual inspection uses the public diagnostic and a clear fallback', () => {
    assert.equal(
        erroDeInspecaoDeArquivo({
            format: 'UNSUPPORTED',
            diagnostic: '  Estrutura não reconhecida.  ',
            name: 'PRIVATE'
        }),
        'Estrutura não reconhecida.'
    );
    assert.match(
        erroDeInspecaoDeArquivo({ format: 'UNSUPPORTED', diagnostic: 42, name: 'PRIVATE' }),
        /política de sanitização/
    );
    assert.match(erroDeInspecaoDeArquivo({ format: 'JSON' }), /codificação/);
    assert.equal(erroDeInspecaoDeArquivo({ format: 'EMPTY' }), null);
    assert.match(
        erroDeInspecaoDeArquivo({ format: 'JSON', encoding: 'UTF-8', diagnostic: 'Contrato não reconhecido.' }),
        /Contrato não reconhecido/
    );
    assert.equal(erroDeInspecaoDeArquivo({ format: 'JSON', encoding: 'UTF-8', contract: 'PropostaRequest' }), null);
    assert.equal(erroDeInspecaoDeArquivo({ format: 'JSON', encoding: 'UTF-8', candidates: ['A', 'B'] }), null);
});

test('blocked ZIP shows at most five indexes and public diagnostics', async () => {
    const entradas = Array.from({ length: 7 }, (_, indiceItem) => ({
        index: indiceItem + 1,
        format: 'UNSUPPORTED',
        name: 'PRIVATE_NAME',
        value: 'PRIVATE_VALUE',
        diagnostic: indiceItem === 0 ? 'Estrutura não reconhecida.' : undefined
    }));
    let chamadas = 0;

    await assert.rejects(
        inspecionarZip('PRIVATE_CONTENT', async () => {
            chamadas++;
            return { ok: true, json: async () => ({ entries: entradas }) };
        }),
        erro => {
            assert.match(erro.message, /Entrada 1: Estrutura não reconhecida/);
            assert.match(erro.message, /Entrada 5:/);
            assert.doesNotMatch(erro.message, /Entrada 6:|PRIVATE/);
            assert.match(erro.message, /Mais 2 entrada/);

            return true;
        }
    );
    assert.equal(chamadas, 1);
});

test('invalid index and non-string diagnostics never render entry data', () => {
    const mensagem = mensagemDeEntradasBloqueadas([
        { index: 'PRIVATE_INDEX', diagnostic: { value: 'PRIVATE_VALUE' }, name: 'PRIVATE_NAME' }
    ]);
    assert.match(mensagem, /Entrada 1:/);
    assert.doesNotMatch(mensagem, /PRIVATE/);
});

test('project selection and strict ZIP export remain available', async () => {
    const catalogo = {
        sensitiveRules: { rules: [{ format: 'JSON', layout: 'PropostaCoberturaRequest', project: 'ACSA' }] }
    };
    assert.deepEqual(opcoesDeProjeto(catalogo, 'PropostaRequest'), ['ACSA', 'ACAllianz', 'ACHDI', 'ACZurich']);

    const inventario = { entries: [{ index: 1, format: 'JSON', encoding: 'UTF-8', contract: 'PropostaRequest' }] };
    const requisicao = async (caminho, opcoes) => {
        assert.equal(caminho, '/api/sanitize/zip');
        assert.deepEqual(JSON.parse(opcoes.body), {
            contentBase64: 'eA==',
            preservePaths: true,
            copyUnsupported: false,
            entries: [{ index: 1, project: 'ACSA' }]
        });

        return {
            ok: true,
            json: async () => ({ partial: false, contentBase64: 'eA==', entries: [{ index: 1, action: 'SANITIZED' }] })
        };
    };

    assert.equal(
        (await sanitizarZip('eA==', requisicao, () => {}, [{ index: 1, project: 'ACSA' }], inventario)).partial,
        false
    );
});

test('incompatible UTF-8 batch is blocked before export even with a known layout', async () => {
    const entrada = {
        index: 3,
        format: 'BATCH',
        layout: 'ACHDI',
        encoding: 'UTF-8',
        diagnostic: 'Batch UTF-8 com caracteres que ocupam mais de um byte.'
    };
    assert.match(erroDeInspecaoDeArquivo(entrada), /UTF-8/);

    let chamadas = 0;

    await assert.rejects(
        inspecionarZip('ignored', async () => {
            chamadas++;
            return { ok: true, json: async () => ({ entries: [entrada] }) };
        }),
        /Entrada 3: Batch UTF-8/
    );
    assert.equal(chamadas, 1);
});
