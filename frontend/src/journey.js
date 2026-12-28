export const movementLabels={EMISSAO:'Emissão',COTACAO:'Cotação',CRIVO:'Crivo',VISTORIA:'Vistoria',ENDOSSO:'Endosso',CANCELAMENTO:'Cancelamento',RENOVACAO:'Renovação',PARCELA:'Parcela',COMISSAO:'Comissão',RECUSA:'Recusa'};
export function moveOccurrence(items,id,targetId,after=false){
 const source=items.find(item=>item.id===id);
 if(!source||id===targetId||!items.some(item=>item.id===targetId))return items;
 const next=items.filter(item=>item.id!==id);
 next.splice(next.findIndex(item=>item.id===targetId)+(after?1:0),0,source);
 return next;
}
const javaMovements=['COTACAO','CRIVO','VISTORIA'];
export function movementChannels(product,movement){
 if(javaMovements.includes(movement))return product.channels.filter(c=>c==='JSON');
 if(movement!=='EMISSAO')return product.channels.filter(c=>c==='BATCH');
 return product.channels;
}
export function createMovement(product,movement='EMISSAO',id='movement-1'){
 const channels=movementChannels(product,movement);
 return {id,movement,channel:channels.includes('XML')?'XML':channels[0],profile:product.profiles[0],referenceStep:null,options:{},overrides:{},mutations:[]};
}
export function journeyReferences(items){
 let active=null,cancelled=false;
 return items.map((item,index)=>{
  const explicit=item.referenceStep?items.slice(0,index).find(x=>x.id===item.referenceStep):null;
  const source=item.options.existingPolicy?null:explicit||active;
  let issue=item.referenceStep&&!explicit?'A referência aponta para uma ocorrência posterior ou removida.':'';
  const needsPolicy=item.channel!=='JSON'&&!['EMISSAO','RECUSA'].includes(item.movement);
  if(needsPolicy&&!source&&!item.options.existingPolicy)issue='Adicione uma emissão anterior ou informe uma apólice existente.';
  if(needsPolicy&&cancelled&&!item.referenceStep&&!item.options.existingPolicy)issue='A apólice vigente está cancelada. Revise a referência.';
  const row={item,index,source,issue};
  if(['EMISSAO','RENOVACAO'].includes(item.movement)){active=item;cancelled=false;}
  if(item.movement==='CANCELAMENTO')cancelled=true;
  return row;
 });
}
export function scenarioFromJourney(product,items,seed,referenceDate){
 if(!items.length)throw Error('Adicione pelo menos um movimento.');
 const issue=journeyInputIssue(items);if(issue)throw Error(issue.message);
 if(items.length>100)throw Error('A jornada aceita até 100 ocorrências.');
 if(!/^\d{4}-\d{2}-\d{2}$/.test(referenceDate)||!Number.isFinite(Date.parse(referenceDate))||new Date(referenceDate).toISOString().slice(0,10)!==referenceDate)throw Error('Informe uma data de referência válida.');
 if(!/^-?\d+$/.test(seed)||!Number.isSafeInteger(Number(seed)))throw Error('Seed deve ser um inteiro seguro.');
 const ids=new Set();for(const item of items){if(ids.has(item.id))throw Error('Identificador de ocorrência duplicado.');ids.add(item.id);}
 const issues=journeyReferences(items).filter(r=>r.issue);if(issues.length)throw Error(`${issues[0].index+1}. ${movementLabels[issues[0].item.movement]}: ${issues[0].issue}`);
 const journey=items.map(item=>({...item,overrides:Object.fromEntries(Object.entries(item.overrides).map(([key,value])=>[key,typeof value==='string'&&/\.Lista[^.]*$/.test(key)?JSON.parse(value):value])),mutations:item.mutations.map(({parameterText,...m})=>({...m,parameters:parameterText===undefined?m.parameters:JSON.parse(parameterText)}))}));
 return {product,channel:items[0].channel,profile:items[0].profile,movements:items.map(i=>i.movement),seed:Number(seed),referenceDate,isolated:false,options:{},overrides:{},mutations:[],journey};
}

export function journeyInputIssue(items){
 const rules={installments:[1,12,'Quantidade de parcelas'],premiumCents:[1,1000000000,'Prêmio líquido'],commissionBasisPoints:[0,10000,'Comissão'],materialLimitCents:[0,100000000000,'Danos materiais'],bodilyLimitCents:[0,100000000000,'Danos corporais']};
 for(const [index,item] of items.entries()){
  for(const [key,[min,max,label]] of Object.entries(rules)){
   const value=item.options?.[key];
   if(item.options?.__sourceArtifacts&&Object.is(value,item.options.__sourceOptions?.[key]))continue;
   if(value!==undefined&&(!Number.isSafeInteger(value)||value<min||value>max))return {id:item.id,message:(index+1)+'. '+movementLabels[item.movement]+': revise '+label.toLowerCase()+'.'};
  }
 }
 return null;
}
