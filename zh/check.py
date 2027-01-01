from pathlib import Path
import sys, re, xml.etree.ElementTree as xml, hashlib, zipfile
sys.dont_write_bytecode = True
from verify_brand import check_brand_assets
res=Path('android/src/main/res')
print(check_brand_assets(res),'brand variants verified')
count=0
for f in ('strings','string-arrays','dashboard'):
    def read(folder):
        return {e.get('name'):list(e.itertext()) for e in xml.parse(res/folder/(f+'.xml')).getroot() if e.get('translatable')!='false'}
    en,zh=read('values'),read('values-zh')
    if en.keys()!=zh.keys(): raise ValueError(en.keys()^zh.keys())
    for k,v in en.items():
        def tokens(s):return sorted(re.findall(r'%[0-9$.]*[sdf]', ''.join(s)))
        if tokens(v)!=tokens(zh[k]) or len(v)!=len(zh[k]): raise ValueError(k)
    count+=len(en)
print(count,'resource keys verified')
if len(sys.argv)>1:
    with zipfile.ZipFile('upstream.apk') as a,zipfile.ZipFile(sys.argv[1]) as b:
        def hashes(z):return {p:hashlib.sha256(z.read(p)).hexdigest() for p in z.namelist() if p.endswith('/libgojni.so')}
        h=hashes(a)
        if not h or h!=hashes(b):raise ValueError('Native library mismatch')
        for p,digest in h.items(): print(p,digest)
