set -eu
toolsenv/bin/python - <<'PY'
from PIL import Image
Image.open('icon.png').convert('RGBA').save('CurrentMusic.ico',sizes=[(16,16),(24,24),(32,32),(48,48),(64,64),(128,128),(256,256)])
PY
python3 icon.py
toolsenv/bin/python -m ziglang cc -target x86_64-windows-gnu -Os -s -municode -Wl,--subsystem,windows launcher.c launcher.res -luser32 -o CurrentMusic.exe
file CurrentMusic.exe
toolsenv/bin/python -m ziglang cc -target x86_64-windows-gnu -Os -s -shared dialogs.c -lshell32 -lole32 -luuid -o CurrentDialogs.dll
file CurrentDialogs.dll
