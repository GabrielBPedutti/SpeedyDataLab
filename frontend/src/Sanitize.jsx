import React,{useState} from 'react'
import {FileText,FileArchive,ScanLine,ShieldCheck,Download,LockKeyhole} from 'lucide-react'
import ZipSanitize from './ZipSanitize'
import FileSanitize from './FileSanitize'
const steps=[
 [ScanLine,'Identificação','O sistema reconhece o formato e o layout do arquivo.'],
 [ShieldCheck,'Substituição','Os campos pessoais mapeados recebem dados fictícios.'],
 [Download,'Download','O arquivo é baixado automaticamente. Revise o relatório antes de compartilhar.']
]
export default function Sanitize(){
 const [mode,setMode]=useState('file')
 return <>
  <section className="upload-panel">
   <div className="type-bar" role="group" aria-label="Tipo de arquivo">
    {[[FileText,'file','Arquivo individual'],[FileArchive,'zip','Pacote ZIP']].map(([Icon,id,label])=>
      <button key={id} aria-pressed={mode===id} onClick={()=>setMode(id)}><Icon size={18}/>{label}</button>)}
   </div>
   <div hidden={mode!=='file'}><FileSanitize/></div><div hidden={mode!=='zip'}><ZipSanitize/></div>
   <div className="privacy"><LockKeyhole size={15}/>{mode==='file'?'O processamento é local e o arquivo original permanece intacto.':'O ZIP é processado localmente. Revise os nomes dos arquivos antes de compartilhar.'}</div>
  </section>
  <section className="how"><h2>Como funciona</h2>
   <div>{steps.map(([Icon,title,text])=><article key={title}><span><Icon size={20}/></span><div><h3>{title}</h3><p>{text}</p></div></article>)}</div>
  </section>
 </>
}
