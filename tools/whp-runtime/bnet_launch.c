/* Scoped native launcher adapted from this repository's official.c.
 * Only starts the local official installer/client. No Agent/game registration or authentication changes. */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <tlhelp32.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>
#include <stdint.h>
#define LOGFILE L"C:\\whp-bnet-census.log"
#define INSTALLER L"C:\\whp-bnet-setup.exe"

static void note(const char *s, unsigned long a, unsigned long b) {
    FILE *f = _wfopen(LOGFILE, L"a");
    if (f) { fprintf(f, "%s %lu %lu\n", s, a, b); fclose(f); }
}
static int file_exists(const wchar_t *p) {
    DWORD attr = GetFileAttributesW(p);
    return attr != INVALID_FILE_ATTRIBUTES && !(attr & FILE_ATTRIBUTE_DIRECTORY);
}
static const wchar_t *bnet_path(void) {
    static const wchar_t *paths[] = {
        L"C:\\Program Files (x86)\\Battle.net\\Battle.net.exe",
        L"C:\\Program Files\\Battle.net\\Battle.net.exe"
    };
    for (unsigned i=0;i<sizeof(paths)/sizeof(paths[0]);++i)
        if (file_exists(paths[i])) return paths[i];
    return NULL;
}
static HANDLE launch(const wchar_t *exe,const wchar_t *args) {
    wchar_t cmd[2048],cwd[MAX_PATH];
    if (swprintf(cmd,2048,L"\"%ls\" %ls",exe,args?args:L"")<0) return NULL;
    wcsncpy(cwd,exe,MAX_PATH-1); cwd[MAX_PATH-1]=0;
    wchar_t *slash=wcsrchr(cwd,L'\\'); if(slash) *slash=0;
    STARTUPINFOW si={0}; si.cb=sizeof(si); PROCESS_INFORMATION pi={0};
    /* Batch setup/probe commands do not need a visible console. */
    const wchar_t *name=wcsrchr(exe,L'\\'); name=name?name+1:exe;
    DWORD flags=!_wcsicmp(name,L"cmd.exe")?CREATE_NO_WINDOW:0;
    if (!CreateProcessW(exe,cmd,NULL,NULL,FALSE,flags,NULL,cwd,&si,&pi)) {
        note("CreateProcess error",GetLastError(),0); return NULL;
    }
    CloseHandle(pi.hThread); return pi.hProcess;
}
static int configure_client_graphics(void) {
    FILE *f=_wfopen(L"C:\\whp-bnet-graphics.txt",L"r");
    if(!f) { note("client graphics setting missing",0,0); return 0; }
    int ch=fgetc(f); fclose(f);
    if(ch!='Y' && ch!='N') return 0;
    HKEY key=NULL;
    LONG rc=RegCreateKeyExW(HKEY_CURRENT_USER,L"Software\\Wine\\AppDefaults\\Battle.net.exe\\X11 Driver",
        0,NULL,0,KEY_QUERY_VALUE|KEY_SET_VALUE,NULL,&key,NULL);
    if(rc!=ERROR_SUCCESS) { note("client graphics registry open error",rc,0); return 0; }
    wchar_t previous[16]={0}, actual[16]={0}, val[2]={(wchar_t)ch,0};
    DWORD n=sizeof(previous),type=0;
    LONG before=RegQueryValueExW(key,L"ClientSideGraphics",NULL,&type,(BYTE*)previous,&n);
    note("client graphics previous Y / N",before==ERROR_SUCCESS && (previous[0]=='Y'||previous[0]=='y'),
        before==ERROR_SUCCESS && (previous[0]=='N'||previous[0]=='n'));
    rc=RegSetValueExW(key,L"ClientSideGraphics",0,REG_SZ,(const BYTE*)val,sizeof(val));
    n=sizeof(actual); type=0;
    LONG read=RegQueryValueExW(key,L"ClientSideGraphics",NULL,&type,(BYTE*)actual,&n);
    RegCloseKey(key);
    note("client graphics requested / readback ASCII",ch,read==ERROR_SUCCESS && type==REG_SZ?actual[0]:0);
    return rc==ERROR_SUCCESS && read==ERROR_SUCCESS && type==REG_SZ && actual[0]==ch;
}

/* Bounded, observational CEF census. Only fixed numeric role IDs are exported:
 * 0 unknown/unavailable, 1 browser/root, 2 renderer, 3 gpu, 4 utility, 5 other.
 * Never export raw process command lines, URLs, window titles or account data. */
