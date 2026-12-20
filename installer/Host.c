#define UNICODE
#include <windows.h>
#include <wchar.h>
#include <locale.h>
typedef int (*Launch)(int,char**,int,const char**,int,const char**,const char*,const char*,const char*,const char*,unsigned char,unsigned char,unsigned char,int);
int WINAPI wWinMain(HINSTANCE instance,HINSTANCE prev,LPWSTR args,int show){
 wchar_t path[1024];
 DWORD n=GetModuleFileNameW(NULL,path,1024);
 if(!n||n>=1000)return 10;
 wchar_t *sep=wcsrchr(path,L'\\');
 if(!sep)return 11;
 wcscpy(sep+1,L"jli.dll");
 if(GetACP()==CP_UTF8)setlocale(LC_ALL,".UTF8");
 HMODULE mod=LoadLibraryExW(path,NULL,LOAD_WITH_ALTERED_SEARCH_PATH);
 if(!mod)return 12;
 Launch run=(Launch)GetProcAddress(mod,"JLI_Launch");
 void (*init)(unsigned char,unsigned char)=(void*)GetProcAddress(mod,"JLI_InitArgProcessing");
 if(!init||!run)return 13;
 init(0,0);
 int check=wcscmp(args,L"--check")==0;
 char *argv[]={"CurrentMusicHost.exe","-Xmx768m","-Dfile.encoding=UTF-8","-Dcmx.home=app","-Djava.net.useSystemProxies=true","-cp",check?"checks;app\\*":"app\\*",check?"WindowsSmoke":"MainKt",NULL};
 return run(8,argv,0,NULL,0,NULL,"21.0.13.1","21","java","openjdk",0,1,1,0);
}
