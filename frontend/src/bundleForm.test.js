import test from 'node:test';
import assert from 'node:assert/strict';
import {dateInput,journeyFromBundle,historyRecord,formFromBundle} from './bundleForm.js';
const product={channels:['XML','BATCH'],profiles:['RCF']};
test('reopening preserves occurrence IDs and global customizations without mutating the saved bundle',()=>{
 const bundle={spec:{channel:'XML',profile:'RCF',options:{branch:'007'},overrides:{shared:'value'},mutations:[{id:'EMPTY_LINE'}],journey:[{id:'original',movement:'EMISSAO',options:{policyNumber:'123456'},mutations:[]}]}};
 const snapshot=structuredClone(bundle),items=journeyFromBundle(bundle,product);
 assert.equal(items[0].id,'original');assert.equal(items[0].channel,'XML');
 assert.deepEqual(items[0].options,{branch:'007',policyNumber:'123456'});
 assert.deepEqual(items[0].mutations,[]);assert.deepEqual(formFromBundle(bundle,product).mutations,[{id:'EMPTY_LINE'}]);
 items[0].options.branch='001';assert.deepEqual(bundle,snapshot);
});
test('legacy proposal and DOC steps reopen as one emission, repeated movements stay independent',()=>{
 const items=journeyFromBundle({spec:{channel:'BATCH',profile:'RCF',movements:['EMISSAO','ENDOSSO','ENDOSSO']},steps:[{movement:'EMISSAO'},{movement:'EMISSAO'}]},product);
 assert.deepEqual(items.map(i=>i.movement),['EMISSAO','ENDOSSO','ENDOSSO']);
 assert.equal(new Set(items.map(i=>i.id)).size,3);
});
test('history accepts both database key casing and serialized dates',()=>{
 assert.equal(dateInput([2026,10,5]),'2026-10-05');
 assert.equal(dateInput('2026-10-05'),'2026-10-05');
 assert.deepEqual(historyRecord({ID:'id',KIND:'BUNDLE',STATUS:'GENERATED',CREATED_AT:'date'}),{id:'id',kind:'BUNDLE',status:'GENERATED',createdAt:'date'});
});

test('legacy online emission retains its channel and continuity uses batch',()=>{
 const items=journeyFromBundle({spec:{channel:'XML',profile:'CASCO',movements:['EMISSAO','ENDOSSO']}},product);
 assert.deepEqual(items.map(i=>i.channel),['XML','BATCH']);
 assert.deepEqual(items.map(i=>i.profile),['CASCO','CASCO']);
});

test('global journey mutations stay global and are not multiplied by restored occurrences',()=>{
 const bundle={spec:{journey:[{id:'a',movement:'EMISSAO',channel:'XML',profile:'RCF'},{id:'b',movement:'ENDOSSO',channel:'BATCH',profile:'RCF'}],mutations:[{id:'MOVEMENT_REORDER',parameters:{}}]}};
 const restored=formFromBundle(bundle,product);
 assert.equal(restored.mutations.length,1);
 assert.ok(restored.journey.every(item=>item.mutations.length===0));
 restored.mutations[0].parameters.changed=true;assert.deepEqual(bundle.spec.mutations[0].parameters,{});
});
