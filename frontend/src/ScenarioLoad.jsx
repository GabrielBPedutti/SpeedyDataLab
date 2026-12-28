import React,{useState} from 'react';
import {Upload,FileText,Download} from 'lucide-react';
import './journeyLab.css';

async function read(file){return new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result.split(',')[1]);reader.onerror=()=>reject(Error('Não foi possível ler a massa.'));reader.readAsDataURL(file)})}
const supported=entry=>entry.format==='EMPTY'||Boolean(entry.encoding)&&['XML','JSON','BATCH','TEXT'].includes(entry.format)&&(entry.format==='XML'||Boolean(entry.contract||entry.layout||entry.candidates?.length));

export default function ScenarioLoad({busy,onLoad,onInspect,onFileInspect,summary,audit}){
 const [pending,setPending]=useState(null),[selected,setSelected]=useState([]),[group,setGroup]=useState(''),[choices,setChoices]=useState({}),[inspecting,setInspecting]=useState(false),[error,setError]=useState('');
 async function inspect(event){
  const files=Array.from(event.target.files);event.target.value='';if(!files.length)return;setError('');setInspecting(true);
  try{
   const zip=files.filter(file=>/\.zip$/i.test(file.name));if(zip.length&&(zip.length!==1||files.length!==1))throw Error('Selecione um ZIP ou os arquivos separados.');
   let request,entries,isZip=Boolean(zip.length);
   if(isZip){
    request={zipBase64:await read(zip[0])};const inventory=await onInspect(request);
    if(inventory.manifest){await onLoad(async()=>({...request,product:null}));return;}entries=inventory.entries;
   }else{
    request={files:await Promise.all(files.map(async file=>({name:file.name,contentBase64:await read(file)})))};
    entries=await Promise.all(request.files.map(async(file,i)=>({...await onFileInspect(file),index:i+1,path:file.name})));
    if(entries.some(entry=>!supported(entry)))throw Error('Há arquivos sem contrato de sanitização. Selecione arquivos suportados.');
    if(entries.every(entry=>(entry.candidates||[]).length<=1)){await onLoad(async()=>request);return;}
   }
   setGroup('');setChoices({});setPending({request,entries,isZip});setSelected(entries.filter(supported).map(entry=>entry.index));
  }catch(e){setError(e.message)}finally{setInspecting(false)}
 }
 async function confirm(){
  const entries=pending.entries.filter(entry=>selected.includes(entry.index)&&(entry.candidates||[]).length>1).map(entry=>({index:entry.index,[entry.format==='BATCH'?'layout':'contract']:choices[entry.index]}));
  await onLoad(async()=>({...pending.request,...(pending.isZip?{selectedEntries:selected,excludeOthers:true}:{}),entries}));
 }
 function report(){const url=URL.createObjectURL(new Blob([JSON.stringify(audit,null,2)],{type:'application/json'}));const link=document.createElement('a');link.href=url;link.download='relatorio-importacao.json';link.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
 const unresolved=pending?.entries.some(entry=>selected.includes(entry.index)&&(entry.candidates||[]).length>1&&!choices[entry.index]);
 const groups=[...new Set(pending?.entries.map(entry=>entry.group).filter(Boolean)||[])];
 return <><div className="scenario-load"><label className="secondary load-button"><Upload size={16}/> Carregar massa<input aria-label="Carregar massa" type="file" accept=".zip,.xml,.json,.txt" multiple disabled={busy||inspecting} onChange={inspect}/></label>{summary&&<span role="status">{summary}</span>}</div>{error&&<p role="alert" className="error">{error}</p>}{pending&&<section className="import-selection"><h2><FileText size={18}/> Arquivos da massa</h2>{pending.isZip&&<p>Arquivos desmarcados não serão carregados.</p>}{groups.length>1&&<label>Jornada<select aria-label="Jornada do ZIP" value={group} onChange={event=>{setGroup(event.target.value);setSelected(pending.entries.filter(entry=>supported(entry)&&(!event.target.value||!entry.group||String(entry.group)===event.target.value)).map(entry=>entry.index))}}><option value="">Todas as jornadas</option>{groups.map((value,i)=><option key={value} value={value}>Cenário {i+1}</option>)}</select></label>}<div className="import-entry-list">{pending.entries.map(entry=><div key={entry.index}><label><input type="checkbox" checked={selected.includes(entry.index)} disabled={busy||!pending.isZip||!supported(entry)} onChange={()=>setSelected(old=>old.includes(entry.index)?old.filter(i=>i!==entry.index):[...old,entry.index])}/><span>{entry.path}<small>{entry.step!=null?'Passo '+entry.step+' · ':''}{entry.reason||entry.format}</small></span></label>{selected.includes(entry.index)&&(entry.candidates||[]).length>1&&<label>Contrato de {entry.path}<select aria-label={'Contrato de '+entry.path} value={choices[entry.index]||''} onChange={event=>setChoices(old=>({...old,[entry.index]:event.target.value}))}><option value="">Selecione…</option>{entry.candidates.map(candidate=><option key={candidate} value={candidate}>{candidate}</option>)}</select></label>}</div>)}</div><div className="actions"><button disabled={busy||!selected.length||unresolved} onClick={confirm}>{pending.isZip?'Carregar selecionados':'Carregar arquivos'}</button><button className="secondary" disabled={busy} onClick={()=>setPending(null)}>Cancelar</button></div></section>}{audit&&<details className="import-audit"><summary>Sanitização da massa</summary>{audit.warnings?.map((warning,index)=><p key={index}>{warning}</p>)}<button onClick={report}><Download size={15}/> Baixar relatório</button></details>}</>;
}
