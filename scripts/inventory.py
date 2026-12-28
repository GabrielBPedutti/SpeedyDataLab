"""Read-only Git inventory. Only writes artifacts inside this project."""
import argparse, hashlib, json, re, subprocess, unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPOS = {
 'ACSA': ['autocompara2-java-1589','autocompara-SA-AC-Delphi'],
 'ACAllianz': ['autocompara2-java-5177','autocompara-delphi-5177'],
 'ACHDI': ['autocompara2-java-6572','autocompara-delphi-6572'],
 'ACZurich': ['autocompara2-java-6203'],
 'SA': ['santanderauto-delphi-1589'],
}
def git(repo,*args):
 return subprocess.check_output(['git','-C',str(repo),*args],stderr=subprocess.PIPE)
def read(repo,ref,path):
 raw=git(repo,'show',f'{ref}:{path}')
 try:return raw.decode('utf-8-sig')
 except UnicodeDecodeError:return raw.decode('cp1252',errors='replace')
def policy(name):
 n=name.lower()
 if any(x in n for x in ['nome','logradouro','bairro','email','telefone','cpf','cnpj','chassi','placa']):return 'SYNTHETIC'
 if any(x in n for x in ['produto','cobertura','pagamento','pacote']):return 'OPERATOR'
 return 'DERIVED'
def active_delphi(text):
 # Keep string literals (including URLs) and source positions; blank only comments.
 pattern=r"'(?:[^']|'')*'|//[^\r\n]*|\{.*?\}|\(\*.*?\*\)"
 return re.sub(pattern,lambda m:m.group() if m.group().startswith("'") else re.sub(r'[^\r\n]',' ',m.group()),text,flags=re.S)

def delphi_layouts(text,repo,sha,path,product):
 text=active_delphi(text)
 layouts=[]
 for ctor in re.finditer(r'^constructor\s+(\w+)\.Create(?:\([^\n]*\))?\s*;',text,re.M):
  end=re.search(r'^(?:constructor|destructor|function|procedure)\s+',text[ctor.end():],re.M)
  body=text[ctor.end():ctor.end()+end.start()] if end else text[ctor.end():]
  records=[]
  for sec in re.finditer(r"TSPDSecaoTipado\.Create\('([^']+)',\s*\[(.*?)\]\)",body,re.S):
   code=sec.group(1)
   if len(code)!=2:continue
   fields=[];offset=1
   for m in re.finditer(r"TSPDDadoTipado\.Create\('((?:[^']|'')*)',\s*(\w+),\s*(\d+)(?:,\s*'([^']*)')?",sec.group(2)):
    label,typ,width,fmt=m.groups();width=int(width);words=re.findall(r'[A-Za-z0-9]+',unicodedata.normalize('NFKD',label).encode('ascii','ignore').decode())
    name=(words[0].lower()+''.join(w[:1].upper()+w[1:] for w in words[1:])) if words else 'filler'
    fields.append({'nome':name,'aliases':[label],'inicio':offset,'fim':offset+width-1,'tipo':{'tdInteiro':'NUMERO','tdDecimal':'DECIMAL','tdData':'DATA'}.get(typ,'TEXTO'),'format':fmt,'policy':policy(label),'required':None,'status':'LAYOUT_ONLY','valoresPermitidos':[],'source':{'repo':repo,'commit':sha,'path':path,'line':text[:ctor.end()+sec.start()+m.start()].count('\n')+1}});offset+=width
   if fields:records.append({'codigo':code,'campos':fields})
  if records:layouts.append({'nome':product+'-'+ctor.group(1),'tipo':'DELPHI','registros':records,'source':{'repo':repo,'commit':sha,'path':path},'ordemRegistros':[r['codigo'] for r in records]})
 return layouts
def setters(text):
 clean=re.sub(r'/\*.*?\*/|//[^\n]*','',text,flags=re.S)
 out={}
 for m in re.finditer(r'public\s+void\s+set(\w+)\s*\([^)]*\)\s*\{',clean):
  start=m.end();depth=1;i=start
  while i<len(clean) and depth:
   depth += (clean[i]=='{')-(clean[i]=='}');i+=1
  body=clean[start:i-1];out[m.group(1).lower()]={
   'required': bool(re.search(r'\bverificarCampoObrigatorio\(',body)),
   'conditional':bool(re.search(r'\bif\s*\(',body)),
   'domain':(re.search(r',\s*(\w+)\.class',body).group(1) if re.search(r',\s*(\w+)\.class',body) else None),
   'maxLength':(int(re.search(r'validarTamanhoCampo\([^;]*?,\s*(\d+)\s*,',body,re.S).group(1)) if re.search(r'validarTamanhoCampo\([^;]*?,\s*(\d+)\s*,',body,re.S) else None),
   'rule':body.strip(),
  }
 return out
