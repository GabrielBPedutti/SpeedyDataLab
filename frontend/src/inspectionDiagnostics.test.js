import test from 'node:test';
import assert from 'node:assert/strict';
import {blockedEntriesMessage,fileInspectionError,inspectZip,projectOptions,sanitizeZip} from './zipWorkflow.js';

test('individual inspection uses the public diagnostic and a clear fallback',()=>{
 assert.equal(fileInspectionError({format:'UNSUPPORTED',diagnostic:'  Estrutura não reconhecida.  ',name:'PRIVATE'}),'Estrutura não reconhecida.');
 assert.match(fileInspectionError({format:'UNSUPPORTED',diagnostic:42,name:'PRIVATE'}),/política de sanitização/);
 assert.match(fileInspectionError({format:'JSON'}),/codificação/);
 assert.equal(fileInspectionError({format:'EMPTY'}),null);
 assert.match(fileInspectionError({format:'JSON',encoding:'UTF-8',diagnostic:'Contrato não reconhecido.'}),/Contrato não reconhecido/);
 assert.equal(fileInspectionError({format:'JSON',encoding:'UTF-8',contract:'PropostaRequest'}),null);
 assert.equal(fileInspectionError({format:'JSON',encoding:'UTF-8',candidates:['A','B']}),null);
});

test('blocked ZIP shows at most five indexes and public diagnostics',async()=>{
 const entries=Array.from({length:7},(_,i)=>({index:i+1,format:'UNSUPPORTED',name:'PRIVATE_NAME',value:'PRIVATE_VALUE',diagnostic:i===0?'Estrutura não reconhecida.':undefined}));
 let calls=0;
 await assert.rejects(inspectZip('PRIVATE_CONTENT',async()=>{calls++;return {ok:true,json:async()=>({entries})};}),error=>{
  assert.match(error.message,/Entrada 1: Estrutura não reconhecida/);
  assert.match(error.message,/Entrada 5:/);
  assert.doesNotMatch(error.message,/Entrada 6:|PRIVATE/);
  assert.match(error.message,/Mais 2 entrada/);
  return true;
 });
 assert.equal(calls,1);
});

test('invalid index and non-string diagnostics never render entry data',()=>{
 const message=blockedEntriesMessage([{index:'PRIVATE_INDEX',diagnostic:{value:'PRIVATE_VALUE'},name:'PRIVATE_NAME'}]);
 assert.match(message,/Entrada 1:/);
 assert.doesNotMatch(message,/PRIVATE/);
});

test('project selection and strict ZIP export remain available',async()=>{
 const catalog={sensitiveRules:{rules:[{format:'JSON',layout:'PropostaCoberturaRequest',project:'ACSA'}]}};
 assert.deepEqual(projectOptions(catalog,'PropostaRequest'),['ACSA','ACAllianz','ACHDI','ACZurich']);
 const inventory={entries:[{index:1,format:'JSON',encoding:'UTF-8',contract:'PropostaRequest'}]};
 const request=async(path,options)=>{
  assert.equal(path,'/api/sanitize/zip');
  assert.deepEqual(JSON.parse(options.body),{contentBase64:'eA==',preservePaths:true,copyUnsupported:false,entries:[{index:1,project:'ACSA'}]});
  return {ok:true,json:async()=>({partial:false,contentBase64:'eA==',entries:[{index:1,action:'SANITIZED'}]})};
 };
 assert.equal((await sanitizeZip('eA==',request,()=>{},[{index:1,project:'ACSA'}],inventory)).partial,false);
});

test('incompatible UTF-8 batch is blocked before export even with a known layout',async()=>{
 const entry={index:3,format:'BATCH',layout:'ACHDI',encoding:'UTF-8',diagnostic:'Batch UTF-8 com caracteres que ocupam mais de um byte.'};
 assert.match(fileInspectionError(entry),/UTF-8/);
 let calls=0;
 await assert.rejects(inspectZip('ignored',async()=>{calls++;return {ok:true,json:async()=>({entries:[entry]})};}),/Entrada 3: Batch UTF-8/);
 assert.equal(calls,1);
});
