import subprocess as sp,json,hashlib,os
def get(url,file):
 sp.run(['curl','--retry','3','--connect-timeout','12','--max-time','420','-fsSL',url,'-o',file],check=True)
pkg=json.load(open('adopt.json'))[0]['binary']['package']
print(pkg['link'],flush=True)
get(pkg['link'],'jre.zip')
assert hashlib.sha256(open('jre.zip','rb').read()).hexdigest()==pkg['checksum']
print("JRE OK")
