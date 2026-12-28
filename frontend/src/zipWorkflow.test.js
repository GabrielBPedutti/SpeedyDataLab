import test from 'node:test';
import assert from 'node:assert/strict';
import {sanitizeZip,projectOptions,loadProjectCatalog,inspectZip} from './zipWorkflow.js';
test('inspect first and request strict sanitization',async()=>{
 const calls=[];const request=async(path,options)=>{calls.push({path,body:JSON.parse(options.body)});return {ok:true,json:async()=>path.endsWith('/inspect')?{entries:[{index:1,format:'JSON',encoding:'UTF-8',contract:'test'}]}:{partial:false,entries:[{index:1,action:'SANITIZED'}],contentBase64:'eA=='}}};
 const result=await sanitizeZip('original',request);assert.equal(calls[0].path,'/api/sanitize/zip/inspect');assert.deepEqual(calls[1].body,{contentBase64:'original',preservePaths:true,copyUnsupported:false});assert.equal(result.entries[0].action,'SANITIZED');
});
test('unsupported entries block before export',async()=>{let count=0;await assert.rejects(sanitizeZip('original',async()=>{count++;return {ok:true,json:async()=>({entries:[{index:1,format:'UNSUPPORTED'}]})}}),/bloqueada/);assert.equal(count,1)});
test('partial or copied results cannot be downloaded',async()=>{for(const result of [{partial:true,entries:[{index:1,action:'SANITIZED'}]},{partial:false,entries:[{index:1,action:'COPIED_UNCHANGED'}]},{partial:false,entries:[]}]){await assert.rejects(sanitizeZip('original',async path=>({ok:true,json:async()=>path.endsWith('/inspect')?{entries:[{index:1,format:'EMPTY'}]}:{...result,contentBase64:'eA=='}})),/bloqueada/)}});
test('invalid ZIP inspection still blocks output',async()=>{let count=0;await assert.rejects(sanitizeZip('bad',async()=>{count++;return {ok:false,json:async()=>({error:'ZIP invalido'})}}),/ZIP invalido/);assert.equal(count,1)});
test('project choices appear only for shared JSON contracts with specific rules',async()=>{
 const catalog={sensitiveRules:{rules:[{project:'ACHDI',format:'JSON',layout:'CotacaoRequest'},{project:'AC',format:'JSON',layout:'CrivoRequest'},{project:'SA',format:'XML',layout:'SOAP-SA'}]}};
 let path;assert.deepEqual(await loadProjectCatalog(async p=>{path=p;return {ok:true,json:async()=>catalog}}),catalog);assert.equal(path,'/api/sanitize/catalog');
 assert.deepEqual(projectOptions(catalog,'CotacaoRequest'),['ACSA','ACAllianz','ACHDI','ACZurich']);
 assert.deepEqual(projectOptions(catalog,'CrivoRequest'),[]);assert.deepEqual(projectOptions(catalog,'SOAP-SA'),[]);
});
test('sends selected projects by original index and leaves defaults unchanged',async()=>{
 const calls=[];const inventory={entries:[{index:2,format:'JSON',encoding:'UTF-8',contract:'CotacaoRequest'},{index:5,format:'XML',encoding:'UTF-8'}]};
 const request=async(path,options)=>{calls.push({path,body:JSON.parse(options.body)});return {ok:true,json:async()=>path.endsWith('/inspect')?inventory:{partial:false,entries:[{index:2,action:'SANITIZED'},{index:5,action:'SANITIZED'}],contentBase64:'eA=='}}};
 const inspected=await inspectZip('original',request);
 await sanitizeZip('original',request,()=>{},[{index:2,project:'ACHDI'},{index:5,project:'ACSA'}],inspected);
 assert.deepEqual(calls[1].body,{contentBase64:'original',preservePaths:true,copyUnsupported:false,entries:[{index:2,project:'ACHDI'}]});
 await sanitizeZip('original',request,()=>{},[],inspected);
 assert.deepEqual(calls[2].body,{contentBase64:'original',preservePaths:true,copyUnsupported:false});
});

test('regras de parcelas oferecem projeto na proposta',()=>{
 const catalog={sensitiveRules:{rules:[{format:'JSON',layout:'PropostaParcelaRequest',project:'ACAllianz'}]}};
 assert.ok(projectOptions(catalog,'PropostaRequest').includes('ACAllianz'));
});
