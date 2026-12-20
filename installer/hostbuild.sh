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
"$PY" - <<'PY'
from pathlib import Path
import struct
manifest=Path('app.manifest').read_text(encoding='utf-8').replace('CurrentMusic.Setup','CurrentMusic.Host').replace('<dpiAware','<activeCodePage xmlns="http://schemas.microsoft.com/SMI/2019/WindowsSettings">UTF-8</activeCodePage><dpiAware',1).encode('utf-8')
assert manifest.count(b'<activeCodePage ')==1
Path('host.res').write_bytes(Path('../launcher.res').read_bytes()+struct.pack('<IIHHHHIHHII',len(manifest),32,65535,24,65535,1,0,0x1030,1033,0,0)+manifest+bytes(-len(manifest)%4))
s=Path('../launcher.c').read_text(encoding='utf-8').replace('javaw.exe','CurrentMusicHost.exe')
s=s[:s.index(' swprintf(command')]+r''' swprintf(command,32768,L"\"%ls\"",executable);
'''+s[s.index(' STARTUPINFOW'):]
Path('Start.c').write_text(s,encoding='utf-8',newline='\n')
PY
"$PY" -m ziglang cc -target x86_64-windows-gnu -Os -s -municode -Wl,--subsystem,windows Host.c host.res -o CurrentMusicHost.exe
"$PY" -m ziglang cc -target x86_64-windows-gnu -Os -s -municode -Wl,--subsystem,windows Start.c ../launcher.res -luser32 -o CurrentMusic.exe
"$PY" - <<'PY'
import zipfile,os
from pathlib import Path
base=Path(os.environ['O'])/'Windows-1.6.31'
with zipfile.ZipFile(base/'CurrentMusic-1.6.31-Windows-x64.zip') as a,zipfile.ZipFile('payload.zip','w',zipfile.ZIP_DEFLATED,compresslevel=3) as b:
 for n in a.namelist():
  if n=='CurrentMusic/CurrentMusic.exe':b.write('CurrentMusic.exe',n)
  elif n.endswith('/Check-Windows.cmd'):b.writestr(n,b'@echo off\r\npushd "%~dp0"\r\nstart /wait "" "runtime\\bin\\CurrentMusicHost.exe" --check\r\nif errorlevel 1 (echo Check failed) else (echo OK)\r\npopd\r\npause\r\n')
  elif n.endswith('/Software-Rendering.cmd'):b.writestr(n,b'@echo off\r\nsetlocal\r\npushd "%~dp0"\r\nset "JAVA_TOOL_OPTIONS=-Dskiko.renderApi=SOFTWARE"\r\n"CurrentMusic.exe"\r\npopd\r\n')
  else:b.writestr(n,a.read(n))
 b.write('CurrentMusicHost.exe','CurrentMusic/runtime/bin/CurrentMusicHost.exe')
PY
