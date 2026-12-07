/* Native ARM64 launcher for the official CN Battle.net UI.
 * Local Agent registration only. No game auth, tokens or executables modified.
 * Protocol: https://us.forums.blizzard.com/en/wow/t/2395842
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <winhttp.h>
#include <tlhelp32.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>
#include <ctype.h>
#include <shellapi.h>

#define LOGFILE L"C:\\wow-official\\official.log"
#define AGENT_DIR L"C:\\ProgramData\\Battle.net\\Agent"
#define INSTALLER L"C:\\wow-official\\Battle.net-Setup-CN.exe"
#define MAX_BODY (512*1024)
static char response[MAX_BODY];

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
    if (!CreateProcessW(exe,cmd,NULL,NULL,FALSE,0,NULL,cwd,&si,&pi)) {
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
static int agent_port(void) {
    FILE *f=_wfopen(AGENT_DIR L"\\Agent.dat",L"rb");
    if(!f) return 0;
    char b[64]={0}; size_t n=fread(b,1,sizeof(b)-1,f); fclose(f); b[n]=0;
    char *end=NULL; long p=strtol(b,&end,10);
    if(end==b || p<1 || p>65535) return 0;
    while(*end && isspace((unsigned char)*end)) ++end;
    return *end?0:(int)p;
}
static unsigned long request(const wchar_t *method,const wchar_t *path,const wchar_t *token,const char *body) {
    int port=agent_port();
    if(!port) return 0;
    HINTERNET session=WinHttpOpen(L"phoenix-agent/1.0",WINHTTP_ACCESS_TYPE_NO_PROXY,NULL,NULL,0);
    if(!session) return 0;
    WinHttpSetTimeouts(session,3000,3000,5000,5000);
    HINTERNET conn=WinHttpConnect(session,L"127.0.0.1",(INTERNET_PORT)port,0);
    HINTERNET req=conn?WinHttpOpenRequest(conn,method,path,NULL,WINHTTP_NO_REFERER,WINHTTP_DEFAULT_ACCEPT_TYPES,0):NULL;
    DWORD status=0, bytes=sizeof(status);
    response[0]=0;
    if(req) {
        DWORD flags=WINHTTP_DISABLE_REDIRECTS;
        WinHttpSetOption(req,WINHTTP_OPTION_DISABLE_FEATURE,&flags,sizeof(flags));
        wchar_t header[2048]=L"Connection: close\r\n";
        if(token&&*token) {
            wcscat(header,L"Authorization: "); wcscat(header,token); wcscat(header,L"\r\n");
        }
        if(body) wcscat(header,L"Content-Type: application/json\r\n");
        DWORD len=body?(DWORD)strlen(body):0;
        if(WinHttpSendRequest(req,header,(DWORD)-1,(LPVOID)body,len,len,0)&&WinHttpReceiveResponse(req,NULL)&&
           WinHttpQueryHeaders(req,WINHTTP_QUERY_STATUS_CODE|WINHTTP_QUERY_FLAG_NUMBER,NULL,&status,&bytes,NULL)) {
            DWORD total=0,got=0;
            for (;;) {
                if(total>=MAX_BODY-1) { status=0; break; }
                if(!WinHttpReadData(req,response+total,MAX_BODY-1-total,&got)) { status=0; break; }
                if(!got) break;
                total+=got;
            }
            response[total]=0;
        }
        WinHttpCloseHandle(req);
    }
    if(conn) WinHttpCloseHandle(conn);
    WinHttpCloseHandle(session);
    return status;
}
/* Small bounded reader for the Agent's known flat string/number fields. */
static const char *json_field(const char *key) {
    char needle[128]; snprintf(needle,sizeof(needle),"\"%s\"",key);
    const char *s=strstr(response,needle);
    if(!s) return NULL;
    s+=strlen(needle); while(isspace((unsigned char)*s)) ++s;
    if(*s++!=':') return NULL;
    while(isspace((unsigned char)*s)) ++s;
    return s;
}
static int json_string(const char *key,char *out,size_t cap) {
    const char *s=json_field(key); size_t n=0;
    if(!s || *s++!='"') return 0;
    while(*s && *s!='"') {
        char c=*s++;
        if(c=='\\') {
            c=*s++;
            if(c!='\\' && c!='/' && c!='"') return 0;
        }
        if((unsigned char)c<32 || n+1>=cap) return 0;
        out[n++]=c;
    }
    if(*s!='"') return 0;
    out[n]=0; return 1;
}
static int same_root(void) {
    char path[1024];
    if(!json_string("install_dir",path,sizeof(path))) return 0;
    for(char *p=path;*p;++p) if(*p=='/') *p='\\';
    return _stricmp(path,"G:\\")==0 || _stricmp(path,"G:\\_forever_")==0 ||
           _stricmp(path,"G:\\_forever_\\")==0;
}
static int register_game(void) {
    wchar_t token[1024]; char token8[1024]; unsigned long status=0;
    wchar_t agent[MAX_PATH];
    HANDLE own=NULL;
    if(process_exists(L"Battle.net.exe")) {
        note("registration deferred: official UI running",0,0);
        return 0;
    }
    if(!process_exists(L"Agent.exe") && agent_path(agent,MAX_PATH)) {
        own=launch(agent,L"--internalclienttools");
        if(!own) return 0;
    }
    int ok=0;
    for(int i=0;i<30;++i) {
        status=request(L"GET",L"/agent",NULL,NULL);
        if(status==200 && json_string("authorization",token8,sizeof(token8)) && *token8 &&
           MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,token8,-1,token,1024)>0) { ok=1; break; }
        Sleep(1000);
    }
    SecureZeroMemory(token8,sizeof(token8));
    if(!ok) { note("Agent hello failed",status,0); SecureZeroMemory(response,sizeof(response)); if(own) CloseHandle(own); return 0; }
    status=request(L"GET",L"/game/wowf",token,NULL);
    if(status==200 && same_root()) {
        note("existing registration confirmed",status,0); ok=1; goto done;
    }
    if(status!=404) {
        note("existing registration ambiguous: no overwrite",status,0); ok=0; goto done;
    }
    status=request(L"POST",L"/register",token,
        "{\"install_dir\":\"G:\\\\\",\"instructions_product\":\"wowf\",\"patch_region_hint\":\"CN\"}");
    const char *error=json_field("error");
    long code=error?strtol(error,NULL,10):0;
    note("register HTTP / error",status,(unsigned long)code);
    ok=0;
    if(status>=200&&status<300&&code==0) {
        for(int i=0;i<15;++i) {
            Sleep(1000);
            status=request(L"GET",L"/game/wowf",token,NULL);
            if(status==200&&same_root()) { ok=1; break; }
        }
    }
    note("registration path confirmed",ok,status);
