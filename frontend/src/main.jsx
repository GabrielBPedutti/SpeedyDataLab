import React,{useEffect,useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';
import './workspaceShell.css';
import {decodeArtifact} from './artifactEncoding';
import Sanitize from './Sanitize';
import JourneyBuilder from './JourneyBuilder';
import ScenarioLoad from './ScenarioLoad';
import MassaWorkspace from './MassaWorkspace.jsx';
import ReferenceReview from './ReferenceReview.jsx';
import {diagnoseHdi} from './hdiReferences.js';
import {createMovement,scenarioFromJourney} from './journey';
import {dateInput,formFromBundle} from './bundleForm';

const statusLabels={GENERATED:'Gerado',VALID:'Válido',INVALID:'Inválido',QUEUED:'Na fila',RUNNING:'Em andamento',COMPLETED:'Concluída',CANCELLED:'Cancelada',TIME_LIMIT:'Tempo esgotado',STOPPED:'Interrompida',FAILED:'Falhou',STATIC_ACCEPTED:'Validação aprovada',STATIC_REJECTED:'Validação reprovada',INAPPLICABLE_COMBINATION:'Combinação incompatível',PASSED:'Aprovado',EXPECTED_REJECTION:'Rejeição esperada',NORMALIZED:'Normalizado',BUSINESS_FAILURE:'Falha de negócio',ENVIRONMENT_FAILURE:'Falha no ambiente',CRASH:'Erro na execução',TIMEOUT:'Tempo esgotado',DIVERGENCE:'Divergência',DRY_RUN:'Simulação'};
const statusLabel=value=>statusLabels[value]||value;
const labels={EMISSAO:'Emissão',COTACAO:'Cotação',CRIVO:'Crivo',VISTORIA:'Vistoria',ENDOSSO:'Endosso',CANCELAMENTO:'Cancelamento',RENOVACAO:'Renovação',PARCELA:'Parcela',COMISSAO:'Comissão',RECUSA:'Recusa'};
async function api(path,body){const response=await fetch('/api'+path,body===undefined?{}:{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const data=await response.json();if(!response.ok)throw Error(data.error||data.message||'Falha na operação');return data;}
function localDate(){const today=new Date();return [today.getFullYear(),String(today.getMonth()+1).padStart(2,'0'),String(today.getDate()).padStart(2,'0')].join('-')}
import LabShell from './LabShell'
import './lab.css'
function App(){
 const [workspace,setWorkspace]=useState(null);
 const [review,setReview]=useState([]);
 const [importSummary,setImportSummary]=useState(''),[formRevision,setFormRevision]=useState(0),[importAudit,setImportAudit]=useState(null);
 const [journey,setJourney]=useState([{id:'movement-1',movement:'EMISSAO',channel:'XML',profile:'RCF',referenceStep:null,options:{},overrides:{},mutations:[]}]);
 const [globalMutations,setGlobalMutations]=useState([]),[catalog,setCatalog]=useState(null),[tab,setTab]=useState('sanitize'),[product,setProduct]=useState('SA'),[seed,setSeed]=useState('1589'),[date,setDate]=useState(localDate),[bundle,setBundle]=useState(null),[validation,setValidation]=useState(null),[error,setError]=useState(''),[busy,setBusy]=useState(false),[campaign,setCampaign]=useState(null),[caseLimit,setCaseLimit]=useState(30),[preview,setPreview]=useState(null);
 async function loadInitial(){setBusy(true);setError('');try{setCatalog(await api('/catalog'))}catch(e){setError(e.message)}finally{setBusy(false)}}
 useEffect(()=>{loadInitial()},[]);
 useEffect(()=>{if(!campaign||!['QUEUED','RUNNING'].includes(campaign.status))return;const t=setTimeout(()=>api('/campaigns/'+campaign.id).then(setCampaign).catch(e=>setError(e.message)),800);return()=>clearTimeout(t)},[campaign]);
 function chooseProduct(id){if(id===product)return;if((bundle||globalMutations.length||journey.length>1||journey.some(item=>Object.keys(item.options).length||Object.keys(item.overrides).length||item.mutations.length||item.channel!==createMovement(catalog.products.find(p=>p.id===product),item.movement).channel||item.profile!==createMovement(catalog.products.find(p=>p.id===product),item.movement).profile))&&!window.confirm('Trocar o produto substitui a jornada atual. Continuar?'))return;setGlobalMutations([]);const p=catalog.products.find(p=>p.id===id);setJourney([createMovement(p)]);setProduct(id);setBundle(null);setValidation(null);setPreview(null);setError('');setImportSummary('');setImportAudit(null);setWorkspace(null);}
 function spec(){return {...scenarioFromJourney(product,journey,seed,date),mutations:globalMutations}}
 function clearResults(){setBundle(null);setPreview(null);setValidation(null);}
 function changeJourney(next){setJourney(next);clearResults()}
 async function openBundle(b){
 const p=catalog.products.find(p=>p.id===b.spec.product);
 if(!p)throw Error('O produto deste cenário não está disponível no catálogo atual.');
 const restored=formFromBundle(b,p);
 setProduct(p.id);setJourney(restored.journey);setGlobalMutations(restored.mutations);setImportSummary('');setImportAudit(null);setWorkspace(null);
 setSeed(String(b.spec.seed));setDate(dateInput(b.spec.referenceDate));
 setBundle(b);setPreview(b.artifacts[0]);setValidation(null);setTab('scenario');
 setValidation(await api('/validate',b));
 }
 async function perform(action){setBusy(true);setError('');try{await action()}catch(e){setError(e.message)}finally{setBusy(false)}}
 async function generate(){const b=await api('/generate',spec());setBundle(b);setValidation(null);setPreview(b.artifacts[0]);setValidation(await api('/validate',b));}
 async function loadScenario(read){await perform(async()=>{
  const request=await read();const imported=await api('/generation/workspace',{...request,product:request.product===undefined?product:request.product,seed:Number(seed),referenceDate:date});
  setReview(diagnoseHdi(imported));setWorkspace(imported);clearResults();setTab('scenario');setFormRevision(old=>old+1);setImportAudit({report:imported.report,warnings:imported.warnings});setImportSummary('Massa sanitizada · '+imported.files.length+' arquivos');
 })}
 async function exportWorkspace(request){const {files,catalogHash,productContext}=workspace;return api('/generation/workspace/export',{workspace:{files,catalogHash,productContext},...request})}
 async function workspaceContext(product){const resolved=await api('/generation/workspace/context',{workspace,product});setWorkspace(resolved);return resolved}
 function exitWorkspace(){setWorkspace(null);setImportSummary('');setImportAudit(null);setError('');clearResults();setFormRevision(old=>old+1)}
 async function fuzz(){const base=spec();const mutationIds=[...new Set([...base.mutations.map(m=>m.id),...base.journey.flatMap(i=>i.mutations.map(m=>m.id))])];base.mutations=[];base.journey=base.journey.map(i=>({...i,mutations:[]}));const {id}=await api('/campaigns',{base,seed:Number(seed),maxCases:Number(caseLimit),maxMutations:1,durationSeconds:60,execute:false,mutationIds});setCampaign({id,status:'QUEUED',completed:0,cases:[],groups:{}})}
 const decoded=decodeArtifact;
 if(!catalog)return <main className="loading"><h1>Speedy DataLab</h1><p role={error?'alert':'status'}>{error||'Carregando catálogo…'}</p>{error&&<button disabled={busy} onClick={loadInitial}>Tentar novamente</button>}</main>;
 return <LabShell tab={tab} navigate={id=>{setError('');setTab(id)}}>
 {error&&<div role="alert" className="error">{error}</div>}
 <div hidden={tab!=='scenario'}><ScenarioLoad key={formRevision} busy={busy} onLoad={loadScenario} onInspect={request=>api('/generation/import-scenario/inspect',request)} onFileInspect={request=>api('/sanitize/file/inspect',request)} summary={importSummary} audit={importAudit}/>
 {workspace&&(review.length ? <ReferenceReview key={formRevision} workspace={workspace} pairs={review}
   busy={busy} onExport={exportWorkspace} onCancel={exitWorkspace} onKeep={()=>setReview([])}/>
   : <MassaWorkspace workspace={workspace} onExport={exportWorkspace} onExit={exitWorkspace} onContext={workspaceContext} products={catalog.products} busy={busy}/>)}</div>
 {(tab==='scenario'&&!workspace||tab==='fuzz')&&<div className="content-grid journey-content">{globalMutations.length>0&&<details className="catalog"><summary>Mutações globais do cenário · {globalMutations.length}</summary>{globalMutations.map((mutation,index)=><div className="actions" key={index}><span>{catalog.mutations.find(m=>m.id===mutation.id)?.description||mutation.id}</span><button disabled={busy} onClick={()=>{setGlobalMutations(old=>old.filter((_,i)=>i!==index));clearResults()}}>Remover</button></div>)}</details>}<JourneyBuilder key={formRevision} catalog={catalog} product={product} onProduct={chooseProduct} items={journey} onChange={changeJourney} seed={seed} onSeed={v=>{setSeed(v);clearResults()}} date={date} onDate={v=>{setDate(v);clearResults()}} busy={busy||tab==='fuzz'&&['RUNNING','QUEUED'].includes(campaign?.status)} onGenerate={()=>perform(generate)} mode={tab} onFuzz={()=>perform(fuzz)} caseLimit={caseLimit} onCaseLimit={setCaseLimit}/>
 <section className="results">{tab==='fuzz'?<><div className="section-title"><h2>Campanha</h2>{campaign&&<button disabled={busy} onClick={()=>perform(async()=>setCampaign(await api('/campaigns/'+campaign.id)))}>Atualizar</button>}</div>{campaign?<><span className={'status '+(['FAILED','STOPPED'].includes(campaign.status)?'status-error':'')}>{statusLabel(campaign.status)}</span><div className="metric">{campaign.completed}<small>casos processados</small></div><p>{Object.keys(campaign.groups||{}).length} grupos de resultados</p>{['QUEUED','RUNNING'].includes(campaign.status)&&<button disabled={busy} onClick={()=>perform(()=>api('/campaigns/'+campaign.id+'/cancel'))}>Cancelar após o caso atual</button>}<div className="case-list">{campaign.cases?.map(c=><div key={c.index}><span>#{c.index+1}</span><strong>{statusLabel(c.status)}</strong>{c.bundleId&&<button disabled={busy} onClick={()=>perform(async()=>{await openBundle(await api('/bundles/'+c.bundleId))})}>Abrir</button>}</div>)}</div>{campaign.error&&<p className="error">{campaign.error}</p>}</>:<div className="empty"><h3>Nenhuma campanha iniciada</h3><p>Configure a jornada e o limite de casos para iniciar.</p></div>}</>:<><div className="section-title"><h2>Prévia da jornada</h2>{bundle&&<span className="count">{bundle.steps.length} etapas</span>}</div>{bundle?<><div className={'status '+(validation?validation.valid?'':'status-error':'status-pending')} role="status">{validation?validation.valid?'Validação estática aprovada':'Validação estática reprovada':'Validação pendente'}</div><p className="hint">A validação estática não confirma o aceite no sistema de destino.</p><ol className="journey">{bundle.steps.map((s,i)=><li key={s.id}><span>{i+1}</span><div><strong>{labels[s.movement]||s.movement} · {s.id.endsWith('-02')?'Apólice / DOC':s.artifacts.some(n=>bundle.artifacts.find(a=>a.name===n)?.direction==='SOAP')?'Proposta XML':s.artifacts.some(n=>bundle.artifacts.find(a=>a.name===n)?.direction==='IDA')?'Proposta batch':s.artifacts.some(n=>bundle.artifacts.find(a=>a.name===n)?.direction==='JAVA')?'Java':'Retorno batch'}</strong><small>{bundle.resolved[s.id+'.identity']?.policyFull||bundle.resolved[s.id.replace(/-0[12]$/,'')+'.identity']?.policyFull||s.id}</small>{bundle.resolved[s.id+'.identity']?.previousPolicy&&<small>Anterior: {bundle.resolved[s.id+'.identity'].previousPolicy}</small>}</div></li>)}</ol><div className="artifact-tabs">{bundle.artifacts.map(a=><button key={a.name} className={preview?.name===a.name?'selected':''} onClick={()=>setPreview(a)}>{bundle.steps.findIndex(s=>s.artifacts.includes(a.name))+1} · {a.direction} · {labels[a.movement]}</button>)}</div>{preview&&<><div className="file-label">{preview.name}</div><pre className="preview">{decoded(preview).slice(0,16000)}</pre>{decoded(preview).length>16000&&<p className="hint">Prévia limitada a 16.000 caracteres. O ZIP contém o arquivo completo.</p>}</>}<div className="actions"><a className="secondary" href={'/api/bundles/'+bundle.id+'/export'}>Baixar pacote ZIP ↓</a><button disabled={busy||validation?.valid!==false} onClick={()=>perform(async()=>{const reduced=await api('/bundles/'+bundle.id+'/reduce',{});setBundle(reduced);setPreview(reduced.artifacts[0]);setValidation(null);setValidation(await api('/validate',reduced))})}>Reduzir falha</button></div>{validation&&!validation.valid&&<details><summary>Detalhes da validação</summary><ul>{validation.checks.filter(c=>c.severity==='ERROR').slice(0,30).map((c,i)=><li key={i}>{c.code}: {c.message}</li>)}</ul></details>}</>:<div className="empty"><h3>Nenhum cenário gerado</h3><p>Configure a jornada e clique em Gerar cenário.</p></div>}</>}</section></div>}
 <div hidden={tab!=='sanitize'}><Sanitize/></div>
 </LabShell>
}
createRoot(document.getElementById('root')).render(<App/>);