typedef LONG (WINAPI *query_process_fn)(HANDLE,ULONG,PVOID,ULONG,PULONG);
typedef struct { USHORT Length, MaximumLength; PWSTR Buffer; } query_unicode;
static unsigned cef_role(HANDLE proc) {
    query_process_fn query=(query_process_fn)GetProcAddress(GetModuleHandleW(L"ntdll.dll"),"NtQueryInformationProcess");
    if(!query || !proc) return 0;
    ULONG need=0;
    query(proc,60,NULL,0,&need);
    if(need<sizeof(query_unicode) || need>65536) return 0;
    unsigned char *buf=calloc(1,(size_t)need+sizeof(wchar_t));
    if(!buf) return 0;
    unsigned role=0;
    ULONG allocated=need;
    if(query(proc,60,buf,allocated,&need)>=0 && need<=allocated) {
        query_unicode *u=(query_unicode*)buf;
        uintptr_t ptr=(uintptr_t)u->Buffer, start=(uintptr_t)buf;
        if(ptr>=start && ptr-start<=need && u->Length%sizeof(wchar_t)==0 &&
            u->Length<=need-(ptr-start)) {
            size_t len=u->Length/sizeof(wchar_t);
            wchar_t *cmd=calloc(len+1,sizeof(wchar_t));
            if(cmd) {
                memcpy(cmd,u->Buffer,u->Length);
                if(wcsstr(cmd,L"--type=renderer")) role=2;
                else if(wcsstr(cmd,L"--type=gpu-process")) role=3;
                else if(wcsstr(cmd,L"--type=utility")) role=4;
                else if(wcsstr(cmd,L"--type=")) role=5;
                else role=1;
                SecureZeroMemory(cmd,(len+1)*sizeof(wchar_t)); free(cmd);
            }
        }
    }
    free(buf); return role;
}
typedef struct { DWORD pid; HANDLE handle; unsigned role; int ended; } observed_process;
static observed_process observed[48];
static unsigned observed_count=0;
typedef struct { DWORD pid; unsigned visible; } window_count;
static BOOL CALLBACK count_windows(HWND hwnd,LPARAM param) {
    window_count *w=(window_count*)param;
    DWORD pid=0; GetWindowThreadProcessId(hwnd,&pid);
    if(pid==w->pid && IsWindowVisible(hwnd)) ++w->visible;
    return TRUE;
}
static void census(unsigned tick) {
    for(unsigned i=0;i<observed_count;++i) {
        observed_process *o=&observed[i];
        if(!o->ended && o->handle && WaitForSingleObject(o->handle,0)==WAIT_OBJECT_0) {
            DWORD code=0xffffffff; GetExitCodeProcess(o->handle,&code);
            note("CEF observed PID / exit code",o->pid,code);
            CloseHandle(o->handle); o->handle=NULL; o->ended=1;
        }
    }
    HANDLE snap=CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS,0);
    if(snap!=INVALID_HANDLE_VALUE) {
        PROCESSENTRY32W p={0}; p.dwSize=sizeof(p);
        if(Process32FirstW(snap,&p)) do {
            if(_wcsicmp(p.szExeFile,L"Battle.net.exe")!=0) continue;
            unsigned i;
            for(i=0;i<observed_count;++i) if(observed[i].pid==p.th32ProcessID && !observed[i].ended) break;
            if(i<observed_count || observed_count>=48) continue;
            HANDLE proc=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION|SYNCHRONIZE,FALSE,p.th32ProcessID);
            observed_process *o=&observed[observed_count++];
            o->pid=p.th32ProcessID; o->handle=proc; o->role=cef_role(proc);
            note("CEF observed PID / parent PID",o->pid,p.th32ParentProcessID);
            note("CEF observed PID / role",o->pid,o->role);
        } while(Process32NextW(snap,&p));
        CloseHandle(snap);
    }
    if(tick%10==0) for(unsigned i=0;i<observed_count;++i) {
        observed_process *o=&observed[i];
        if(o->ended) continue;
        window_count w={o->pid,0};
        EnumWindows(count_windows,(LPARAM)&w);
        note("CEF PID / visible top-level windows",w.pid,w.visible);
    }
}
static void close_census(void) {
    for(unsigned i=0;i<observed_count;++i) if(observed[i].handle) {
        CloseHandle(observed[i].handle); observed[i].handle=NULL;
    }
}

int WINAPI wWinMain(HINSTANCE instance,HINSTANCE previous,LPWSTR args,int show) {
    (void)instance; (void)previous; (void)args; (void)show;
    note("launcher begin",0,0);
    if(!configure_client_graphics()) { note("graphics configuration failed",0,0); return 1; }
    FILE *f=_wfopen(L"C:\\whp-bnet-flags.txt",L"r");
    if(!f) { note("flags missing",0,0); return 2; }
    char raw[512]={0}; int ok=fgets(raw,sizeof(raw),f)!=NULL; fclose(f);
    if(!ok) return 2;
    raw[strcspn(raw,"\r\n")]=0;
    /* Only the fixed profiles generated by the Android launcher are accepted. */
    const char *allowed[]={
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --disable-direct-composition",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --in-process-gpu",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt"
    };
    ok=0; for(unsigned i=0;i<sizeof(allowed)/sizeof(allowed[0]);++i) if(!strcmp(raw,allowed[i])) ok=1;
    if(!ok) { note("flags rejected",0,0); return 2; }
    wchar_t wide[512]={0};
    if(!MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,raw,-1,wide,512)) return 2;
    const wchar_t *exe=bnet_path();
    if(!exe) exe=INSTALLER;
    note("launch installed client",_wcsicmp(exe,INSTALLER)!=0,0);
    if(!file_exists(exe)) { note("executable missing",0,0); return 3; }
    HANDLE process=launch(exe,wide);
    if(!process) return 4;
    note("client launch PID",GetProcessId(process),0);
    int exited=0;
    for(unsigned i=0;i<90;++i) {
        if(!exited && WaitForSingleObject(process,0)==WAIT_OBJECT_0) {
            DWORD code=0xffffffff; GetExitCodeProcess(process,&code);
            note("initial process exit",GetProcessId(process),code);
            exited=1;
        }
        census(i);
        Sleep(1000);
    }
    close_census(); CloseHandle(process); note("census complete",0,0);
    return 0;
}
