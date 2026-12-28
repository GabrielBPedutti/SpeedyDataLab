import React,{useState,useRef} from 'react'
import {Upload,LoaderCircle} from 'lucide-react'
export default function DropArea({zip=false,stage,select}){
 const input=useRef(null)
 const [hover,setHover]=useState(false),[warning,warn]=useState('')
 const formats=zip?['ZIP']:['JSON','XML','TXT']
 function pick(files){
  setHover(false)
  if(stage||!files?.length)return
  if(files.length!==1){warn('Selecione um arquivo por vez ou reúna os arquivos em um ZIP.');return}
  const file=files[0]
  if(!formats.includes(file.name.split('.').pop().toUpperCase())){
   warn(zip?'Use um arquivo .zip nesta aba.':'Use JSON, XML ou TXT. Para enviar um ZIP, selecione a aba Pacote ZIP.')
   return
  }
  warn('')
  select(file)
 }
 return <>
 <div className={'drop-area'+(hover?' hovering':'')} onDragOver={e=>{e.preventDefault();setHover(true)}} onDragLeave={e=>{if(!e.currentTarget.contains(e.relatedTarget))setHover(false)}} onDrop={e=>{e.preventDefault();pick(e.dataTransfer.files)}}>
   <img src="/files.svg" alt="" width="164" height="112" draggable="false"/>
   <h2>{hover?'Solte para processar':zip?'Arraste seu pacote ZIP aqui':'Arraste seu arquivo aqui'}</h2>
   <p>{zip?'Envie arquivos relacionados em um único pacote.':'Formatos aceitos: JSON, XML e TXT'}</p>
   <input type="file" ref={input} hidden disabled={!!stage} accept={formats.map(f=>'.'+f.toLowerCase()).join(',')} aria-label={zip?'Escolher ZIP':'Escolher arquivo'} onChange={e=>{pick(e.target.files);e.target.value=''}}/>
   <button className="pick" disabled={!!stage} onClick={()=>input.current.click()}>{stage?<LoaderCircle className="spin" size={18}/>:<Upload size={18}/>}{stage?'Processando…':zip?'Selecionar ZIP':'Selecionar arquivo'}</button>
 </div>
 {warning&&<p role="alert" className="error">{warning}</p>}
 </>
}
