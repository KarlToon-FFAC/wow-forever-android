#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <stdio.h>
#include <stdlib.h>
#include <wchar.h>

typedef HRESULT (WINAPI *create_device_fn)(IDXGIAdapter *, D3D_DRIVER_TYPE, HMODULE, UINT,
    const D3D_FEATURE_LEVEL *, UINT, UINT, const DXGI_SWAP_CHAIN_DESC *, IDXGISwapChain **,
    ID3D11Device **, D3D_FEATURE_LEVEL *, ID3D11DeviceContext **);

static void note(const char *label, unsigned long a, unsigned long b) {
    FILE *f = _wfopen(L"C:\\wow-official\\official.log", L"a");
    if (f) { fprintf(f, "%s %lu %lu\n", label, a, b); fclose(f); }
}

static void pump(void) {
    MSG m;
    while (PeekMessageW(&m, NULL, 0, 0, PM_REMOVE)) {
        TranslateMessage(&m); DispatchMessageW(&m);
    }
}

/* Observational only: GDI readback may not see a Vulkan-backed window.
 * A failed readback is not a proof of failed presentation. */
static int pixel_match(HWND hwnd, int green) {
    RECT r;
    if (!GetClientRect(hwnd, &r)) return 0;
    POINT p = {(r.right-r.left)/2, (r.bottom-r.top)/2};
    if (!ClientToScreen(hwnd, &p)) return 0;
    HDC dc = GetDC(NULL);
    if (!dc) return 0;
    COLORREF color = GetPixel(dc, p.x, p.y);
    ReleaseDC(NULL, dc);
    if (color == CLR_INVALID) return 0;
    return green ? GetGValue(color)>150 && GetRValue(color)<100 && GetBValue(color)<100
                 : GetRValue(color)>150 && GetGValue(color)<100 && GetBValue(color)<100;
}

static int render(HWND hwnd, int cross) {
    HMODULE dxgi = LoadLibraryW(L"dxgi.dll");
    DWORD e = dxgi ? 0 : GetLastError();
    note("D3D11 x86 dxgi load / error", dxgi != NULL, e);
    HMODULE dll = LoadLibraryW(L"d3d11.dll");
    e = dll ? 0 : GetLastError();
    note("D3D11 x86 d3d11 load / error", dll != NULL, e);
    if (!dxgi || !dll) return 2;
    create_device_fn create = (create_device_fn)GetProcAddress(dll, "D3D11CreateDeviceAndSwapChain");
    if (!create) { note("D3D11 swapchain entry missing", GetLastError(), cross); return 3; }
    DXGI_SWAP_CHAIN_DESC desc = {0};
    desc.BufferDesc.Width = 320; desc.BufferDesc.Height = 240;
    desc.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    desc.SampleDesc.Count = 1; desc.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
    desc.BufferCount = 2; desc.OutputWindow = hwnd; desc.Windowed = TRUE;
    desc.SwapEffect = DXGI_SWAP_EFFECT_DISCARD;
    IDXGISwapChain *chain = NULL;
    ID3D11Device *device = NULL;
    ID3D11DeviceContext *ctx = NULL;
    D3D_FEATURE_LEVEL level = 0;
    ID3D11Texture2D *back = NULL;
    ID3D11RenderTargetView *view = NULL;
    const GUID texture2d = {0x6f15aaf2,0xd208,0x4e89,{0x9a,0xb4,0x48,0x95,0x35,0xd3,0x4f,0x9c}};
    const FLOAT red[4] = {1.0f,0.0f,0.0f,1.0f}, green[4] = {0.0f,1.0f,0.0f,1.0f};
    unsigned count = 0, pixels = 0;
    int result = 4;
    note(cross ? "cross-process swapchain begin" : "same-process swapchain begin", GetCurrentProcessId(), 0);
    HRESULT hr = create(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0,
        D3D11_SDK_VERSION, &desc, &chain, &device, &level, &ctx);
    note(cross ? "cross-process create HRESULT / level" : "same-process create HRESULT / level", (DWORD)hr, level);
    if (FAILED(hr)) goto done;
    hr = chain->lpVtbl->GetBuffer(chain, 0, &texture2d, (void **)&back);
    note("swapchain GetBuffer HRESULT / cross", (DWORD)hr, cross);
    if (FAILED(hr)) goto done;
    hr = device->lpVtbl->CreateRenderTargetView(device, (ID3D11Resource *)back, NULL, &view);
    note("swapchain RTV HRESULT / cross", (DWORD)hr, cross);
    if (FAILED(hr)) goto done;
    for (int i = 0; i < 12; ++i) {
        pump();
        if (i == 0) note("first ClearRenderTargetView begin / cross",cross,0);
        ctx->lpVtbl->ClearRenderTargetView(ctx, view, cross ? green : red);
        if (i == 0) note("first Present begin / cross",cross,0);
        hr = chain->lpVtbl->Present(chain, 0, 0);
        if (i == 0) note("first Present returned HRESULT / cross",(DWORD)hr,cross);
        if (hr != S_OK) { note("swapchain Present non-S_OK / cross", (DWORD)hr, cross); break; }
        ++count;
        Sleep(100);
        if (!cross && pixel_match(hwnd, 0)) ++pixels;
    }
    note(cross ? "cross-process Present S_OK count" : "same-process Present S_OK count", count, 12);
    if (!cross) note("same-process GDI red sample matches", pixels, count);
    result = count == 12 ? 0 : 5;
done:
    if (view) view->lpVtbl->Release(view);
    if (back) back->lpVtbl->Release(back);
    if (chain) chain->lpVtbl->Release(chain);
    if (ctx) ctx->lpVtbl->Release(ctx);
    if (device) device->lpVtbl->Release(device);
    FreeLibrary(dll); FreeLibrary(dxgi);
    return result;
}

