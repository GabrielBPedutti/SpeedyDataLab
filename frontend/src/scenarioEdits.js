export function changeOption(item,key,value){
 const options={...item.options};if(value===undefined||value==='')delete options[key];else options[key]=value;
 if(key==='personType'&&value!==item.options.personType)delete options.document;
 const overrides=Object.fromEntries(Object.entries(item.overrides||{}).filter(([field])=>{
  const parcel=field.match(/^request\.PropostaParcelaRequest\.(\d+)\./)||field.match(/^batch\.(?:IDA|VOLTA)\.(?:15|CR)\..*\[(\d+)\]$/);
  if(key==='installments'&&Number.isInteger(value)&&parcel&&Number(parcel[1])>value)return false;
  if(key==='startDate'&&(/^(?:request\.PropostaParcelaRequest\.|batch\.(?:IDA|VOLTA)\.(?:15|CR)\.)/.test(field))&&/data.*vencimento/i.test(field))return false;
  return true;
 }));
 return {options,overrides};
}
