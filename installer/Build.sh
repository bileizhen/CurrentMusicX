set -eu
out="$O/Windows-1.6.29"
bash hostbuild.sh
zip="payload.zip"
python3 - "$zip" <<'PY'
import zipfile,sys,hashlib
z=zipfile.ZipFile(sys.argv[1])
with open('files.txt','w') as f:
 for n in z.namelist():
  assert n.startswith('CurrentMusic/') and '..' not in n and ':' not in n and '\\' not in n
  f.write(hashlib.sha256(z.read(n)).hexdigest()+' '+n[13:]+'\n')
print(len(z.namelist()),sum(i.file_size for i in z.infolist()))
PY
compile(){
 tools/runtime/dotnet tools/tasks/netcore/bincore/csc.dll /nologo /nostdlib /deterministic /optimize+ /target:winexe /platform:x64 /codepage:65001 /win32manifest:app.manifest /win32icon:../CurrentMusic.ico /lib:tools/build/.NETFramework/v4.8 /r:mscorlib.dll,System.dll,System.Core.dll,System.IO.Compression.dll,System.Xaml.dll,System.Xml.dll,WindowsBase.dll,PresentationFramework.dll,PresentationCore.dll /resource:files.txt,files /resource:logo.png,logo /resource:Layout.xaml,layout Setup.cs "$@"
}
compile /define:REMOVE /out:Uninstall.exe
compile /out:Setup.exe /resource:Uninstall.exe,remove /resource:"$zip",payload
cp Setup.exe "$out/CurrentMusic-1.6.29-Windows-x64-Setup.exe"
(cd "$out";shasum -a 256 *.zip *.exe >SHA256SUMS)
