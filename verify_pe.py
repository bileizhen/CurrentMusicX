from pathlib import Path
from zipfile import ZipFile
import pefile as p
def check(raw):
 pe=p.PE(data=raw,fast_load=True)
 assert pe.FILE_HEADER.Machine==0x8664
 pe.parse_data_directories(directories=[1])
 return {entry.dll.decode().lower() for entry in getattr(pe,'DIRECTORY_ENTRY_IMPORT',[])}
with ZipFile('jre.zip') as jre:
 names=set(Path(n).name.lower() for n in jre.namelist())
 required=check(Path('CurrentMusic.exe').read_bytes())
 for x in jre.namelist():
  if x.endswith('/javaw.exe'):required|=check(jre.read(x))
for jar in Path('deps/win').glob('*.jar'):
 with ZipFile(jar) as f:
  for n in f.namelist():
   if n.endswith('.dll'):
    names.add(Path(n).name.lower())
    required|=check(f.read(n))
print('Windows system imports:',sorted(required-names))
pe=p.PE('CurrentMusic.exe')
assert pe.OPTIONAL_HEADER.Subsystem==2
assert 14 in [e.id for e in pe.DIRECTORY_ENTRY_RESOURCE.entries]
print('GUI x64, embedded icon, Java and native DLL machine types OK')

picker=p.PE("CurrentDialogs.dll")
assert picker.FILE_HEADER.Machine==0x8664
assert any(e.name==b"choose_paths" for e in picker.DIRECTORY_ENTRY_EXPORT.symbols)
assert "ole32.dll" in check(Path("CurrentDialogs.dll").read_bytes())
print("Windows file dialog x64 DLL and exported entry point OK")
