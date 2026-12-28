export const paymentLabels={'01':'Cartão','02':'Débito em conta','04':'Pagamento alternativo','05':'Boleto','06':'Financiamento'};
export function paymentChoices(fields){
 const field=fields.find(f=>/codigoformapagamento/i.test(f.key)&&f.allowedValues?.length);
 return field?.allowedValues||[];
}
export function movementSections(movement){
 const insurance=['EMISSAO','RENOVACAO','ENDOSSO'].includes(movement);
 return {insurance:insurance||movement==='COTACAO',insured:['EMISSAO','RENOVACAO','COTACAO'].includes(movement),vehicle:insurance||movement==='COTACAO',money:insurance,dates:insurance,effect:['ENDOSSO','CANCELAMENTO'].includes(movement),parcel:movement==='PARCELA',commission:['COMISSAO','COTACAO'].includes(movement)};
}
