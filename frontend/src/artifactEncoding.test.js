import test from 'node:test';import assert from 'node:assert/strict';
import {decodeArtifact} from './artifactEncoding.js';
const artifact=(encoding,bytes)=>({encoding,contentBase64:Buffer.from(bytes).toString('base64')});
test('preview respects Latin1 and Windows1252 distinct byte mappings',()=>{
 assert.equal(decodeArtifact(artifact('ISO-8859-1',[0x4a,0x6f,0x73,0xe9,0x80])),'José\u0080');
 assert.equal(decodeArtifact(artifact('windows-1252',[0xe9,0x80])),'é€');
 assert.equal(decodeArtifact(artifact('UTF-8',[0xef,0xbb,0xbf,0xc3,0xa9])),'\ufeffé');
});
