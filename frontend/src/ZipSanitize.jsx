import DropArea from './DropArea'
import React,{useState} from 'react';
import {diagnoseHdi} from './hdiReferences.js';
import ReferenceReview from './ReferenceReview.jsx';
import {exportReviewedZip} from './zipWorkflow.js';
import {sanitizeZip,sanitizedZipName,inspectZip,loadProjectCatalog,projectOptions} from './zipWorkflow.js';
function download(name,content,type){const url=URL.createObjectURL(new Blob([content],{type}));const link=document.createElement('a');link.href=url;link.download=name;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
function downloadZip(result){download(result.name,Uint8Array.from(atob(result.contentBase64),c=>c.charCodeAt(0)),'application/zip')}
export default function ZipSanitize(){
 const [stage,setStage]=useState(''),[error,setError]=useState(''),[result,setResult]=useState(null);
 const [pending,setPending]=useState(null),[projects,setProjects]=useState({});
 const [review,setReview]=useState(null);
 function finish(sanitized,name){
  const {workspace,...zip}=sanitized;
  const data={...zip,name:sanitizedZipName(name)};
  const pairs=workspace?diagnoseHdi(workspace):[];
  setPending(null);
  if(pairs.length){
   const warnings=[...(workspace.warnings||[]),...(data.warnings||[])];
   setReview({workspace:{...workspace,warnings},pairs,data});return;
  }
  setResult(data);downloadZip(data);
 }
 async function sanitize(contentBase64,inventory,choices=[]){
  const sanitized=await sanitizeZip(contentBase64,fetch,setStage,choices,inventory);
  finish(sanitized,pending.name);
 }
 async function select(file){
  setStage('Lendo ZIP…');setError('');setResult(null);setPending(null);setProjects({});
  try{
   const contentBase64=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result.split(',')[1]);reader.onerror=()=>reject(Error('Não foi possível ler o ZIP.'));reader.readAsDataURL(file)});
   const inventory=await inspectZip(contentBase64,fetch,setStage);
   const json=inventory.entries.filter(e=>e.format==='JSON');
   const catalog=json.length?await loadProjectCatalog():null;
   const options=json.filter(e=>projectOptions(catalog,e.contract).length);
   if(options.length){setPending({contentBase64,inventory,options,catalog,name:file.name});return;}
   const sanitized=await sanitizeZip(contentBase64,fetch,setStage,[],inventory);
   finish(sanitized,file.name);
  }catch(e){setError(e.message)}finally{setStage('')}
 }
 async function confirm(){
  if(!pending)return;setError('');
  try{await sanitize(pending.contentBase64,pending.inventory,Object.entries(projects).filter(([,project])=>project).map(([index,project])=>({index:Number(index),project})));}
  catch(e){setError(e.message)}finally{setStage('')}
 }
 function report(){const {partial,report,edits,warnings}=result;download('relatorio-sanitizacao.json',JSON.stringify({partial,entries:result.entries.map(({index,action})=>({index,action})),report,edits,warnings},null,2),'application/json')}
 return <section className="upload-body" aria-label="Sanitização de ZIP">
  {review ? <ReferenceReview workspace={review.workspace} pairs={review.pairs}
    onExport={({edits})=>exportReviewedZip(review.workspace,edits)}
    onCancel={()=>setReview(null)}
    onKeep={()=>{setResult(review.data);downloadZip(review.data);setReview(null)}}/>
    : <DropArea zip stage={stage} select={select}/>}
  <p role="status" aria-live="polite">{stage||(!error&&result?'ZIP processado. Download iniciado.':'')}</p>
  {pending&&<div className="form-grid">{pending.options.map(e=><label key={e.index}>Entrada {e.index} · Projeto<select value={projects[e.index]||''} disabled={Boolean(stage)} onChange={event=>setProjects(current=>({...current,[e.index]:event.target.value}))}><option value="">Automático</option>{projectOptions(pending.catalog,e.contract).map(p=><option key={p} value={p}>{p}</option>)}</select></label>)}
   <div><button disabled={Boolean(stage)} onClick={confirm}>Sanitizar ZIP</button><button className="secondary" disabled={Boolean(stage)} onClick={()=>{setPending(null);setProjects({});setError('');}}>Cancelar</button></div></div>}
  {error&&<div className="error" role="alert"><strong>Sanitização não concluída</strong><p style={{whiteSpace:'pre-line'}}>{error}</p></div>}
  {result&&<><p role="status">{result.entries.filter(e=>e.action==='SANITIZED').length} arquivos sanitizados · {result.entries.filter(e=>e.action==='EMPTY').length} vazios.</p><button onClick={()=>downloadZip(result)}>Baixar ZIP novamente</button><details><summary>Relatório de sanitização</summary><p>{result.entries.length} arquivos processados. {(result.edits||[]).length} trechos alterados.</p><button onClick={report}>Baixar relatório</button><ul>{(result.warnings||[]).map((warning,i)=><li key={i}>{warning}</li>)}</ul></details></>}
 </section>;
}
