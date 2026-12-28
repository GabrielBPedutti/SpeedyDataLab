import DropArea from './DropArea'
import React,{useState} from 'react';
import {loadProjectCatalog,projectOptions,fileInspectionError} from './zipWorkflow.js';

function download(name,bytes,type){
 const url=URL.createObjectURL(new Blob([bytes],{type}));const link=document.createElement('a');link.href=url;link.download=name;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
}
function downloadFile(file){
 const name=file.name.replace(/.*[/\\]/,'');
 download(name,Uint8Array.from(atob(file.contentBase64),character=>character.charCodeAt(0)),'application/octet-stream');
}
function read(file){return new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result.split(',')[1]);reader.onerror=()=>reject(Error('Não foi possível ler o arquivo.'));reader.readAsDataURL(file);});}
function candidateLabel(candidate){
 return candidate.replace(/-TProcesso$/,' · Proposta (envio)').replace(/-TProcessamentoTipado\d+Apolice$/,' · Apólice / DOC').replace(/-TProcessamentoTipado\d+PropostasRecusadas$/,' · Recusa').replace(/-TProcessamentoTipado\d+ParcelaComissao$/,' · Parcela ou comissão').replace(/-TProcessamentoTipado\d+Parcela$/,' · Parcela').replace(/-TProcessamentoTipado\d+Comissao$/,' · Comissão');
}
async function post(path,body){
 const response=await fetch(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
 let data;try{data=await response.json();}catch{throw Error('Não foi possível processar o arquivo.');}
 if(!response.ok)throw Error(data.error||data.message||'Não foi possível sanitizar o arquivo.');return data;
}

export default function FileSanitize(){
 const [stage,setStage]=useState(''),[error,setError]=useState(''),[result,setResult]=useState(null);
 const [pending,setPending]=useState(null),[choice,setChoice]=useState('');
 const [catalog,setCatalog]=useState(null),[project,setProject]=useState('');
 async function sanitize(input,entry,selected,selectedProject){
  setStage('Sanitizando arquivo…');
  const body={...input};if(selected)body[entry.format==='BATCH'?'layout':'contract']=selected;
  if(selectedProject)body.project=selectedProject;
  const data=await post('/api/sanitize/file',body);
  if(data.files?.length!==1||typeof data.files[0].contentBase64!=='string'||typeof data.files[0].name!=='string'||!data.files[0].name)throw Error('O serviço não retornou um arquivo sanitizado.');
  const sanitized=data.files[0];
  // Decode before replacing the previous result; malformed responses cannot discard it.
  atob(sanitized.contentBase64);setResult(data);setPending(null);setChoice('');downloadFile(sanitized);
 }
 async function select(file){
  setStage('Lendo arquivo…');setError('');setPending(null);setChoice('');setProject('');setCatalog(null);
  try{
   const input={name:file.name,contentBase64:await read(file)};setStage('Verificando arquivo…');
   const inspected=await post('/api/sanitize/file/inspect',input);const entry=inspected.entry||inspected;
   const inspectionError=fileInspectionError(entry);if(inspectionError)throw Error(inspectionError);
   let rules=null;
   if(entry.format==='JSON'){rules=await loadProjectCatalog();setCatalog(rules);}
   const multiple=(entry.candidates||[]).length>1;
   if(multiple||projectOptions(rules,entry.contract||entry.candidates?.[0]).length){setPending({input,entry,multiple});if(!multiple)setChoice(entry.contract||entry.candidates?.[0]||'');return;}
   await sanitize(input,entry);
  }catch(e){setError(e.message||'Não foi possível sanitizar o arquivo.');}finally{setStage('');}
 }
 async function confirm(){if(!pending||pending.multiple&&!choice)return;setError('');try{await sanitize(pending.input,pending.entry,pending.multiple?choice:null,project);}catch(e){setError(e.message||'Não foi possível sanitizar o arquivo.');}finally{setStage('');}}
 function report(){
  const {format,encoding,contract,layout}=result.files[0];
  download('relatorio-sanitizacao.json',JSON.stringify({format,encoding,contract,layout,report:result.report||[],warnings:result.warnings||[]},null,2),'application/json');
 }
 return <section className="upload-body" aria-label="Sanitização de arquivo">
  <DropArea stage={stage} select={select}/>
  <p role="status" aria-live="polite">{stage||(pending?'Revise as opções de sanitização.':!error&&result?'Arquivo sanitizado. Download iniciado.':'')}</p>
  {pending&&<div className="form-grid">{pending.multiple&&<label>{pending.entry.format==='BATCH'?'Layout do arquivo':'Contrato do arquivo'}<select aria-label={pending.entry.format==='BATCH'?'Layout do arquivo':'Contrato do arquivo'} title={choice||undefined} disabled={Boolean(stage)} value={choice} onChange={event=>{setChoice(event.target.value);setProject('');}}><option value="">Selecione…</option>{pending.entry.candidates.map(candidate=><option key={candidate} value={candidate} title={candidate}>{candidateLabel(candidate)}</option>)}</select></label>}
   {pending.entry.format==='JSON'&&projectOptions(catalog,choice).length>0&&<label>Projeto<select value={project} disabled={Boolean(stage)} onChange={event=>setProject(event.target.value)}><option value="">Automático</option>{projectOptions(catalog,choice).map(p=><option key={p} value={p}>{p}</option>)}</select></label>}
   <div><button disabled={pending.multiple&&!choice||Boolean(stage)} onClick={confirm}>Sanitizar arquivo</button><button className="secondary" disabled={Boolean(stage)} onClick={()=>{setPending(null);setChoice('');setProject('');setError('');}}>Cancelar</button></div></div>}
  {error&&<div className="error" role="alert"><strong>Sanitização não concluída</strong><p>{error}</p>{result&&<p>O resultado anterior continua disponível.</p>}</div>}
  {result&&<>
   <p><strong>{error||pending?'Último arquivo sanitizado':'Arquivo sanitizado'}</strong> · {['BATCH','TEXT','EMPTY'].includes(result.files[0].format)?'TXT':result.files[0].format} · {result.files[0].encoding}</p>
   <p className="hint">Sanitização seletiva. Confira o relatório e os avisos antes de compartilhar.</p>
   <button disabled={Boolean(stage)} onClick={()=>downloadFile(result.files[0])}>Baixar arquivo novamente</button>
   <details><summary>Relatório de sanitização</summary><p>{(result.report||[]).filter(change=>['REPLACE','CLEAR'].includes(change.action)).length} campos com substituição ou remoção.</p><button disabled={Boolean(stage)} onClick={report}>Baixar relatório</button><ul>{(result.warnings||[]).map((warning,index)=><li key={index}>{warning}</li>)}</ul></details>
  </>}
 </section>;
}
