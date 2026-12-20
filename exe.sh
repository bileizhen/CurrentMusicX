set -eu
if [ -n "${PYTHON:-}" ]; then
 PY="$PYTHON"
elif [ -x "toolsenv/bin/python" ]; then
 PY="toolsenv/bin/python"
elif [ -x "toolsenv/Scripts/python.exe" ]; then
 PY="toolsenv/Scripts/python.exe"
elif command -v python3 >/dev/null 2>&1; then
 PY="python3"
else
 PY="python"
fi
"$PY" - <<'PY'
from PIL import Image
Image.open('icon.png').convert('RGBA').save('CurrentMusic.ico',sizes=[(16,16),(24,24),(32,32),(48,48),(64,64),(128,128),(256,256)])
PY
"$PY" icon.py
"$PY" -m ziglang cc -target x86_64-windows-gnu -Os -s -municode -Wl,--subsystem,windows launcher.c launcher.res -luser32 -o CurrentMusic.exe
command -v file >/dev/null 2>&1 && file CurrentMusic.exe || true
"$PY" -m ziglang cc -target x86_64-windows-gnu -Os -s -shared dialogs.c -lshell32 -lole32 -luuid -o CurrentDialogs.dll
command -v file >/dev/null 2>&1 && file CurrentDialogs.dll || true
