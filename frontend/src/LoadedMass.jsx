import React,{useState} from 'react';
import {decodeArtifact} from './artifactEncoding';

export default function LoadedMass({files,filesOnly,onNew,busy}){
 const [index,setIndex]=useState(0);const file=files[index]||files[0];if(!file)return null;
 function download(){const bytes=Uint8Array.from(atob(file.contentBase64),c=>c.charCodeAt(0));const url=URL.createObjectURL(new Blob([bytes],{type:'application/octet-stream'}));const link=document.createElement('a');link.href=url;link.download=file.name.replace(/.*[/\\]/,'');link.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
 return <section className="loaded-mass"><div className="section-title"><h2>Arquivos da massa <span className="count">{files.length}</span></h2>{filesOnly&&<button disabled={busy} className="secondary" onClick={onNew}>Novo cenário</button>}</div><label>Arquivo<select aria-label="Arquivo da massa" value={Math.min(index,files.length-1)} onChange={e=>setIndex(Number(e.target.value))}>{files.map((item,i)=><option key={i} value={i}>{item.name}</option>)}</select></label><p className="file-label">{file.format} · {file.encoding} {file.contract||file.layout?'· '+(file.contract||file.layout):''}</p><details open={filesOnly}><summary>Prévia do arquivo</summary><pre className="preview">{decodeArtifact(file).slice(0,16000)}</pre></details><button className="secondary" disabled={busy} onClick={download}>Baixar arquivo</button></section>;
}
