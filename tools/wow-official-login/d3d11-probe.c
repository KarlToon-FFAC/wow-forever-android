#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <stdio.h>

typedef HRESULT (WINAPI *create_device_fn)(IDXGIAdapter *, D3D_DRIVER_TYPE, HMODULE, UINT,
    const D3D_FEATURE_LEVEL *, UINT, UINT, ID3D11Device **, D3D_FEATURE_LEVEL *, ID3D11DeviceContext **);

static void note(const char *label, unsigned long a, unsigned long b) {
    FILE *f = _wfopen(L"C:\\wow-official\\official.log", L"a");
    if (f) { fprintf(f, "%s %lu %lu\n", label, a, b); fclose(f); }
}
int WINAPI wWinMain(HINSTANCE instance, HINSTANCE prev, LPWSTR args, int show) {
    (void)instance; (void)prev; (void)args; (void)show;
    note("D3D11 x86 probe begin", sizeof(void *) * 8, 0);
    HMODULE dxgi = LoadLibraryW(L"dxgi.dll");
    DWORD e = dxgi ? 0 : GetLastError();
    note("D3D11 x86 dxgi load / error", dxgi != NULL, e);
    HMODULE dll = LoadLibraryW(L"d3d11.dll");
    e = dll ? 0 : GetLastError();
    note("D3D11 x86 d3d11 load / error", dll != NULL, e);
    if (!dxgi || !dll) return 2;
    create_device_fn create = (create_device_fn)GetProcAddress(dll, "D3D11CreateDevice");
    if (!create) { note("D3D11 x86 entry missing", GetLastError(), 0); return 3; }
    ID3D11Device *device = NULL;
    ID3D11DeviceContext *ctx = NULL;
    D3D_FEATURE_LEVEL level = 0;
    note("D3D11 x86 hardware device begin", 0, 0);
    HRESULT hr = create(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0,
        D3D11_SDK_VERSION, &device, &level, &ctx);
    note("D3D11 x86 hardware HRESULT / feature level", (unsigned long)(DWORD)hr, (unsigned long)level);
    if (ctx) ctx->lpVtbl->Release(ctx);
    if (device) device->lpVtbl->Release(device);
    FreeLibrary(dll); FreeLibrary(dxgi);
    return FAILED(hr) ? 4 : 0;
}
