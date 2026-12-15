"""Build an aligned unsigned APK with Android SDK 35 and JDK 17. No signing keys are generated."""
import os,sys,tempfile,zipfile,subprocess
from pathlib import Path as P
def run(*args):
 subprocess.run(list(map(str,args)),check=True)
sdk=P(os.environ['ANDROID_HOME'])
tools=sdk/'build-tools/35.0.0'
android=sdk/'platforms/android-35/android.jar'
java=P(os.environ['JAVA_HOME'])/'bin'
main=P('app/src/main')
local=P('app/asr-libs').is_dir()
arm='--arm' in sys.argv
name=('BiliRec-LocalPlayer-2.3.4' if local else 'Bilirec-Player-1.1')+('-ARM' if arm else '')+'-unsigned.apk'
out=P('release');out.mkdir(exist_ok=True)
with tempfile.TemporaryDirectory() as tmp:
 t=P(tmp)
 for folder in ['classes','dex','r']: (t/folder).mkdir()
 apk=t/'base.apk'
 run(tools/'aapt2','compile','--dir',main/'res','-o',t/'flat.zip')
 run(tools/'aapt2','link','-I',android,'--manifest',main/'AndroidManifest.xml','--java',t/'r','--custom-package','io.github.bilirec.localplayer',t/'flat.zip','-o',apk)
 deps=[]
 if local:
  libs=P('app/asr-libs')
  aar=zipfile.ZipFile(next(libs.glob('*.aar')))
  aar.extract('classes.jar',t)
  deps=[t/'classes.jar',*libs.glob('*.jar')]
 sources=[*(main/'java').rglob('*.java'),*(t/'r').rglob('*.java')]
 run(java/'javac','--release','8','-encoding','UTF-8','-classpath',os.pathsep.join(map(str,[android,*deps])),'-d',t/'classes',*sources)
 run(java/'jar','cf',t/'app.jar','-C',t/'classes','.')
 run(java/'java','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--release','--min-api','24','--lib',android,'--output',t/'dex',t/'app.jar',*deps)
 with zipfile.ZipFile(apk,'a',zipfile.ZIP_DEFLATED) as z:
  for f in sorted((main/'assets').rglob('*')):
   if f.is_file():
    path=f.relative_to(main).as_posix()
    z.write(f,path,zipfile.ZIP_STORED if path.startswith('assets/asr-models/') else zipfile.ZIP_DEFLATED)
  for f in (t/'dex').glob('*.dex'): z.write(f,f.name)
  for abi in (['armeabi-v7a','arm64-v8a'] if arm else ['armeabi-v7a','arm64-v8a','x86','x86_64']):
   folder='lib/'+abi+'/'
   for f in (P('app/software-libs')/abi).glob('*.so'): z.write(f,folder+f.name)
   if local:
    for lib in ['libsherpa-onnx-jni.so']+(['libonnxruntime.so'] if abi=='x86' else []):
     z.writestr(folder+lib,aar.read('jni/'+abi+'/'+lib))
 run(tools/'zipalign','-f','4',apk,out/name)
 run(tools/'zipalign','-c','4',out/name)
 print(out/name)
