import test from 'node:test';
import assert from 'node:assert/strict';
import {changeWorkspaceField,caseEdits,revertCase,workspaceFieldSections} from './massaWorkspace.js';
const editable={id:'insured-1',value:'Célia',editable:true};
const locked={id:'header',value:'001',editable:false};
const selected={movements:[{groups:[{fields:[editable,locked]}]}]};
test('only edits from the selected proposal are exported, including intentional empty values',()=>{
 const edits=changeWorkspaceField({'other-proposal':'Outro'},editable,'');
 assert.deepEqual(caseEdits(selected,edits),[{fieldId:'insured-1',value:''}]);
});
test('undoing restores the sanitized baseline and preserves other proposals',()=>{
 const edits=changeWorkspaceField({'other-proposal':'Outro'},editable,'Maria');
 assert.deepEqual(changeWorkspaceField(edits,editable,'Célia'),{'other-proposal':'Outro'});
 assert.deepEqual(revertCase(selected,edits),{'other-proposal':'Outro'});
});
test('read-only fields cannot enter export edits',()=>{
 assert.deepEqual(changeWorkspaceField({},locked,'002'),{});
 assert.deepEqual(caseEdits(selected,{header:'002'}),[]);
});
test('vehicle essentials precede technical fields and all fields remain available',()=>{
 const fields=Array.from({length:15},(_,index)=>({id:'technical-'+index,name:'IndicadorLogotipo'+index}));fields.push({id:'plate',name:'NumeroPlacaAuto20'},{id:'chassis',name:'NumeroChassi20'});
 const group={label:'Veículo',fields},sections=workspaceFieldSections(group);
 assert.deepEqual(sections.main.slice(0,2).map(field=>field.id),['plate','chassis']);assert.equal(sections.main.length,12);assert.equal(sections.more.length,5);
 assert.equal(new Set([...sections.main,...sections.more].map(field=>field.id)).size,fields.length);
 assert.equal(workspaceFieldSections(group,true).main.length,fields.length);assert.equal(workspaceFieldSections(group,true).more.length,0);assert.equal(group.fields[0].id,'technical-0');
});
