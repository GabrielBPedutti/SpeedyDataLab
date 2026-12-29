import test from 'node:test';
import assert from 'node:assert/strict';
import { decodeArtifact as decodificarArtefato } from './artifactEncoding.js';

const artefato = (codificacao, bytes) => ({
    encoding: codificacao,
    contentBase64: Buffer.from(bytes).toString('base64')
});

test('preview respects Latin1 and Windows1252 distinct byte mappings', () => {
    assert.equal(decodificarArtefato(artefato('ISO-8859-1', [0x4a, 0x6f, 0x73, 0xe9, 0x80])), 'José\u0080');
    assert.equal(decodificarArtefato(artefato('windows-1252', [0xe9, 0x80])), 'é€');
    assert.equal(decodificarArtefato(artefato('UTF-8', [0xef, 0xbb, 0xbf, 0xc3, 0xa9])), '\ufeffé');
});
