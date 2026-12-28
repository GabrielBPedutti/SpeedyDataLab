import React,{useState,useRef} from 'react'
import {ShieldCheck,Layers,FlaskConical,PanelLeft,ChevronRight,BookOpen,X,Menu,Monitor} from 'lucide-react'

const pages = {
  sanitize: [ShieldCheck,'Sanitizar arquivos','Substitua dados pessoais por valores fictícios em arquivos de teste.'],
  scenario: [Layers,'Gerar cenários','Configure a sequência de movimentos ou carregue uma massa existente.'],
  fuzz: [FlaskConical,'Fuzzing','Teste variações do cenário e analise os resultados da validação estática.']
}
function Waves(){
  return <svg className="waves" viewBox="0 0 232 205" aria-hidden="true">
    <defs><linearGradient id="wave"><stop stopColor="#426cff"/><stop offset="1" stopColor="#28c8fa"/></linearGradient></defs>
    {Array.from({length:26},(_,i)=><path key={i} fill="none" stroke="url(#wave)" opacity={0.18+i*.012} strokeWidth=".8" d={`M-10 ${172-i*4} C70 ${180-i*5},135 ${-75+i*13},250 ${50+i*4}`}/>)}
  </svg>
}
function Guide({guide}){
  return <dialog className="guide" ref={guide} aria-labelledby="guide-name" onClick={e=>{if(e.target===guide.current)guide.current.close()}}>
    <div><div className="guide-title"><h2 id="guide-name">Guia de uso</h2><button aria-label="Fechar guia" onClick={()=>guide.current.close()}><X size={20}/></button></div>
    <h3>Sanitizar arquivos</h3><p>Envie um JSON, XML ou TXT. Para manter as substituições consistentes entre arquivos, reúna-os em um único ZIP. Para arquivos individuais com mais de um layout, selecione o correspondente à origem. Em um ZIP, layouts ambíguos bloqueiam a exportação.</p>
    <p>O download começa após o processamento. Uma entrada sem tratamento bloqueia o ZIP. A sanitização é seletiva. Revise os avisos, os dados preservados e os nomes dos arquivos antes de compartilhar.</p>
    <h3>Gerar cenários</h3><p>Escolha o produto e configure os movimentos em ordem. Use a mesma semente, data e versão do catálogo para reproduzir um cenário. Confira a validação antes de baixar o pacote.</p>
    <h3>Fuzzing</h3><p>Escolha as mutações e o limite de casos para testar variações da jornada. A validação estática não garante o aceite da seguradora.</p></div>
  </dialog>
}
export default function LabShell({tab,navigate,children}){
 const [collapsed,collapse]=useState(false),[open,toggle]=useState(false)
 const guide=useRef(null)
 const [,title,subtitle]=pages[tab]
 return <div className={'lab'+(collapsed?' narrow':'')+(open?' expanded':'')} onKeyDown={e=>{if(e.key==='Escape')toggle(false)}}>
   {open&&<button className="scrim" onClick={()=>toggle(false)} aria-label="Fechar navegação"/>}
   <aside className="rail" id="navigation">
     <div className="wordmark"><img src="/speedy.svg" width="34" height="34" alt=""/><span>Speedy <b>DataLab</b></span><button className="close-menu" aria-label="Fechar menu" onClick={()=>toggle(false)}><X size={17}/></button></div>
     <div className="rail-title">Ferramentas</div>
     <nav aria-label="Ferramentas">{Object.entries(pages).map(([id,[Icon,label]])=>
       <button key={id} title={label} aria-label={label} aria-current={tab===id?'page':undefined} onClick={()=>{navigate(id);toggle(false);window.scrollTo(0,0)}}><Icon size={19}/><span>{label}</span></button>)}</nav>
     <div className="rail-base"><Waves/><div className="machine" title="Ambiente local"><Monitor size={19}/><span>Ambiente local</span><i/></div></div>
   </aside>
   <div className="stage">
    <div className="topline">
      <button className="rail-toggle" aria-label={collapsed?'Expandir menu':'Recolher menu'} aria-expanded={!collapsed} aria-controls="navigation" onClick={()=>collapse(!collapsed)}><PanelLeft size={19}/></button>
      <button className="open-menu" aria-label="Abrir menu" aria-expanded={open} aria-controls="navigation" onClick={()=>toggle(true)}><Menu size={21}/></button>
      <span className="crumb">AutoCompara</span><ChevronRight className="trail" size={15}/><strong>{title}</strong>
      <button className="help" onClick={()=>guide.current.showModal()}><BookOpen size={17}/>Guia de uso</button>
    </div>
    <main className={'lab-main '+tab}><header><h1>{title}</h1><p>{subtitle}</p></header>{children}</main>
   </div>
   <Guide guide={guide}/>
 </div>
}
