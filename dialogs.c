#define WINVER 0x0A00
#define _WIN32_WINNT 0x0A00
#define COBJMACROS
#define UNICODE
#include <windows.h>
#include <shobjidl.h>
#include <shlobj.h>
#include <wchar.h>

// Caller owns a UTF-16 buffer. Each result ends in NUL; one extra NUL ends the list.
static HRESULT copy_path(IShellItem *item, WCHAR **out, DWORD *remaining) {
    PWSTR path = NULL;
    HRESULT hr = IShellItem_GetDisplayName(item, SIGDN_FILESYSPATH, &path);
    if (FAILED(hr)) return hr;
    size_t n = wcslen(path) + 1;
    if (n >= *remaining) hr = HRESULT_FROM_WIN32(ERROR_INSUFFICIENT_BUFFER);
    else {
        memcpy(*out, path, n * sizeof(WCHAR));
        *out += n;
        **out = 0;
        *remaining -= (DWORD)n;
    }
    CoTaskMemFree(path);
    return hr;
}

enum { SINGLE, MULTIPLE, FOLDER, SAVE };
#define TRY(call) do { hr=(call); if (FAILED(hr)) goto done; } while(0)
__declspec(dllexport) HRESULT choose_paths(HWND owner, int kind, LPCWSTR title, LPCWSTR label,
        LPCWSTR pattern, LPCWSTR suggested, LPCWSTR extension, WCHAR *out, DWORD capacity) {
    if (!out || capacity < 2 || kind < SINGLE || kind > SAVE) return E_INVALIDARG;
    *out=0;
    HRESULT hr=CoInitializeEx(NULL,COINIT_APARTMENTTHREADED|COINIT_DISABLE_OLE1DDE);
    if (FAILED(hr)) return hr;
    IFileDialog *dialog=NULL;
    IFileOpenDialog *multi=NULL;
    IShellItemArray *items=NULL;
    IShellItem *item=NULL;
    FILEOPENDIALOGOPTIONS opts;
    WCHAR combined[512];
    COMDLG_FILTERSPEC filters[3]={{label,pattern},{L"音频文件",pattern},{L"ZIP 压缩包",L"*.zip"}};
    if (kind==MULTIPLE) {
        int n=swprintf(combined,512,L"%ls;*.zip",pattern);
        if(n<0 || n>=512){hr=E_INVALIDARG;goto done;}
        filters[0].pszSpec=combined;
    }
    TRY(CoCreateInstance(kind==SAVE ? &CLSID_FileSaveDialog : &CLSID_FileOpenDialog,
                         NULL,CLSCTX_INPROC_SERVER,&IID_IFileDialog,(void**)&dialog));
    TRY(IFileDialog_GetOptions(dialog,&opts));
    opts |= FOS_FORCEFILESYSTEM|FOS_PATHMUSTEXIST|FOS_NOCHANGEDIR;
    if (kind==FOLDER) opts |= FOS_PICKFOLDERS;
    else {
        TRY(IFileDialog_SetFileTypes(dialog,kind==MULTIPLE ? 3 : 1,filters));
        if (kind==SAVE) {
            opts |= FOS_OVERWRITEPROMPT|FOS_STRICTFILETYPES;
            TRY(IFileDialog_SetFileName(dialog,suggested));
            TRY(IFileDialog_SetDefaultExtension(dialog,extension));
        } else opts |= FOS_FILEMUSTEXIST;
    }
    if (kind==MULTIPLE || kind==FOLDER) {
        IShellItem *music=NULL;
        if (SUCCEEDED(SHGetKnownFolderItem(&FOLDERID_Music,KF_FLAG_DEFAULT,NULL,&IID_IShellItem,(void**)&music))) {
            IFileDialog_SetDefaultFolder(dialog,music);
            IShellItem_Release(music);
        }
    }
    if (kind==MULTIPLE) opts |= FOS_ALLOWMULTISELECT;
    TRY(IFileDialog_SetOptions(dialog,opts));
    TRY(IFileDialog_SetTitle(dialog,title));
    TRY(IFileDialog_Show(dialog,owner));
    if (kind==MULTIPLE) {
        DWORD count=0;
        TRY(IFileDialog_QueryInterface(dialog,&IID_IFileOpenDialog,(void**)&multi));
        TRY(IFileOpenDialog_GetResults(multi,&items));
        TRY(IShellItemArray_GetCount(items,&count));
        for (DWORD i=0;i<count;i++) {
            TRY(IShellItemArray_GetItemAt(items,i,&item));
            TRY(copy_path(item,&out,&capacity));
            IShellItem_Release(item);item=NULL;
        }
    } else {
        TRY(IFileDialog_GetResult(dialog,&item));
        TRY(copy_path(item,&out,&capacity));
    }
done:
    if (item) IShellItem_Release(item);
    if (items) IShellItemArray_Release(items);
    if (multi) IFileOpenDialog_Release(multi);
    if (dialog) IFileDialog_Release(dialog);
    CoUninitialize();
    return hr==HRESULT_FROM_WIN32(ERROR_CANCELLED) ? S_FALSE : hr;
}
#include "wasapi.inc"
