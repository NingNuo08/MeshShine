from pathlib import Path
import sys, re, xml.etree.ElementTree as xml, hashlib, zipfile
sys.dont_write_bytecode = True
from verify_brand import check_brand_assets
res=Path('android/src/main/res')
print(check_brand_assets(res),'brand variants verified')
# Fail the compatibility check if a future updater exposes a broader filesystem scope.
ns='{http://schemas.android.com/apk/res/android}'
manifest=xml.parse(res.parent/'AndroidManifest.xml').getroot()
providers=[p for p in manifest.findall('application/provider')
    if p.get(ns+'name')=='.ui.dashboard.MeshUpdateFileProvider']
assert len(providers)==1
provider=providers[0]
assert provider.get(ns+'authorities')=='${applicationId}.updates'
assert provider.get(ns+'exported')=='false' and provider.get(ns+'grantUriPermissions')=='true'
assert len(provider.findall('meta-data'))==1
meta=provider.find('meta-data')
assert meta.get(ns+'name')=='android.support.FILE_PROVIDER_PATHS'
assert meta.get(ns+'resource')=='@xml/mesh_update_paths'
paths=xml.parse(res/'xml/mesh_update_paths.xml').getroot()
assert paths.tag=='paths' and len(list(paths))==1
assert list(paths)[0].tag=='cache-path'
assert list(paths)[0].attrib=={'name':'verified_release','path':'mesh-updates/ready/'}
assert sum(p.get(ns+'name')=='android.permission.REQUEST_INSTALL_PACKAGES'
    for p in manifest.findall('uses-permission'))==1
print('Update FileProvider scope verified')
count=0
for f in ('strings','string-arrays','dashboard','roles'):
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
