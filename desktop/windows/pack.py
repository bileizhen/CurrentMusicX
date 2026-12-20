import os,json,hashlib,zipfile,shutil
from pathlib import Path
base=Path(os.getenv('O','outputs'))/'Windows-1.6.31'
base.mkdir(parents=True,exist_ok=True)
root=base/'CurrentMusic'
assert not root.exists()
root.mkdir()
def copy(src,rel):
 target=root/rel
 target.parent.mkdir(parents=True,exist_ok=True)
 shutil.copy2(src,target)
def cmd(name,txt):
 (root/name).write_bytes(txt.replace('\n','\r\n').encode('ascii'))
copy('CurrentMusic.exe','CurrentMusic.exe')
copy('README-Windows.txt','README-Windows.txt')
copy('build/WindowsSmoke.class','checks/WindowsSmoke.class')
for f in Path('build/dist').iterdir():
 assert not ('macos' in f.name or 'checks.jar' in f.name or f.suffix in {'.m4a','.lrc','.dylib'})
 copy(f,'app/'+f.name)
assert hashlib.sha256(Path('jre.zip').read_bytes()).hexdigest()==json.load(open('adopt.json'))[0]['binary']['package']['checksum']
with zipfile.ZipFile('jre.zip') as z:
 for f in z.namelist():
  if f.endswith(('/','.jsa','.lib','.pdb')):continue
  rel=f.split('/',1)[1]
  target=(root/'runtime'/rel)
  assert target.resolve().is_relative_to((root/'runtime').resolve())
  target.parent.mkdir(parents=True,exist_ok=True)
  with z.open(f) as src,target.open('wb') as dst:shutil.copyfileobj(src,dst)
cmd('Check-Windows.cmd',r'''@echo off
setlocal
pushd "%~dp0"
"runtime\bin\java.exe" -cp "checks;app\*" WindowsSmoke
if errorlevel 1 echo A system component failed. Please capture the error shown above.
popd
pause
''')
cmd('Software-Rendering.cmd',r'''@echo off
setlocal
pushd "%~dp0"
"runtime\bin\java.exe" -Xmx768m -Dcmx.home=app -Dfile.encoding=UTF-8 -Dskiko.renderApi=SOFTWARE -cp "app\*" MainKt
if errorlevel 1 pause
popd
''')
for f in ['app/CurrentDialogs.dll','app/icon.png','app/CurrentMusicWindows.jar','runtime/bin/javaw.exe','runtime/bin/server/jvm.dll','runtime/lib/modules','app/WINDOWS-NOTICES.txt']:
 assert (root/f).is_file(),f
with zipfile.ZipFile(root/'app/CurrentMusicWindows.jar') as j:
 assert all(n+'.class' in j.namelist() for n in ['MainKt','Audio','WindowsVideo','LocalSessions'])
 assert 'TestKt.class' not in j.namelist()
out=base/'CurrentMusic-1.6.31-Windows-x64.zip'
with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED,compresslevel=7) as pkg:
 for f in sorted(root.rglob('*')):
  if f.is_file():pkg.write(f,f.relative_to(base))
with zipfile.ZipFile(out) as z:assert z.testzip()==None
print('Portable ZIP OK',out.stat().st_size)
