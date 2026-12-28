import React from 'react';
import FieldLabel from './FieldLabel';
import {movementSections,paymentChoices,paymentLabels} from './scenarioChoices';
function Field({label,value,onChange,type='text',...rest}){return <FieldLabel label={label}><input type={type} value={value??''} onChange={e=>onChange(e.target.value)} {...rest}/></FieldLabel>}
function Money({label,value,onChange}){return <Field label={label} type="number" min="0" step="0.01" placeholder="Automático" value={value===undefined?'':Number(value)/100} onChange={v=>onChange(v===''?undefined:Math.round(Number(v)*100))}/>}
export default function ScenarioOptions({movement,options,option,fields,personTypes=[],grouped=false}){
 const sections=movementSections(movement),payments=paymentChoices(fields);
 const insured=<>
 {sections.insured&&<FieldLabel label="Segurado"><select aria-label="Segurado" value={options.personType||''} onChange={e=>option('personType',e.target.value)}><option value="">{movement==='RENOVACAO'?'Apólice anterior':'Pessoa física (automático)'}</option>{personTypes.map(code=><option key={code} value={code}>{{'1':'Pessoa física','2':'Pessoa jurídica'}[code]||code}</option>)}</select></FieldLabel>}
 {sections.insured&&<Field label="Documento" value={options.document} onChange={v=>option('document',v)} placeholder="CPF / CNPJ automático"/>}
 </>,payment=<>
 {sections.money&&<Money label="Prêmio líquido (R$)" value={options.premiumCents} onChange={v=>option('premiumCents',v)}/>}
 {sections.money&&<Field label="Parcelas" type="number" min="1" max="12" placeholder="Automático" value={options.installments} onChange={v=>option('installments',v===''?undefined:Number(v))}/>}
 {sections.money&&payments.length>0&&<FieldLabel label="Pagamento"><select aria-label="Pagamento" value={options.paymentCode||''} onChange={e=>option('paymentCode',e.target.value)}><option value="">Automático / anterior</option>{payments.map(code=><option key={code} value={code}>{paymentLabels[code]||code}</option>)}</select></FieldLabel>}
 {sections.parcel&&<Field label="Número da parcela" type="number" min="1" placeholder="Automático" value={options.parcelNumber} onChange={v=>option('parcelNumber',v)}/>}
 </>,proposal=<>{sections.effect&&<Field label="Data de efeito" type="date" value={options.effectDate} onChange={v=>option('effectDate',v)}/>}</>,broker=<>
 {sections.commission&&<Field label="Comissão (%)" type="number" min="0" max="100" step="0.01" placeholder="Automática" value={options.commissionBasisPoints===undefined?'':options.commissionBasisPoints/100} onChange={v=>option('commissionBasisPoints',v===''?undefined:Math.round(Number(v)*100))}/>}
 </>;
 function group(label,content){return <details className="business-fields" data-subject={label} key={label}><summary>{label}</summary><div className="form-grid">{content}</div></details>}
 return <>
 {grouped?<>{sections.insured&&group('Segurado',insured)}{(sections.money||sections.parcel)&&group('Pagamento',payment)}{sections.effect&&group('Proposta',proposal)}{sections.commission&&group('Corretor',broker)}</>:<div className="form-grid scenario-basics">{insured}{payment}{proposal}{broker}</div>}
 {sections.vehicle&&<details className="business-fields" data-subject="Veículo"><summary>{movement==='ENDOSSO'?'Alterar veículo':'Veículo'}</summary><div className="form-grid">
 <Field label="Código FIPE" value={options.fipe} onChange={v=>option('fipe',v)} placeholder="Automático"/>
 <Field label="Ano do modelo" type="number" value={options.modelYear} onChange={v=>option('modelYear',v)} placeholder="Automático"/>
 <Field label="Placa" value={options.plate} onChange={v=>option('plate',v)} placeholder="Automática"/>
 <Field label="Chassi" maxLength={17} value={options.chassis} onChange={v=>option('chassis',v)} placeholder="Automático"/>
 <Field label="CEP de risco" maxLength={8} value={options.postalCode} onChange={v=>option('postalCode',v)} placeholder="Automático"/>
 </div></details>}
 {sections.insurance&&<details className="business-fields" data-subject="Coberturas"><summary>{movement==='ENDOSSO'?'Alterar limites de cobertura':'Limites de cobertura'}</summary><div className="form-grid">
 <Money label="Danos materiais (R$)" value={options.materialLimitCents} onChange={v=>option('materialLimitCents',v)}/>
 <Money label="Danos corporais (R$)" value={options.bodilyLimitCents} onChange={v=>option('bodilyLimitCents',v)}/>
 </div></details>}
 {sections.dates&&<details className="business-fields" data-subject="Proposta"><summary>Vigência</summary><div className="form-grid">
 <Field label="Início da vigência" type="date" value={options.startDate} onChange={v=>option('startDate',v)}/>
 <Field label="Fim da vigência" type="date" value={options.endDate} onChange={v=>option('endDate',v)}/>
 </div></details>}
 </>;
}
