const normalize=value=>String(value||'').toLowerCase().replace(/[^a-z0-9]/g,'');
const money=/^(?:valorpremioliquido|valordopremioliquido|valoriof|valordoiof|valortotalpremio|valordopremiototal|valortotalparcela|valorseguradocobertura|valorpremiocobertura|valorfranquia|valordaprimeiraparcela|valordasdemaisparcelas|valordovencimento|valorliquido|valoradicional|valordaimportanciasegurada|valordopremio)(?:\d{2})?$/;
export function workspaceValueFormat(field,files){
 const file=files.find(candidate=>field.id?.startsWith(candidate.id+':')),name=normalize(field.name),integer=field.value===''||/^-?\d+$/.test(String(field.value??''));
 if(!file||!integer)return {unit:'',digits:0};
 const legacyXml=file.format==='XML'&&/\d{2}$/.test(name)&&String(field.path).includes('xmlEntrada');
 const legacyJson=file.format==='JSON'&&/^(?:SAHDIPropostaRequest|AC-PropostaRequest|PropostaRequest)$/.test(file.contract||'')&&/\d{2}$/.test(name);
 if(legacyXml&&/^percentualcomissao(?:demais|santander)?28$/.test(name))return {unit:'%',digits:8};
 if(money.test(name)&&(legacyXml||legacyJson||file.format==='BATCH'&&['number','decimal'].includes(field.type)))return {unit:'R$',digits:2};
 return {unit:'',digits:0};
}
export function displayScaled(raw,digits){
 if(raw===''||!digits)return String(raw??'');
 if(!/^-?\d+$/.test(String(raw)))return String(raw);
 const value=BigInt(raw),negative=value<0n,absolute=(negative?-value:value).toString().padStart(digits+1,'0');
 return (negative?'-':'')+absolute.slice(0,-digits)+'.'+absolute.slice(-digits);
}
export function sourceScaled(display,digits,baseline=''){
 if(display==='')return '';
 if(!digits)return display;
 const match=String(display).match(/^(-?)(\d+)(?:[.,](\d*))?$/);
 if(!match||((match[3]||'').length>digits&&!/^0*$/.test(match[3].slice(digits))))throw Error('Informe um valor com até '+digits+' casas decimais.');
 const value=BigInt(match[2]+(match[3]||'').slice(0,digits).padEnd(digits,'0'))*(match[1]? -1n:1n);
 if(/^-?\d+$/.test(String(baseline))&&value===BigInt(baseline))return String(baseline);
 return value.toString();
}
