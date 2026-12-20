import struct
from pathlib import Path
def resource(typ,ident,body):
 return struct.pack('<IIHHHHIHHII',len(body),32,65535,typ,65535,ident,0,0x1030 if typ else 0,1033 if typ else 0,0,0)+body+bytes(-len(body)%4)
ico=Path('CurrentMusic.ico').read_bytes()
out=resource(0,0,b'')
group=ico[:6]
for idx in range(struct.unpack_from('<H',ico,4)[0]):
 offset=6+16*idx
 size,start=struct.unpack_from('<II',ico,offset+8)
 group+=ico[offset:offset+12]+struct.pack('<H',idx+1)
 out+=resource(3,idx+1,ico[start:start+size])
out+=resource(14,1,group)
Path('launcher.res').write_bytes(out)
