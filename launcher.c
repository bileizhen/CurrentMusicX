#define UNICODE
#define _UNICODE
#include <windows.h>
#include <wchar.h>
static wchar_t dir[32768], executable[32768], command[32768];
int WINAPI wWinMain(HINSTANCE app,HINSTANCE previous,LPWSTR args,int show){
 DWORD n=GetModuleFileNameW(NULL,dir,32768);
 if(!n||n>32000)return 1;
 wchar_t *slash=wcsrchr(dir,L'\\');
 if(!slash)return 1;
 *slash=0;
 swprintf(executable,32768,L"%ls\\runtime\\bin\\javaw.exe",dir);
 swprintf(command,32768,L"\"%ls\" -Xmx768m -Dfile.encoding=UTF-8 -Dcmx.home=app -Djava.net.useSystemProxies=true -cp \"app\\*\" MainKt",executable);
 STARTUPINFOW startup={0};
 startup.cb=sizeof(startup);
 PROCESS_INFORMATION proc={0};
 if(!CreateProcessW(executable,command,NULL,NULL,FALSE,0,NULL,dir,&startup,&proc)){
  MessageBoxW(NULL,L"Please extract the entire CurrentMusic folder before running CurrentMusic.exe.",L"CurrentMusic",MB_OK|MB_ICONERROR);
  return 1;
 }
 CloseHandle(proc.hThread);
 WaitForSingleObject(proc.hProcess,INFINITE);
 DWORD code=0;
 GetExitCodeProcess(proc.hProcess,&code);
 CloseHandle(proc.hProcess);
 if(code)MessageBoxW(NULL,L"CurrentMusic stopped unexpectedly. Please check that the app and runtime folders are intact.",L"CurrentMusic",MB_OK|MB_ICONERROR);
 return (int)code;
}
