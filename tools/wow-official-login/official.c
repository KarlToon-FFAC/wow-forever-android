/* Native ARM64 launcher for the official CN Battle.net UI.
 * Local Agent registration only. No game auth, tokens or executables modified.
 * Protocol: https://us.forums.blizzard.com/en/wow/t/2395842
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <tlhelp32.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>
#include <ctype.h>
#include <stdint.h>
#include <shellapi.h>

#define LOGFILE L"C:\\wow-official\\official.log"
#define AGENT_DIR L"C:\\ProgramData\\Battle.net\\Agent"
#define INSTALLER L"C:\\wow-official\\Battle.net-Setup-CN.exe"

static void note(const char *s, unsigned long a, unsigned long b) {
    FILE *f = _wfopen(LOGFILE, L"a");
    if (f) { fprintf(f, "%s %lu %lu\n", s, a, b); fclose(f); }
}
static int file_exists(const wchar_t *p) {
    DWORD attr = GetFileAttributesW(p);
    return attr != INVALID_FILE_ATTRIBUTES && !(attr & FILE_ATTRIBUTE_DIRECTORY);
}
static int dir_exists(const wchar_t *p) {
    DWORD attr = GetFileAttributesW(p);
    return attr != INVALID_FILE_ATTRIBUTES && (attr & FILE_ATTRIBUTE_DIRECTORY);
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
static int process_exists(const wchar_t *name) {
    HANDLE snap=CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS,0);
    if (snap==INVALID_HANDLE_VALUE) return 0;
    PROCESSENTRY32W p={0}; p.dwSize=sizeof(p);
    int found=0;
    if (Process32FirstW(snap,&p)) do {
        if (_wcsicmp(p.szExeFile,name)==0) { found=1; break; }
    } while(Process32NextW(snap,&p));
    CloseHandle(snap); return found;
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
static int agent_path(wchar_t *path,size_t cap) {
    WIN32_FIND_DATAW data;
    HANDLE h=FindFirstFileW(AGENT_DIR L"\\Agent.*",&data);
    unsigned long best=0;
    if(h!=INVALID_HANDLE_VALUE) {
        do {
            if(!(data.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY)) continue;
            wchar_t *end=NULL; unsigned long version=wcstoul(data.cFileName+6,&end,10);
            if(!end || *end || version<=best) continue;
            wchar_t candidate[MAX_PATH];
            if(swprintf(candidate,MAX_PATH,L"%ls\\%ls\\Agent.exe",AGENT_DIR,data.cFileName)<0) continue;
            if(file_exists(candidate)) { best=version; wcsncpy(path,candidate,cap-1); path[cap-1]=0; }
        }while(FindNextFileW(h,&data));
        FindClose(h);
    }
    if(best) return 1;
    if(file_exists(AGENT_DIR L"\\Agent.exe")) {
        wcsncpy(path,AGENT_DIR L"\\Agent.exe",cap-1); path[cap-1]=0; return 1;
    }
    return 0;
}
/* AgentPipe is the actual upstream WHP implementation. Android owns HTTP and product.db validation. */
static int register_game(void) {
    if(process_exists(L"Battle.net.exe")) return 0;
    FILE *f=_wfopen(L"C:\\wow-official\\agent-session.txt",L"r");
    if(!f) { note("agent session missing",0,0); return 0; }
    unsigned port=0; char secret[65]={0};
    int parsed=fscanf(f,"%u %64s",&port,secret); fclose(f);
    if(parsed!=2 || port<47000 || port>=47900 || strlen(secret)!=64) return 0;
    for(int n=0;n<64;++n) if(!isxdigit((unsigned char)secret[n])) return 0;
    wchar_t agent[MAX_PATH];
    HANDLE own=NULL;
    if(!process_exists(L"Agent.exe")) {
        if(!agent_path(agent,MAX_PATH)) { note("Agent executable missing",0,0); return 0; }
        own=launch(agent,L"--internalclienttools");
        if(!own) return 0;
    }
    wchar_t args[180]; swprintf(args,180,L"%u %hs 240",port,secret);
    HANDLE pipe=launch(L"C:\\wow-official\\agentpipe-arm64.exe",args);
    SecureZeroMemory(args,sizeof(args));
    if(!pipe) { if(own) CloseHandle(own); return 0; }
    wchar_t result[MAX_PATH],ready[MAX_PATH];
    swprintf(result,MAX_PATH,L"C:\\wow-official\\agent-%hs.result",secret);
    swprintf(ready,MAX_PATH,L"C:\\wow-official\\agent-%hs.ready",secret);
    int named=dir_exists(L"C:\\wow-official\\existing-game\\Data") &&
        file_exists(L"C:\\wow-official\\existing-game\\.build.info") &&
        file_exists(L"C:\\wow-official\\existing-game\\_forever_\\Wow-ARM64.exe");
    note("named C game path visible",named,0);
    note("named C product metadata",file_exists(L"C:\\wow-official\\existing-game\\.product.db"),
        file_exists(L"C:\\wow-official\\existing-game\\_forever_\\Wow.exe"));
    f=_wfopen(ready,L"w"); if(f) { fputs(named?"named\n":"root\n",f); fclose(f); }
    int ok=0;
    for(int n=0;n<180;++n) {
        f=_wfopen(result,L"r");
        if(f) {
            char value[16]={0}; if(fgets(value,sizeof(value),f)) ok=!strcmp(value,"OK\n")||!strcmp(value,"OK");
            fclose(f); break;
        }
        if(WaitForSingleObject(pipe,0)==WAIT_OBJECT_0) { note("WHP agentpipe exited",0,0); break; }
        Sleep(1000);
    }
    DeleteFileW(ready);
    DeleteFileW(result);
    TerminateProcess(pipe,0); CloseHandle(pipe);
    if(own) CloseHandle(own);
    SecureZeroMemory(secret,sizeof(secret));
    note("WHP Agent registration verified",ok,0);
    return ok;
}
static void warn(const wchar_t *message) {
    MessageBoxW(NULL,message,L"WoW Forever - Official CN login",MB_OK|MB_ICONINFORMATION);
}
/* The bootstrapper may exit while its setup child and Agent continue. */
static int setup_processes(void) {
    HANDLE snap=CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS,0);
    if(snap==INVALID_HANDLE_VALUE) return 0;
    PROCESSENTRY32W p={0}; p.dwSize=sizeof(p);
    int found=0;
    if(Process32FirstW(snap,&p)) do {
        wchar_t lower[MAX_PATH];
        wcsncpy(lower,p.szExeFile,MAX_PATH-1); lower[MAX_PATH-1]=0;
        CharLowerBuffW(lower,(DWORD)wcslen(lower));
        if(wcsstr(lower,L"battle.net") || wcsstr(lower,L"battlenet") ||
           !wcscmp(lower,L"agent.exe") || wcsstr(lower,L"blizzard")) {
            found++;
        }
    }while(Process32NextW(snap,&p));
    CloseHandle(snap); return found;
}
static int pe_machine(const wchar_t *path) {
    FILE *f=_wfopen(path,L"rb");
    if(!f) return 0;
    unsigned char hdr[64], pe[6]; unsigned long offset=0; int machine=0;
    if(fread(hdr,1,64,f)==64 && hdr[0]=='M' && hdr[1]=='Z') {
        offset=(unsigned long)hdr[60] | ((unsigned long)hdr[61]<<8) |
            ((unsigned long)hdr[62]<<16) | ((unsigned long)hdr[63]<<24);
        if(offset<=16*1024*1024 && fseek(f,(long)offset,SEEK_SET)==0 &&
           fread(pe,1,6,f)==6 && !memcmp(pe,"PE\0\0",4)) machine=pe[4]|(pe[5]<<8);
    }
    fclose(f); return machine;
}
static int probe_i386(void) {
    const wchar_t *cmd=L"C:\\windows\\syswow64\\cmd.exe";
    const wchar_t *modules[] = {L"C:\\windows\\system32\\wow64.dll",
        L"C:\\windows\\system32\\wow64win.dll", L"C:\\windows\\system32\\libwow64fex.dll",
        L"C:\\windows\\system32\\libarm64ecfex.dll"};
    const char *labels[] = {"wow64 PE machine", "wow64win PE machine",
        "libwow64fex PE machine", "libarm64ecfex PE machine"};
    for(unsigned i=0;i<sizeof(modules)/sizeof(modules[0]);++i)
        note(labels[i],pe_machine(modules[i]),file_exists(modules[i]));
    wchar_t hodll[256]={0};
    DWORD length=GetEnvironmentVariableW(L"HODLL",hodll,256);
    note("HODLL selects libwow64fex",length>0&&length<256&&!_wcsicmp(hodll,L"libwow64fex.dll"),length);
    int machine=pe_machine(cmd);
    note("i386 cmd machine",machine,0);
    if(machine!=0x14c) return 0;
    HANDLE h=launch(cmd,L"/d /c exit 0");
    if(!h) return 0;
    DWORD wait=WaitForSingleObject(h,30000), code=0xffffffff;
    GetExitCodeProcess(h,&code); CloseHandle(h);
    note("i386 cmd wait / exit",wait,code);
    return wait==WAIT_OBJECT_0 && code==0;
}
static int wait_setup(HANDLE install) {
    DWORD started=GetTickCount(), exit_code=0xffffffff, ended=0;
    int exited=0, last=-1;
    for(;;) {
        if(!exited && WaitForSingleObject(install,0)==WAIT_OBJECT_0) {
            GetExitCodeProcess(install,&exit_code);
            exited=1; ended=GetTickCount();
            note("installer exit code / elapsed ms",exit_code,ended-started);
        }
        int count=setup_processes();
        if(count!=last) { note("setup family count",count,GetTickCount()-started); last=count; }
        if(bnet_path() && exited) {
            note("installed executable detected",GetTickCount()-started,0); return 1;
        }
        /* Give asynchronous children time to create their window / install. */
        if(exited && GetTickCount()-ended>=45000 && count==0) {
            note("setup exited without installed client",exit_code,0); return 0;
        }
        if(GetTickCount()-started>=20*60*1000UL) {
            note("installer wait timeout",exit_code,count); return 0;
        }
        Sleep(1000);
    }
}
/* Read only fixed launcher options generated by Android, never a shell command. */
static int read_bnet_args(wchar_t *args,size_t cap) {
    FILE *f=_wfopen(L"C:\\wow-official\\bnet-args.txt",L"rb");
    if(!f) { note("Battle.net arguments missing",0,0); return 0; }
    char line[512]={0};
    size_t n=fread(line,1,sizeof(line)-1,f);
    int extra=fgetc(f); fclose(f);
    if(extra!=EOF || n>=cap) return 0;
    while(n && (line[n-1]=='\r' || line[n-1]=='\n')) --n;
    for(size_t i=0;i<n;++i) {
        unsigned char c=(unsigned char)line[i];
        if(c<32 || c>126) return 0;
        args[i]=(wchar_t)c;
    }
    args[n]=0;
    return 1;
}
/* Installed client only: the setup workaround stays unchanged during installation.
 * Explicit Y/N restores the Wine default (TRUE) or the old compatibility control.
 * No credentials, caches or global Wine settings are touched. */
