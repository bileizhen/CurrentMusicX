set -eu
if [ -n "${PYTHON:-}" ]; then
 PY="$PYTHON"
elif [ -x "../toolsenv/bin/python" ]; then
 PY="../toolsenv/bin/python"
elif [ -x "../toolsenv/Scripts/python.exe" ]; then
 PY="../toolsenv/Scripts/python.exe"
elif command -v python3 >/dev/null 2>&1; then
 PY="python3"
else
 PY="python"
fi
out="$O/Windows-1.6.31"
PYTHON="$PY" bash hostbuild.sh
zip="payload.zip"
"$PY" - "$zip" <<'PY'
import zipfile,sys,hashlib
z=zipfile.ZipFile(sys.argv[1])
with open('files.txt','w',encoding='utf-8',newline='\n') as f:
 for n in z.namelist():
  assert n.startswith('CurrentMusic/') and '..' not in n and ':' not in n and '\\' not in n
  f.write(hashlib.sha256(z.read(n)).hexdigest()+' '+n[13:]+'\n')
print(len(z.namelist()),sum(i.file_size for i in z.infolist()))
PY
compile(){
 if [ -x "tools/runtime/dotnet" ]; then
  tools/runtime/dotnet tools/tasks/netcore/bincore/csc.dll /nologo /nostdlib /deterministic /optimize+ /target:winexe /platform:x64 /codepage:65001 /win32manifest:app.manifest /win32icon:../CurrentMusic.ico /lib:tools/build/.NETFramework/v4.8 /r:mscorlib.dll,System.dll,System.Core.dll,System.IO.Compression.dll,System.Xaml.dll,System.Xml.dll,WindowsBase.dll,PresentationFramework.dll,PresentationCore.dll /resource:files.txt,files /resource:logo.png,logo /resource:Layout.xaml,layout Setup.cs "$@"
 else
  MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*' "$PY" - "$@" <<'PY'
import os, subprocess, sys
from pathlib import Path

csc = os.environ.get('CSC_EXE')
if not csc:
 vswhere = Path(os.environ.get('ProgramFiles(x86)', r'C:\Program Files (x86)')) / 'Microsoft Visual Studio' / 'Installer' / 'vswhere.exe'
 if vswhere.is_file():
  found = subprocess.check_output(
   [str(vswhere), '-latest', '-products', '*', '-requires', 'Microsoft.Component.MSBuild', '-find', r'MSBuild\**\Bin\Roslyn\csc.exe'],
   text=True,
  ).strip().splitlines()
  if found:
   csc = found[0].strip()
if not csc or not Path(csc).is_file():
 raise SystemExit('Roslyn csc.exe not found; provide installer/tools or install Visual Studio Build Tools')

ref_dir = os.environ.get('NET48_REF_DIR') or str(
 Path(os.environ.get('ProgramFiles(x86)', r'C:\Program Files (x86)')) / 'Reference Assemblies' / 'Microsoft' / 'Framework' / '.NETFramework' / 'v4.8'
)
if not (Path(ref_dir) / 'mscorlib.dll').is_file():
 raise SystemExit(f'.NET Framework 4.8 reference assemblies not found at {ref_dir}')

cmd = [
 csc,
 '/nologo', '/nostdlib', '/deterministic', '/optimize+',
 '/target:winexe', '/platform:x64', '/codepage:65001',
 '/win32manifest:app.manifest', '/win32icon:../CurrentMusic.ico',
 f'/lib:{ref_dir}',
 '/r:mscorlib.dll,System.dll,System.Core.dll,System.IO.Compression.dll,System.Xaml.dll,System.Xml.dll,WindowsBase.dll,PresentationFramework.dll,PresentationCore.dll',
 '/resource:files.txt,files', '/resource:logo.png,logo', '/resource:Layout.xaml,layout',
 'Setup.cs',
 *sys.argv[1:],
]
subprocess.run(cmd, check=True)
PY
 fi
}
compile /define:REMOVE /out:Uninstall.exe
compile /out:Setup.exe /resource:Uninstall.exe,remove /resource:"$zip",payload
cp Setup.exe "$out/CurrentMusic-1.6.31-Windows-x64-Setup.exe"
"$PY" - "$out" <<'PY'
import hashlib, sys
from pathlib import Path
out_dir = Path(sys.argv[1])
targets = sorted(p for p in out_dir.iterdir() if p.is_file() and p.suffix.lower() in {'.zip', '.exe'})
lines = [f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n" for p in targets]
(out_dir / 'SHA256SUMS').write_text(''.join(lines), encoding='utf-8', newline='\n')
PY
