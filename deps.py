import os,subprocess,hashlib,concurrent.futures,pathlib
jobs=[]
skip_mac=os.getenv('SKIP_MAC_DEPS')=='1'
for d in ["common","win","mac"]:pathlib.Path("deps",d).mkdir(parents=True,exist_ok=True)
def dep(group,artifact,version,folder='common',classifier=''):
 f=f'{artifact}-{version}{classifier}.jar'
 url='https://repo.maven.apache.org/maven2/'+group.replace('.','/')+'/'+artifact+'/'+version+'/'+f
 jobs.append((url,pathlib.Path('deps')/folder/f))
dep('org.bytedeco','javacv','1.5.12')
for art,v in [('javacpp','1.5.12'),('ffmpeg','7.1.1-1.5.12')]:
 dep('org.bytedeco',art,v)
 targets=[('win','windows-x86_64')] if skip_mac else [('win','windows-x86_64'),('mac','macosx-arm64')]
 for k,cl in targets:dep('org.bytedeco',art,v,k,'-'+cl)
for a in ['jna','jna-platform']:dep('net.java.dev.jna',a,'5.17.0')
dep('org.jetbrains.skiko','skiko-awt-runtime-windows-x64','0.9.37.4','win')
def fetch(pair):
 url,f=pair
 cmd=['curl','-sfSL','--retry','3','--max-time','300']
 if not f.exists():subprocess.run(cmd+[url,'-o',str(f)],check=True)
 assert subprocess.check_output(cmd+[url+'.sha1']).decode().strip()==hashlib.sha1(f.read_bytes()).hexdigest(),url
 print('OK',f,flush=True)
with concurrent.futures.ThreadPoolExecutor(8) as pool:list(pool.map(fetch,jobs))