static int configure_client_graphics(void) {
    FILE *f=_wfopen(L"C:\\wow-official\\bnet-client-graphics.txt",L"r");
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
static void monitor(void) {
    int seen=0,empty=0,bnet_seen=0;
    unsigned tick=0;
    for (;;) {
        if(tick<90) census(tick);
        else if(tick==90) close_census();
        if(tick<91) ++tick;
        int bnet=process_exists(L"Battle.net.exe");
        if(bnet&&!bnet_seen) { note("Battle.net process observed",0,0); bnet_seen=1; }
        int arm=process_exists(L"Wow-ARM64.exe");
        if(process_exists(L"Wow.exe")&&!arm) {
            note("unexpected x64 client; test invalid",0,0);
            warn(L"Battle.net started a non-ARM64 client. Exit the game; this test must use Wow-ARM64.exe.");
            close_census(); return;
        }
        if(arm&&!seen) { note("native ARM64 process observed",0,0); seen=1; }
        if(!arm&&seen) { note("native ARM64 exited",0,0); close_census(); return; }
        if(arm||process_exists(L"Battle.net.exe")||process_exists(L"Battle.net Launcher.exe")||
            process_exists(L"Battle.net-Setup-CN.exe")) empty=0;
        else if(++empty>=90) { note("official UI closed or absent",0,0); close_census(); return; }
        Sleep(1000);
    }
}
int WINAPI wWinMain(HINSTANCE instance,HINSTANCE previous,LPWSTR args,int show) {
    (void)instance; (void)previous; (void)args; (void)show;
    FILE *f=_wfopen(LOGFILE,L"a"); if(f) { fputs("\n--- official session ---\n",f); fclose(f); }
    note("official launcher start",0,0);
    if(!dir_exists(L"G:\\Data") || !file_exists(L"G:\\.build.info") ||
       !file_exists(L"G:\\_forever_\\Wow-ARM64.exe")) {
        warn(L"Existing CN game directory G: is not available. No game files were installed or removed.");
        return 1;
    }
    if(!bnet_path()) {
        if(!file_exists(INSTALLER)) { warn(L"CN installer missing."); return 1; }
        /* Same app-specific installer workaround as upstream. No game setting changed. */
        HKEY key;
        if(RegCreateKeyExW(HKEY_CURRENT_USER,L"Software\\Wine\\AppDefaults\\Battle.net.exe\\X11 Driver",
            0,NULL,0,KEY_SET_VALUE,NULL,&key,NULL)==ERROR_SUCCESS) {
            const wchar_t value[]=L"N";
            RegSetValueExW(key,L"ClientSideGraphics",0,REG_SZ,(const BYTE*)value,sizeof(value));
            RegCloseKey(key);
        }
        note("installer PE machine",pe_machine(INSTALLER),0);
        if(!probe_i386()) {
            warn(L"32-bit Windows execution test failed. Return to the Android launcher and send the official helper and last-run logs.");
            return 1;
        }
        note("installer launching",0,0);
        HANDLE install=launch(L"C:\\windows\\system32\\cmd.exe",L"/d /c C:\\wow-official\\setup.bat");
        if(!install) { warn(L"Cannot launch CN Battle.net installer."); return 1; }
        int installed=wait_setup(install);
        CloseHandle(install);
        if(!installed || !bnet_path()) {
            warn(L"Battle.net installer did not finish. Return to Android and send official-bnet-helper.log and last-run.log. Do not reinstall WoW.");
            return 1;
        }
        note("official launcher installed",0,0);
        warn(L"Battle.net is installed. Close this setup session and launch again to use your normal game display and register the existing G: game. Do not install WoW.");
        if(process_exists(L"Battle.net.exe")) monitor();
        return 0;
    }
    if(process_exists(L"Battle.net.exe")) {
        warn(L"First installation complete. Sign in to CN Battle.net if needed, then close it and return to the Android launcher. Start again to register the existing game. Do not install or uninstall WoW.");
        monitor(); return 0;
    }
    int ui_only=file_exists(L"C:\\wow-official\\registration-desktop");
    if(ui_only) {
        note("registration deferred; UI only",0,0);
    } else if(!register_game()) {
        note("existing registration check failed; opening Battle.net",0,0);
    }
    wchar_t launch_args[512]={0};
    const wchar_t *exe=bnet_path();
    if(!exe || !read_bnet_args(launch_args,512)) {
        warn(L"Battle.net launch configuration missing. Return to Android and start again."); return 1;
    }
    if(file_exists(L"C:\\wow-official\\gpu-probe")) {
        HANDLE probe=launch(L"C:\\wow-official\\d3d11-probe-x86.exe",L"");
        if(probe) {
            DWORD wait=WaitForSingleObject(probe,45000), code=0xffffffff;
            if(wait==WAIT_OBJECT_0) GetExitCodeProcess(probe,&code);
            else TerminateProcess(probe,124);
            note("D3D11 x86 probe wait / exit",wait,code);
            note("D3D11 presentation certified complete",wait==WAIT_OBJECT_0 && code==73,0);
            CloseHandle(probe);
        } else note("D3D11 x86 probe launch failed",0,0);
    }
    if(!configure_client_graphics()) {
        warn(L"Cannot apply Battle.net-only X11 drawing configuration. Return to Android."); return 1;
    }
    HANDLE bnet=launch(exe,launch_args);
    if(!bnet) { warn(L"Cannot start official CN Battle.net."); return 1; }
    note("Battle.net direct launch PID / PE machine",GetProcessId(bnet),pe_machine(exe));
    CloseHandle(bnet);
    monitor();
    return 0;
}
