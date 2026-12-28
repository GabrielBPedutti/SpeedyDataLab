import test from 'node:test';
import assert from 'node:assert/strict';
import {createMovement,moveOccurrence,journeyReferences,journeyInputIssue,movementChannels,scenarioFromJourney} from './journey.js';
const sa={id:'SA',channels:['XML','BATCH'],profiles:['RCF'],movements:['EMISSAO','ENDOSSO','RENOVACAO','CANCELAMENTO']};
test('repeated movements retain occurrence IDs and correct renewal source',()=>{
 const items=['EMISSAO','ENDOSSO','ENDOSSO','RENOVACAO','ENDOSSO','RENOVACAO','CANCELAMENTO'].map((m,i)=>createMovement(sa,m,'movement-'+(i+1)));
 const rows=journeyReferences(items);assert.equal(rows[4].source.id,'movement-4');assert.equal(rows[6].source.id,'movement-6');assert.ok(rows.every(r=>!r.issue));
 const spec=scenarioFromJourney('SA',items,'1589','2026-09-30');assert.equal(spec.journey.length,7);assert.equal(spec.movements.filter(m=>m==='ENDOSSO').length,3);
});
test('invalid reorder and missing explicit reference are reported',()=>{
 const emission=createMovement(sa),end=createMovement(sa,'ENDOSSO','end');assert.throws(()=>scenarioFromJourney('SA',[end,emission],'1','2026-09-30'),/emissão anterior/);
 end.referenceStep='removed';assert.ok(journeyReferences([emission,end])[1].issue.includes('removida'));
});
test('Zurich only offers Java movements and mutation parameters are parsed',()=>{
 assert.deepEqual(movementChannels({channels:['JSON']},'ENDOSSO'),[]);
 const item=createMovement(sa);item.mutations=[{id:'FIELD_VALUE',parameters:{},parameterText:'{"value":"99"}'}];assert.deepEqual(scenarioFromJourney('SA',[item],'1','2026-09-30').journey[0].mutations[0].parameters,{value:'99'});
});

test('drag reorder preserves settings and explicit references in both directions',()=>{
 const items=['EMISSAO','ENDOSSO','ENDOSSO','RENOVACAO'].map((m,i)=>createMovement(sa,m,'m'+i));
 items[1].options.endorsementNumber='17';items[2].referenceStep='m0';
 const moved=moveOccurrence(items,'m1','m3',true);
 assert.deepEqual(moved.map(i=>i.id),['m0','m2','m3','m1']);assert.equal(moved[3],items[1]);assert.equal(moved[3].options.endorsementNumber,'17');assert.equal(moved[1].referenceStep,'m0');
 assert.deepEqual(moveOccurrence(moved,'m1','m2').map(i=>i.id),items.map(i=>i.id));
 assert.equal(moveOccurrence(items,'missing','m1'),items);assert.equal(moveOccurrence(items,'m1','m1'),items);
 assert.deepEqual(items.map(i=>i.id),['m0','m1','m2','m3']);
});

test('missing or impossible reference dates are rejected before generation',()=>{
 for(const date of ['', '2026-02-30', 'not-a-date'])assert.throws(()=>scenarioFromJourney('SA',[createMovement(sa)],'1',date),/data de referência/);
});

test('invalid numeric choices in an unselected movement are rejected before generation',()=>{
 const items=[createMovement(sa,'EMISSAO','first'),createMovement(sa,'ENDOSSO','second')];
 items[0].options.installments=0;
 assert.equal(journeyInputIssue(items).id,'first');
 assert.throws(()=>scenarioFromJourney('SA',items,'1','2026-10-05'),/parcelas/);
 items[0].options.installments=2;
 assert.equal(journeyInputIssue(items),null);
});

test('unchanged imported negative values can replay while new invalid edits are rejected',()=>{const item=createMovement(sa);item.options={commissionBasisPoints:20000,__sourceArtifacts:[{}],__sourceOptions:{commissionBasisPoints:20000}};assert.equal(journeyInputIssue([item]),null);item.options.commissionBasisPoints=20001;assert.equal(journeyInputIssue([item]).id,item.id)});
