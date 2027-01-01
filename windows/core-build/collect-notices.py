import json,hashlib,sys,shutil,re
from pathlib import Path
b=Path(sys.argv[1]);out=Path(sys.argv[2]);out.mkdir(parents=True,exist_ok=True)
text=(b/'artifact/deps.jsonl').read_text();decoder=json.JSONDecoder();i=0;packages=[]
while i<len(text):
 while i<len(text) and text[i].isspace():i+=1
 if i==len(text):break
 x,i=decoder.raw_decode(text,i);packages.append(x)
assert packages and not any(x.get('Error') or x.get('Incomplete') for x in packages)
mods={}; paths={}; root=b/'gomod/tailscale.com@v1.106.7';goroot=b/'toolchain/go'
for x in packages:
 m=x.get('Module')
 if m:
  key=m['Path'];r=Path(m['Dir']);mods[key]=m;paths.setdefault(key,set()).add(Path(x['Dir']))
 else:
  key='Go standard library';r=goroot;paths.setdefault(key,set()).add(Path(x['Dir']))
  mods.setdefault(key,{'Path':key,'Version':'go1.27.4','Dir':str(r)})
pat=re.compile(r'^(LICENSE|LICENCE|COPYING|NOTICE|COPYRIGHT|PATENTS|UNLICENSE)(?:$|[. _-])',re.I)
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
manifest=[];notice=[];missing=[]
for key,m in sorted(mods.items()):
 base=Path(m['Dir']).resolve();selected=set()
 for used in paths[key]:
  used=used.resolve();assert used==base or base in used.parents
  for cur in (used,*used.parents):
   if cur!=base and base not in cur.parents:break
   for f in cur.iterdir():
    if f.is_file() and pat.match(f.name) and f.suffix.lower() not in ('.go','.c','.h','.py','.ts','.js','.rs'):
     selected.add(f)
   if cur==base:break
 if key=='tailscale.com':
  selected|={base/'licenses/windows.md',base/'licenses/tailscale.md'}
 if not selected:missing.append(key)
 version=m.get('Version') or 'v1.106.7';entry={k:m[k] for k in ('Path','Version','Sum','GoModSum') if k in m};entry['Version']=version;entry['licenses']=[]
 if key=='tailscale.com':entry.update({'Sum':'h1:UFEwT20+pFrRzvfAaotA3GboGB36bYE156nZYHG41iI=','GoModSum':'h1:08g+sbSF/Fp0Ax7W+vbaiuGBdoy9U8V+9v3ipvgUodU=','commit':'d2641f8fb86254fe12d145ff57e6846603ef0257'})
 for f in sorted(selected):
  rel=f.relative_to(base).as_posix();data=f.read_bytes();entry['licenses'].append({'relative':rel,'bytes':len(data),'sha256':sha(f)})
  notice.append(f'\n=== {key} {version} / {rel} ===\n'.encode()+data+b'\n')
 manifest.append(entry)
assert not missing,missing
(out/'CORE-DEPENDENCIES.json').write_text(json.dumps({'packages':len(packages),'modules_including_Go':len(mods),'modules':manifest},indent=2)+'\n')
(out/'CORE-NOTICES.txt').write_bytes(b'MeshShine standalone experiment -- actual Go package graph and original dependency notices\nSource network daemon: Tailscale v1.106.7 (BSD-3-Clause), no network source modification. Separate Wintun binary license accompanies its original DLL.\n'+b''.join(notice))
print('packages',len(packages),'modules including Go',len(mods),'license/notice files',sum(len(x['licenses']) for x in manifest),'total bytes',(out/'CORE-NOTICES.txt').stat().st_size)
