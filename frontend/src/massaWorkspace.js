import {themes} from './businessFields.js';

const priorities={
 Proposta:[/numero.*proposta|codigodaproposta/,/numero.*apolice/,/sucursal/,/carteira/,/data.*inicio.*vigencia/,/data.*(?:fim|final|termino).*vigencia/,/numero.*endosso/,/tipo.*contrato/],
 Segurado:[/^nome(?:segurado|cliente|razao)?\d*$|razaosocial/,/cpf|cnpj|cgc|numerodocumento/,/tipo.*pessoa/,/nascimento/,/email/,/telefone/,/cep/,/logradouro|endereco/,/numero.*(?:residencia|endereco)/,/bairro/,/cidade|municipio/,/estado|uf/],
 Veículo:[/placa/,/chassi/,/anomodelo/,/anofabricacao/,/fipe/,/marca/,/modelo/,/uso|utilizacao/,/combustivel/,/cep.*(?:risco|pernoite)/,/categoria/,/bonus/],
 Pagamento:[/premio.*liquido/,/iof/,/premio.*total|total.*premio/,/quantidadeparcelas|numerodeparcelas/,/forma.*pagamento/,/numero.*parcela/,/total.*parcela/,/vencimento/,/banco/,/agencia/,/contacorrente/],
 Corretor:[/cnpj.*corretor/,/susep.*demais|demais.*susep/,/comissao.*demais/,/corretorprincipal/,/tipocorretor/,/susep/,/comissao/],
 Coberturas:[/codigo.*cobertura/,/nome.*cobertura|descricao.*cobertura/,/valor.*segurado|importancia.*segurada/,/premio/,/franquia/],
 Condutores:[/nome/,/cpf|cnpj|documento/,/nascimento/,/sexo/,/estadocivil/,/habilitacao/]
};
export function workspaceGroupFields(group){
 const patterns=priorities[group?.label]||[];
 const rank=field=>{const name=String(field.name||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().replace(/[^a-z0-9]/g,'');const index=patterns.findIndex(pattern=>pattern.test(name));return index<0?patterns.length:index;};
 return [...(group?.fields||[])].sort((a,b)=>rank(a)-rank(b));
}
export function workspaceFieldSections(group,searching=false){
 const fields=workspaceGroupFields(group);
 return searching||group.label==='Outros campos'?{main:fields,more:[]}:{main:fields.slice(0,12),more:fields.slice(12)};
}

export function workspaceGroups(movement){
 return [...(movement?.groups||[])].sort((a,b)=>{
  const rank=group=>themes.includes(group.label)?themes.indexOf(group.label):themes.length;
  return rank(a)-rank(b);
 });
}

export function workspaceFields(item){
 return (item?.movements||[]).flatMap(movement=>(movement.groups||[]).flatMap(group=>group.fields||[]));
}
export function changeWorkspaceField(edits,field,value){
 if(!field.editable)return edits;
 const next={...edits};
 if(String(value)===String(field.value??''))delete next[field.id];else next[field.id]=String(value);
 return next;
}
export function caseEdits(item,edits){
 return workspaceFields(item).filter(field=>field.editable&&Object.hasOwn(edits,field.id)).map(field=>({fieldId:field.id,value:edits[field.id]}));
}
export function revertCase(item,edits){
 const next={...edits};for(const field of workspaceFields(item))delete next[field.id];return next;
}
export function downloadWorkspace(result){
 if(!result?.contentBase64)throw Error('A massa para download não foi retornada.');
 const bytes=Uint8Array.from(atob(result.contentBase64),character=>character.charCodeAt(0));
 const url=URL.createObjectURL(new Blob([bytes],{type:'application/octet-stream'}));
 const link=document.createElement('a');link.href=url;link.download=(result.name||'massa.zip').replace(/.*[/\\]/,'');document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);
}