done:
    SecureZeroMemory(token,sizeof(token)); SecureZeroMemory(response,sizeof(response));
    if(own) CloseHandle(own);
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
static void seed_bnet_config(void) {
    wchar_t appdata[1024], folder[1200], path[1400];
    DWORD n=GetEnvironmentVariableW(L"APPDATA",appdata,1024);
    if(!n || n>=1024) { note("APPDATA unavailable",0,0); return; }
    swprintf(folder,1200,L"%ls\\Battle.net",appdata);
    CreateDirectoryW(folder,NULL);
    swprintf(path,1400,L"%ls\\Battle.net.config",folder);
    if(file_exists(path)) return;
    HANDLE f=CreateFileW(path,GENERIC_WRITE,0,NULL,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,NULL);
    if(f==INVALID_HANDLE_VALUE) { note("seed config error",GetLastError(),0); return; }
    const char json[]="{\"Client\":{\"HardwareAcceleration\":\"false\",\"AutoLogin\":\"true\"}}\r\n";
    DWORD wrote=0; WriteFile(f,json,sizeof(json)-1,&wrote,NULL); CloseHandle(f);
    note("seed config bytes",wrote,0);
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
static void monitor(void) {
    int seen=0,empty=0;
    for (;;) {
        int arm=process_exists(L"Wow-ARM64.exe");
        if(process_exists(L"Wow.exe")&&!arm) {
            note("unexpected x64 client; test invalid",0,0);
            warn(L"Battle.net started a non-ARM64 client. Exit the game; this test must use Wow-ARM64.exe.");
            return;
        }
        if(arm&&!seen) { note("native ARM64 process observed",0,0); seen=1; }
        if(!arm&&seen) { note("native ARM64 exited",0,0); return; }
        if(arm||process_exists(L"Battle.net.exe")||process_exists(L"Battle.net Launcher.exe")||
            process_exists(L"Battle.net-Setup-CN.exe")) empty=0;
        else if(++empty>=90) { note("official UI closed or absent",0,0); return; }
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
        seed_bnet_config();
        note("installer PE machine",pe_machine(INSTALLER),0);
        if(!probe_i386()) {
            warn(L"32-bit Windows execution test failed. Return to the Android launcher and send the official helper and last-run logs.");
            return 1;
        }
        note("installer launching",0,0);
        HANDLE install=launch(INSTALLER,L"--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt");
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
    if(!register_game()) {
        warn(L"Agent did not confirm existing game registration on G:. No install, update, repair or uninstall was requested. Exit and send official-bnet-helper.log; do not install WoW again.");
        return 2;
    }
    HANDLE bnet=launch(bnet_path(),L"--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --game=wowf");
    if(!bnet) { warn(L"Cannot start official CN Battle.net."); return 1; }
    CloseHandle(bnet);
    monitor();
    return 0;
}
