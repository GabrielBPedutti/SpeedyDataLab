import {hasReferencePair} from './hdiReferences.js';
const sharedContracts=new Set(['CotacaoRequest','CrivoRequest','PropostaRequest','PropostaCoberturaRequest','PropostaParcelaRequest','VistoriaRequest']);
// Only the service's public diagnostic is suitable for display. Never use entry names or values.
export function inspectionDiagnostic(entry,fallback='Formato ou política de sanitização não reconhecidos.'){
 const diagnostic=typeof entry?.diagnostic==='string'?entry.diagnostic.trim().replace(/\s+/g,' '):'';
 return diagnostic?diagnostic.slice(0,300):fallback;
}
export function fileInspectionError(entry){
 if(!['JSON','XML','BATCH','TEXT','EMPTY'].includes(entry?.format))return inspectionDiagnostic(entry,'O arquivo não possui um formato com política de sanitização.');
 if(entry.format==='BATCH'&&entry.layout&&entry.diagnostic)return inspectionDiagnostic(entry);
 if(entry.format!=='EMPTY'&&!entry.encoding)return inspectionDiagnostic(entry,'Não foi possível identificar a codificação do arquivo.');
 if((entry.format==='JSON'&&!entry.contract||entry.format==='BATCH'&&!entry.layout)&&!(entry.candidates||[]).length)
  return inspectionDiagnostic(entry,'Não foi possível identificar o contrato ou layout do arquivo.');
 return null;
}
export function blockedEntriesMessage(entries){
 const lines=entries.slice(0,5).map((entry,position)=>{
  const index=Number.isSafeInteger(entry?.index)&&entry.index>=0?entry.index:position+1;
  return `Entrada ${index}: ${inspectionDiagnostic(entry,'Formato, encoding ou contrato/layout não identificado.')}`;
 });
 const remaining=entries.length-5;
 return ['Exportação bloqueada. Revise as entradas não reconhecidas.',...lines,...(remaining>0?[`Mais ${remaining} entrada(s) bloqueada(s).`]:[])].join('\n');
}
export function projectOptions(catalog,contract){
 if(!sharedContracts.has(contract)||!Array.isArray(catalog?.sensitiveRules?.rules))return [];
 const scopes=contract==='PropostaRequest'?[contract,'PropostaCoberturaRequest','PropostaParcelaRequest']:[contract];
 return catalog.sensitiveRules.rules.some(rule=>rule.format==='JSON'&&scopes.includes(rule.layout)&&rule.project&&rule.project!=='AC')?['ACSA','ACAllianz','ACHDI','ACZurich']:[];
}
export async function loadProjectCatalog(request=fetch){
 const response=await request('/api/sanitize/catalog');
 if(!response.ok)throw Error('Não foi possível consultar as regras de sanitização.');
 return response.json();
}
async function post(request,path,body){const response=await request(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const data=await response.json();if(!response.ok)throw Error(data.error||'Falha ao processar o ZIP.');return data}
export async function inspectZip(contentBase64,request=fetch,onStage=()=>{}){
 onStage('Verificando arquivos…');
 const inventory=await post(request,'/api/sanitize/zip/inspect',{contentBase64});
 if(!inventory.entries?.length)throw Error('O ZIP não contém arquivos.');
 const unresolved=inventory.entries.filter(e=>e.format!=='EMPTY'&&(!['JSON','XML','BATCH','TEXT'].includes(e.format)||!e.encoding||(e.format==='JSON'&&!e.contract)||(e.format==='BATCH'&&!e.layout)||(e.format==='BATCH'&&e.diagnostic)||(e.candidates||[]).length>1));
 if(unresolved.length)throw Error(blockedEntriesMessage(unresolved));
 return inventory;
}
export async function sanitizeZip(contentBase64,request=fetch,onStage=()=>{},projects=[],inventory=null){
 inventory=inventory||await inspectZip(contentBase64,request,onStage);
 onStage('Sanitizando arquivos…');
 const body={contentBase64,preservePaths:true,copyUnsupported:false};
 const entries=projects.filter(e=>e.project&&inventory.entries.some(item=>item.index===e.index&&item.format==='JSON'&&sharedContracts.has(item.contract))).map(({index,project})=>({index,project}));
 if(entries.length)body.entries=entries;
 const review=hasReferencePair(inventory.entries);
 const response=await post(request,review?'/api/generation/workspace/zip-review':'/api/sanitize/zip',body);
 if(review&&response.workspace?.files?.length!==inventory.entries.length)throw Error('Revisão incompleta do ZIP.');
 const result=review?response.result:response;
 const indexes=new Set(result.entries?.map(e=>e.index));
 if(result.partial!==false||!result.contentBase64||!Array.isArray(result.entries)||result.entries.length!==inventory.entries.length||indexes.size!==inventory.entries.length||inventory.entries.some(e=>!indexes.has(e.index))||result.entries.some(e=>!['SANITIZED','EMPTY'].includes(e.action)))throw Error('Exportação bloqueada. O serviço retornou um ZIP incompleto ou com arquivos sem sanitização.');
 try{atob(result.contentBase64)}catch{throw Error('Exportação bloqueada. O ZIP retornado é inválido.');}
 return review?{...result,workspace:response.workspace}:result;
}
export function exportReviewedZip(workspace,edits,request=fetch){
 const {files,catalogHash,productContext}=workspace;
 return post(request,'/api/generation/workspace/export',{workspace:{files,catalogHash,productContext},caseId:null,edits});
}
export function sanitizedZipName(originalName){return originalName.replace(/\.zip$/i,'')+'_processado.zip'};
