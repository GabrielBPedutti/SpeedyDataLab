import {createMovement} from './journey.js';

export function dateInput(value){
 if(typeof value==='string')return value.slice(0,10);
 if(Array.isArray(value)&&value.length===3)return value.map((v,i)=>i?String(v).padStart(2,'0'):String(v)).join('-');
 return '';
}
export function journeyFromBundle(bundle,product){
 const spec=bundle.spec;
 const occurrences=spec.journey?.length?spec.journey:(spec.movements?.length?spec.movements:['EMISSAO']).map((movement,index)=>({...createMovement(product,movement,'history-'+(index+1)),profile:spec.profile||product.profiles[0],...(movement==='EMISSAO'?{channel:spec.channel||createMovement(product,movement).channel}:{})}));
 return occurrences.map(item=>({
  ...item,channel:item.channel||spec.channel,profile:item.profile||spec.profile,
  options:{...(spec.options||{}),...(item.options||{})},
  overrides:{...(spec.overrides||{}),...(item.overrides||{})},
  mutations:[...(item.mutations||[])]
 }));
}
export function historyRecord(record){
 return {id:record.id??record.ID,kind:record.kind??record.KIND,status:record.status??record.STATUS,createdAt:record.created_at??record.CREATED_AT};
}

export function formFromBundle(bundle,product){return {journey:journeyFromBundle(bundle,product),mutations:structuredClone(bundle.spec.mutations||[])}}
