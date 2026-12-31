from pathlib import Path
from zipfile import ZipFile
import os, subprocess, shutil, re, sys
apk=Path('upstream.apk')
sdk=Path(os.environ['ANDROID_HOME'])
tmp=Path('.bind')
if tmp.exists(): shutil.rmtree(tmp)
subprocess.run(['gobind','-lang=java','-tags=ts_omit_cachenetmap','-outdir=.bind','./libtailscale'],env=dict(os.environ,GOOS='android',GOARCH='arm64',CGO_ENABLED='1'),check=True)
sources=list((tmp/'java').rglob('*.java'))
subprocess.run(['javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',str(sdk/'platforms'/sys.argv[1]/'android.jar'),'-d',str(tmp/'classes'),*map(str,sources)],check=True)
subprocess.run(['jar','cf',str(tmp/'classes.jar'),'-C',str(tmp/'classes'),'.'],check=True)
Path('android/libs').mkdir(exist_ok=True)
classes=[f.relative_to(tmp/'classes').as_posix()[:-6].replace('/','.') for f in (tmp/'classes').rglob('*.class')]
dump=subprocess.check_output(['javap','-p','-classpath',str(tmp/'classes'),*classes],text=True)
expected=set()
for line in dump.splitlines():
    if ' class ' in line:
        cls=line.split(' class ')[1].split()[0].replace('.','_').replace('$','_00024')
    if ' native ' in line:
        expected.add(('Java_'+cls+'_'+line.split('(')[0].split()[-1].replace('_','_1')).encode())
assert len(expected)>10
with ZipFile(apk) as source, ZipFile('android/libs/libtailscale.aar','w') as out:
    out.writestr('AndroidManifest.xml','<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="go.libtailscale"><uses-sdk android:minSdkVersion="26"/></manifest>')
    out.write(tmp/'classes.jar','classes.jar')
    out.writestr('proguard.txt','-keep class go.** { *; }\n-keep class libtailscale.** { *; }\n')
    out.writestr('R.txt','')
    for name in source.namelist():
        if not name.endswith('/libgojni.so'):continue
        data=source.read(name)
        symbols=set(re.findall(rb'Java_(?:libtailscale|go)_[A-Za-z0-9_]+',data))
        if expected-symbols: raise RuntimeError(expected-symbols)
        print(len(expected),'JNI methods checked')
        out.writestr('jni/'+name[4:],data)
        print(name)
