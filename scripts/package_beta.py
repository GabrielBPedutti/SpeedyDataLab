"""Build committed source in isolation; distribute only the runnable app."""
from pathlib import Path
import argparse,subprocess,hashlib,json,zipfile,shutil,datetime,os

def run(args,cwd):
 subprocess.run(args,cwd=cwd,check=True)

def main():
 parser=argparse.ArgumentParser();parser.add_argument('--version',default='0.1.0-beta.1');args=parser.parse_args()
 import re
 if not re.fullmatch(r'[0-9A-Za-z][0-9A-Za-z.-]*',args.version):raise SystemExit('Versao invalida')
 root=Path(__file__).resolve().parent.parent
 if subprocess.check_output(['git','status','--porcelain'],cwd=root).strip():raise SystemExit('Git deve estar limpo antes de gerar a beta.')
 build=root/'output'/'beta-build'/args.version;release=root/'output'/'releases'/('SpeedyDataLab-'+args.version+'-windows');archive=Path(str(release)+'.zip')
 if build.exists() or release.exists() or archive.exists():raise SystemExit('Destino existente; utilize outra versao. Nenhum pacote anterior foi substituido.')
 revision=subprocess.check_output(['git','rev-parse','HEAD'],cwd=root).decode().strip()
 build.mkdir(parents=True);files=subprocess.check_output(['git','ls-tree','-r','--name-only','-z',revision],cwd=root).decode().split('\0');manifest=[]
 for name in sorted(set(files)):
  if not name or not (name.startswith(('src/','frontend/','.mvn/','scripts/beta/')) or name in ['sensitive-rules.json','pom.xml','mvnw','mvnw.cmd']):continue
  blob=subprocess.check_output(['git','show',revision+':'+name],cwd=root);target=build/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(blob);manifest.append({'path':name,'sha256':hashlib.sha256(blob).hexdigest()})
 sourcehash=hashlib.sha256(json.dumps(manifest,sort_keys=True,separators=(',',':')).encode()).hexdigest()
 evidence={'version':args.version,'baseCommit':revision,'workingTreeSnapshot':False,'sourceHash':sourcehash,'files':manifest,'builtAtUtc':datetime.datetime.now(datetime.timezone.utc).isoformat()}
 (build/'source-snapshot.json').write_text(json.dumps(evidence,indent=2),encoding='utf8')
 print('Snapshot: '+sourcehash,flush=True)
 run(['cmd.exe','/d','/c','npm.cmd','ci','--prefix','frontend'],build)
 run(['cmd.exe','/d','/c','npm.cmd','run','build','--prefix','frontend'],build)
 tests=sorted(str(p.relative_to(build)) for p in (build/'frontend'/'src').glob('*.test.js'))
 run(['node','--test']+tests,build)
 run(['cmd.exe','/d','/c','mvnw.cmd','package'],build)
 jar=build/'target'/'speedy-datalab-0.1.0.jar'
 with zipfile.ZipFile(jar) as z:
  names=z.namelist()
  if 'BOOT-INF/classes/static/index.html' not in names:raise RuntimeError('Frontend ausente no JAR')
 release.mkdir(parents=True);(release/'interno').mkdir()
 for name in ['INICIAR.cmd','interno/inicializacao.ps1']:shutil.copy2(build/'scripts'/'beta'/name,release/name)
 shutil.copy2(jar,release/'interno'/'speedy-datalab.jar')
 shutil.copy2(build/'sensitive-rules.json',release/'sensitive-rules.json')
 evidence['jarSHA256']=hashlib.sha256(jar.read_bytes()).hexdigest()
 (build/'version-info.json').write_text(json.dumps(evidence,indent=2),encoding='utf8')
 allowed={'sensitive-rules.json','INICIAR.cmd','interno/inicializacao.ps1','interno/speedy-datalab.jar'}
 actual={p.relative_to(release).as_posix() for p in release.rglob('*') if p.is_file()}
 if actual!=allowed:raise RuntimeError('Arquivos inesperados no pacote: '+str(actual.symmetric_difference(allowed)))
 with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED) as z:
  for name in sorted(actual):z.write(release/name,release.name+'/'+name)
 digest=hashlib.sha256(archive.read_bytes()).hexdigest();Path(str(archive)+'.sha256').write_text(digest+'  '+archive.name+'\n',encoding='ascii')
 (build/'release-evidence.json').write_text(json.dumps({'zip':str(archive),'sha256':digest,'sourceHash':sourcehash,'files':sorted(actual)},indent=2),encoding='utf8')
 print(json.dumps({'zip':str(archive),'sha256':digest,'size':archive.stat().st_size}),flush=True)

if __name__=='__main__':main()