static int run_child(const wchar_t *argument, HWND sample, int cross) {
    wchar_t exe[MAX_PATH], command[MAX_PATH+100];
    DWORD n=GetModuleFileNameW(NULL,exe,MAX_PATH);
    if (!n || n>=MAX_PATH) return 9;
    swprintf(command,MAX_PATH+100,L"\"%ls\" %ls",exe,argument);
    STARTUPINFOW si={0}; si.cb=sizeof(si);
    PROCESS_INFORMATION pi={0};
    if (!CreateProcessW(exe,command,NULL,NULL,FALSE,0,NULL,NULL,&si,&pi)) {
        note("presentation child launch failed / cross",GetLastError(),cross); return 10;
    }
    CloseHandle(pi.hThread);
    DWORD start=GetTickCount(),wait=WAIT_TIMEOUT,code=0xffffffff;
    unsigned samples=0,matches=0;
    while ((wait=WaitForSingleObject(pi.hProcess,0))==WAIT_TIMEOUT && GetTickCount()-start<18000) {
        pump();
        if (sample) { if (pixel_match(sample,1)) ++matches; ++samples; }
        Sleep(100);
    }
    if (wait==WAIT_OBJECT_0) GetExitCodeProcess(pi.hProcess,&code);
    else { TerminateProcess(pi.hProcess,124); WaitForSingleObject(pi.hProcess,1000); }
    if (cross) note("cross-process GDI green sample matches / total",matches,samples);
    note(cross ? "cross-process wait / exit" : "same-process wait / exit",wait,code);
    CloseHandle(pi.hProcess);
    /* A nonzero magic completion code, not an emulator's default exit 0,
       is required to certify that all 12 Present calls returned S_OK. */
    return wait==WAIT_OBJECT_0 && code==73 ? 0 : 11;
}
int WINAPI wWinMain(HINSTANCE instance, HINSTANCE prev, LPWSTR args, int show) {
    (void)prev; (void)show;
    if (!wcsncmp(args,L"cross ",6)) {
        wchar_t *end = NULL;
        HWND hwnd = (HWND)(ULONG_PTR)wcstoul(args+6,&end,10);
        DWORD owner=0;
        if (!end || *end || !IsWindow(hwnd) || !GetWindowThreadProcessId(hwnd,&owner) ||
            owner == GetCurrentProcessId()) return 6;
        note("cross-process HWND owner / renderer PID", owner, GetCurrentProcessId());
        int rc=render(hwnd,1);
        return rc==0 ? 73 : rc;
    }
    note("D3D11 x86 presentation probe begin", sizeof(void *)*8, 0);
    WNDCLASSW cls={0};
    cls.lpfnWndProc=DefWindowProcW; cls.hInstance=instance; cls.lpszClassName=L"WFP_D3D11Probe";
    if (!RegisterClassW(&cls)) return 7;
    RECT r={0,0,320,240};
    AdjustWindowRect(&r,WS_OVERLAPPEDWINDOW,FALSE);
    HWND hwnd=CreateWindowW(cls.lpszClassName,L"WoW Forever GPU diagnostic",WS_OVERLAPPEDWINDOW|WS_VISIBLE,
        80,80,r.right-r.left,r.bottom-r.top,NULL,NULL,instance,NULL);
    if (!hwnd) { note("probe window create failed",GetLastError(),0); return 8; }
    ShowWindow(hwnd,SW_SHOW); UpdateWindow(hwnd); pump();
    if (!wcscmp(args,L"same")) {
        int rc=render(hwnd,0);
        DestroyWindow(hwnd);
        return rc==0 ? 73 : rc;
    }
    // Each rendering arm is a child; neither can kill the supervisory parent.
    ShowWindow(hwnd,SW_HIDE);
    int same=run_child(L"same",NULL,0);
    ShowWindow(hwnd,SW_SHOW); UpdateWindow(hwnd); pump();
    wchar_t cross_args[80];
    swprintf(cross_args,80,L"cross %lu",(unsigned long)(ULONG_PTR)hwnd);
    int cross=run_child(cross_args,hwnd,1);
    note("presentation probe completed / same / cross",same,cross);
    DestroyWindow(hwnd);
    return same==0 && cross==0 ? 73 : 11;
}
