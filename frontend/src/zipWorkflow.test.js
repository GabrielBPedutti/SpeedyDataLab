import test from 'node:test';
import assert from 'node:assert/strict';
import {
    sanitizeZip as sanitizarZip,
    projectOptions as opcoesDeProjeto,
    loadProjectCatalog as carregarCatalogoDeProjetos,
    inspectZip as inspecionarZip
} from './zipWorkflow.js';

test('inspect first and request strict sanitization', async () => {
    const chamadas = [];
    const requisicao = async (caminho, opcoes) => {
        chamadas.push({ path: caminho, body: JSON.parse(opcoes.body) });

        return {
            ok: true,
            json: async () =>
                caminho.endsWith('/inspect')
                    ? { entries: [{ index: 1, format: 'JSON', encoding: 'UTF-8', contract: 'test' }] }
                    : { partial: false, entries: [{ index: 1, action: 'SANITIZED' }], contentBase64: 'eA==' }
        };
    };
    const resultado = await sanitizarZip('original', requisicao);

    assert.equal(chamadas[0].path, '/api/sanitize/zip/inspect');
    assert.deepEqual(chamadas[1].body, { contentBase64: 'original', preservePaths: true, copyUnsupported: false });
    assert.equal(resultado.entries[0].action, 'SANITIZED');
});

test('unsupported entries block before export', async () => {
    let quantidade = 0;

    await assert.rejects(
        sanitizarZip('original', async () => {
            quantidade++;
            return { ok: true, json: async () => ({ entries: [{ index: 1, format: 'UNSUPPORTED' }] }) };
        }),
        /bloqueada/
    );
    assert.equal(quantidade, 1);
});

test('partial or copied results cannot be downloaded', async () => {
    for (const resultado of [
        { partial: true, entries: [{ index: 1, action: 'SANITIZED' }] },
        { partial: false, entries: [{ index: 1, action: 'COPIED_UNCHANGED' }] },
        { partial: false, entries: [] }
    ]) {
        await assert.rejects(
            sanitizarZip('original', async caminho => ({
                ok: true,
                json: async () =>
                    caminho.endsWith('/inspect')
                        ? { entries: [{ index: 1, format: 'EMPTY' }] }
                        : { ...resultado, contentBase64: 'eA==' }
            })),
            /bloqueada/
        );
    }
});

test('invalid ZIP inspection still blocks output', async () => {
    let quantidade = 0;

    await assert.rejects(
        sanitizarZip('bad', async () => {
            quantidade++;
            return { ok: false, json: async () => ({ error: 'ZIP invalido' }) };
        }),
        /ZIP invalido/
    );
    assert.equal(quantidade, 1);
});

test('project choices appear only for shared JSON contracts with specific rules', async () => {
    const catalogo = {
        sensitiveRules: {
            rules: [
                { project: 'ACHDI', format: 'JSON', layout: 'CotacaoRequest' },
                { project: 'AC', format: 'JSON', layout: 'CrivoRequest' },
                { project: 'SA', format: 'XML', layout: 'SOAP-SA' }
            ]
        }
    };
    let caminho;

    assert.deepEqual(
        await carregarCatalogoDeProjetos(async rota => {
            caminho = rota;
            return { ok: true, json: async () => catalogo };
        }),
        catalogo
    );
    assert.equal(caminho, '/api/sanitize/catalog');
    assert.deepEqual(opcoesDeProjeto(catalogo, 'CotacaoRequest'), ['ACSA', 'ACAllianz', 'ACHDI', 'ACZurich']);
    assert.deepEqual(opcoesDeProjeto(catalogo, 'CrivoRequest'), []);
    assert.deepEqual(opcoesDeProjeto(catalogo, 'SOAP-SA'), []);
});

test('sends selected projects by original index and leaves defaults unchanged', async () => {
    const chamadas = [];
    const inventario = {
        entries: [
            { index: 2, format: 'JSON', encoding: 'UTF-8', contract: 'CotacaoRequest' },
            { index: 5, format: 'XML', encoding: 'UTF-8' }
        ]
    };
    const requisicao = async (caminho, opcoes) => {
        chamadas.push({ path: caminho, body: JSON.parse(opcoes.body) });

        return {
            ok: true,
            json: async () =>
                caminho.endsWith('/inspect')
                    ? inventario
                    : {
                          partial: false,
                          entries: [
                              { index: 2, action: 'SANITIZED' },
                              { index: 5, action: 'SANITIZED' }
                          ],
                          contentBase64: 'eA=='
                      }
        };
    };
    const inspecionado = await inspecionarZip('original', requisicao);

    await sanitizarZip(
        'original',
        requisicao,
        () => {},
        [
            { index: 2, project: 'ACHDI' },
            { index: 5, project: 'ACSA' }
        ],
        inspecionado
    );
    assert.deepEqual(chamadas[1].body, {
        contentBase64: 'original',
        preservePaths: true,
        copyUnsupported: false,
        entries: [{ index: 2, project: 'ACHDI' }]
    });
    await sanitizarZip('original', requisicao, () => {}, [], inspecionado);
    assert.deepEqual(chamadas[2].body, { contentBase64: 'original', preservePaths: true, copyUnsupported: false });
});

test('regras de parcelas oferecem projeto na proposta', () => {
    const catalogo = {
        sensitiveRules: { rules: [{ format: 'JSON', layout: 'PropostaParcelaRequest', project: 'ACAllianz' }] }
    };
    assert.ok(opcoesDeProjeto(catalogo, 'PropostaRequest').includes('ACAllianz'));
});
