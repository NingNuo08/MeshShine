#!/usr/bin/env python3
"""Generate byte-integrity records for the exact experiment payload only."""
import hashlib,json,sys
from pathlib import Path
if len(sys.argv)!=3:raise SystemExit('usage: generate_payload.py <staged bundle directory> <new Go file>')
base=Path(sys.argv[1]).resolve();destination=Path(sys.argv[2]);assert base.is_dir() and not destination.exists(), 'require a new output'
relative=['DRY-RUN-ONLY.txt','reference/MeshShine-Windows-0.4.0-local-x64.zip','reference/REFERENCE-ONLY.txt']+['payload/core/'+x for x in ['tailscaled.exe','wintun.dll','WINTUN-LICENSE.txt','WINTUN-PROVENANCE.json','CORE-NOTICES.txt','CORE-DEPENDENCIES.json','BUILD-PROVENANCE.json','BUILD-COMMAND.txt','BUILDINFO.txt']]
records=[]
for rel in sorted(relative):
 f=base/rel;assert f.is_file() and f.resolve()==f and f.stat().st_size>0,rel
 records.append((rel,f.stat().st_size,hashlib.sha256(f.read_bytes()).hexdigest()))
destination.write_text('// Code generated from the frozen experimental payload; do not edit.\npackage main\nvar payloadRecords=[]FileRecord{\n'+''.join('{'+json.dumps(r)+','+str(n)+','+json.dumps(h)+'},\n' for r,n,h in records)+'}\n')