def main(base):
 target=ROOT/'src/main/resources/catalog';target.mkdir(parents=True,exist_ok=True)
 sa_repo=base/'santanderauto-delphi-1589'
 sa_sha=git(sa_repo,'rev-parse','main').decode().strip()
 xml_fields={}
 xml_paths=['MCS/Speedy_SantanderAutoXE7/WsSpeedy_AutoProp/Units_UsoComumProp/uPropostaGeral.pas','MCS/Speedy_SantanderAutoXE7/WsSpeedy_AutoProp/Units_UsoComumProp/uPropostaGeralProdutoMNR.pas']
 for xml_path in xml_paths:
  xml_text=read(sa_repo,sa_sha,xml_path)
  for match in re.finditer(r"\b(?:oxmlSantander\w*|oxmlEntrada\w*|xmlEntradaSantander)(?:\.n)?\s*\[\s*'//([A-Za-z_][A-Za-z0-9_/]*)'",xml_text,re.I):
   name=match.group(1).split('/')[-1]
   xml_fields.setdefault(name,{'name':name,'source':{'repo':'santanderauto-delphi-1589','commit':sa_sha,'path':xml_path,'line':xml_text[:match.start()].count('\n')+1},'status':'XML_ACCESS_IN_CODE'})
 for name in ['CNPJCorretorDemais28','CNPJCorretorSantander28']:
  xml_fields.setdefault(name,{'name':name,'status':'EXPLICIT_XML_PRIVACY_POLICY','policy':'DOCUMENT','reason':'CNPJ do corretor substituido; conversor SA usa codigo SUSEP para vinculo'})
 xml_fields.setdefault('indicadorCorretorPrincipal28',{'name':'indicadorCorretorPrincipal28','status':'EXPLICIT_XML_PRIVACY_POLICY','policy':'PRESERVE','reason':'Indicador do XML legado observado; consumo pelo runtime nao confirmado'})
 (target/'xml-sa-fields.json').write_text(json.dumps({'fields':sorted(xml_fields.values(),key=lambda f:f['name'])},ensure_ascii=False,indent=2),encoding='utf-8')

 sources=[];contracts=[];capabilities=[];extracted=[]
 shared=base/'autocompara2-java-shared';ref=git(shared,'rev-parse','main').decode().strip()
 files=git(shared,'ls-tree','-r','--name-only',ref).decode().splitlines()
 domainpath=next(p for p in files if p.endswith('/DominiosSantander.java'))
 domains={}
 text=read(shared,ref,domainpath)
 for m in re.finditer(r'public enum (\w+)\s*\{(.*?)(?=\n\s*(?:private|public|protected))',text,re.S):
  domains[m.group(1)]=re.findall(r'\w+\s*\(\s*"([^"]*)"',m.group(2))
 for p in files:
  if '/entidades/santander/' not in p or not re.search(r'(?:Cotacao|Crivo|Vistoria|Proposta\w*)Request\.java$',p):continue
  s=read(shared,ref,p);cls=Path(p).stem
  vp=next((v for v in files if v.endswith('/'+cls+'Validador.java')),None)
  v=read(shared,ref,vp) if vp else '';rules=setters(v);fields=[]
  for m in re.finditer(r'@JsonProperty\("([^"]+)"\)\s*(?:@[^\n]+\s*)*(?:private|protected|public)\s+([\w<>]+)\s+(\w+)\s*;',s):
   wire,typ,var=m.groups();r=rules.get(var.lower(),{});dom=domains.get(r.get('domain'),[])
   fields.append({'name':wire,'javaName':var,'type':typ,'policy':policy(wire),'allowedValues':dom,
    **r,'source':{'repo':shared.name,'commit':ref,'path':p,'line':s[:m.start()].count('\n')+1},
    'validationSource':{'path':vp,'status':'EXTRACTED_REQUIRES_RUNTIME_CHECK'}})
  if fields:contracts.append({'id':cls,'fields':fields})
 sources.append({'repo':shared.name,'commit':ref,'role':'shared-validation'})
 for product,repos in REPOS.items():
  for name in repos:
   repo=base/name;sha=git(repo,'rev-parse','main').decode().strip();paths=git(repo,'ls-tree','-r','--name-only',sha).decode().splitlines()
   java='java' in name;insurer={'ACSA':'1589','ACAllianz':'5177','ACHDI':'6572','ACZurich':'6203','SA':'1589'}[product]
   evidence=[];delphi_fields=[]
   for p in paths:
    numeric_path={'SA':'MCS/Speedy_SantanderAutoXE7/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas','ACSA':'MCS/Speedy_SantanderAutoCompara/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas','ACHDI':'MCS/Speedy_SantanderAutoXE7/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas','ACAllianz':'MCS/Speedy_SantanderAutoXE7/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas'}.get(product)
    active=(java and p.endswith('Resource'+insurer+'.java') and '/src/main/java/' in p) or (not java and ((p.endswith('/UProcessamentoTipado'+insurer+'.pas') and '/DLL_Tradutora_Proposta/' in p) or p==numeric_path))
    if not active:continue
    s=read(repo,sha,p)
    for i,line in enumerate(s.splitlines(),1):
     if (java and '@Path(' in line) or (not java and 'function ProcessaArquivo' in line):
      evidence.append({'path':p,'line':i,'declaration':line.strip()})
    if not java:
     extracted.extend(delphi_layouts(s,name,sha,p,product))
     for m in re.finditer(r"TSPDDadoTipado\.Create\('((?:[^']|'')*)',\s*(\w+),\s*(\d+)(?:,\s*'([^']*)')?",active_delphi(s)):
      label,typ,length,fmt=m.groups();delphi_fields.append({'name':label.replace("''","'"),'type':typ,'length':int(length),'format':fmt,'policy':policy(label),'required':None,'status':'LAYOUT_ONLY','source':{'repo':name,'commit':sha,'path':p,'line':s[:m.start()].count('\n')+1}})
   special=[]
   for p in paths:
    if java and p.endswith('/ValidadorEntrada.java') and '/proposta/' in p:
     s=read(repo,sha,p)
     special.extend({'field':k,**r,'source':{'repo':name,'commit':sha,'path':p}} for k,r in setters(s).items())
   sources.append({'repo':name,'product':product,'commit':sha,'evidence':evidence,'overrides':special,'fields':delphi_fields})
  channels=['JSON'] if product=='ACZurich' else (['XML','BATCH'] if product=='SA' else ['JSON','BATCH'])
  capabilities.append({'id':product,'label':product,'channels':channels,'profiles':['RCF','CASCO'] if product=='SA' else ['PADRAO'],
   'movements':['EMISSAO','COTACAO','CRIVO','VISTORIA'] if product=='ACZurich' else (['EMISSAO','ENDOSSO','CANCELAMENTO','RENOVACAO','PARCELA','COMISSAO','RECUSA'] if product=='SA' else ['EMISSAO','COTACAO','CRIVO','VISTORIA','ENDOSSO','CANCELAMENTO','RENOVACAO','PARCELA','COMISSAO','RECUSA']),
   'boundary':'JAVA' if product=='ACZurich' else 'BATCH','status':'INVENTORIED','runtimeValidated':False})
 qrepo=base/'QueryTipada';qsha=git(qrepo,'rev-parse','main').decode().strip()
 layouts=json.loads(read(qrepo,qsha,'src/main/resources/layouts/delphi-migrado.json'))
 for l in layouts['layouts']:
  for r in l['registros']:
   for f in r['campos']:
    f['policy']=policy(f['nome']);f['required']=None;f['status']='LAYOUT_ONLY'
    for xl in extracted:
     if not xl['nome'].startswith('SA-'):continue
     for xr in xl['registros']:
      if xr['codigo']!=r['codigo']:continue
      for xf in xr['campos']:
       if xf['inicio']==f['inicio'] and xf['fim']==f['fim'] and any(a.strip().lower()==b.strip().lower() for a in f.get('aliases',[]) for b in xf['aliases']):
        f['format']=xf.get('format');f['source']=xf['source']
 layouts['layouts'].extend(extracted)
 catalog={'schemaVersion':1,'products':capabilities,'sources':sources,'contracts':contracts,'domains':domains,'layoutSource':{'repo':'QueryTipada','commit':qsha},'warnings':['Metadados extraidos estaticamente; obrigatoriedade null significa desconhecida, nao opcional.','Geracao deve ser validada no runtime antes de certificacao de negocio.']}
 for name,doc in [('inventory.json',catalog),('layouts.json',layouts)]:
  (target/name).write_text(json.dumps(doc,ensure_ascii=False,indent=2),encoding='utf-8')
 report=['# Inventário da main','',f'{len(sources)-1} repositórios de produto; {len(contracts)} contratos compartilhados.','']
 for s in sources:
  report += [f"## {s['repo']}",f"Commit: `{s['commit']}`",'']
  for e in s.get('evidence',[]):report.append(f"- `{e['path']}:{e['line']}` — {e['declaration']}")
  report += [f"Campos de layout: {len(s.get('fields',[]))}; especializações Java: {len(s.get('overrides',[]))}.",'']
 report += ['## Limites','Zurich termina no Java. Campos de layout nao equivalem a regras de negocio confirmadas.','Detalhamento campo a campo: `src/main/resources/catalog/inventory.json` e `layouts.json`.']
 (ROOT/'docs').mkdir(exist_ok=True);(ROOT/'docs/INVENTARIO.md').write_text('\n'.join(report),encoding='utf-8')
 print(json.dumps({'repositories':len(sources)-1,'contracts':len(contracts),'fields':sum(len(c['fields']) for c in contracts),'layouts':len(layouts['layouts'])}))
if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--repos-root',type=Path,default=Path('C:/GIT'));main(parser.parse_args().repos_root)
