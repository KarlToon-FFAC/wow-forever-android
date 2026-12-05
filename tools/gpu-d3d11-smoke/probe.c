/* Windows ARM64 guest smoke. Run under the actual Wine/DXVK prefix.
 * No WARP fallback. A missing compiler is reported, never counted as shader PASS.
 */
#define COBJMACROS
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <dxgi.h>
#include <d3dcompiler.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <wchar.h>

static int fail(const char *stage,HRESULT hr) {
    printf("failure_stage=%s\nhresult=0x%08lx\nstatus=FAIL\n",stage,(unsigned long)hr);
    return 1;
}
#define CHECK(stage,call) do {HRESULT h_=(call);if(FAILED(h_))return fail(stage,h_);}while(0)

static int verify(ID3D11DeviceContext *ctx,ID3D11Texture2D *src,ID3D11Texture2D *staging,
    const char *label,int alternating) {
    ID3D11DeviceContext_CopyResource(ctx,(ID3D11Resource*)staging,(ID3D11Resource*)src);
    D3D11_MAPPED_SUBRESOURCE m={0};
    HRESULT hr=ID3D11DeviceContext_Map(ctx,(ID3D11Resource*)staging,0,D3D11_MAP_READ,0,&m);
    if(FAILED(hr)) return fail("staging_map",hr);
    int good=1;
    for(unsigned y=0;y<4 && good;++y) for(unsigned x=0;x<4;++x) {
        const uint8_t *p=(const uint8_t*)m.pData+y*m.RowPitch+4*x;
        uint8_t expected[4]={255,0,0,255};
        if(alternating && (x&1u)) {expected[0]=0;expected[1]=255;}
        if(memcmp(p,expected,4)) {
            printf("pixel_test=%s\npixel_x=%u\npixel_y=%u\npixel_actual=%02x%02x%02x%02x\n",
                label,x,y,(unsigned)p[0],(unsigned)p[1],(unsigned)p[2],(unsigned)p[3]);
            good=0;break;
        }
    }
    ID3D11DeviceContext_Unmap(ctx,(ID3D11Resource*)staging,0);
    printf("%s=%s\n",label,good?"PASS":"FAIL");
    return good?0:fail("pixel_mismatch",E_FAIL);
}

typedef HRESULT (WINAPI *compile_fn)(LPCVOID,SIZE_T,LPCSTR,const D3D_SHADER_MACRO*,ID3DInclude*,
    LPCSTR,LPCSTR,UINT,UINT,ID3DBlob**,ID3DBlob**);

static int sample(ID3D11Device *dev,ID3D11DeviceContext *ctx,ID3D11Texture2D *target,
    ID3D11RenderTargetView *rtv,ID3D11Texture2D *staging,const char *label,
    DXGI_FORMAT format,const void *data,UINT pitch) {
    UINT support=0;
    CHECK("format_support",ID3D11Device_CheckFormatSupport(dev,format,&support));
    const UINT need=D3D11_FORMAT_SUPPORT_TEXTURE2D|D3D11_FORMAT_SUPPORT_SHADER_LOAD;
    if((support&need)!=need) {printf("%s=SKIP_FORMAT\n",label);return 0;}
    D3D11_TEXTURE2D_DESC td={0};
    td.Width=4;td.Height=4;td.MipLevels=1;td.ArraySize=1;td.Format=format;td.SampleDesc.Count=1;
    td.Usage=D3D11_USAGE_IMMUTABLE;td.BindFlags=D3D11_BIND_SHADER_RESOURCE;
    D3D11_SUBRESOURCE_DATA initial={.pSysMem=data,.SysMemPitch=pitch};
    ID3D11Texture2D *texture=NULL;
    CHECK("create_sample_texture",ID3D11Device_CreateTexture2D(dev,&td,&initial,&texture));
    ID3D11ShaderResourceView *srv=NULL;
    CHECK("create_sample_view",ID3D11Device_CreateShaderResourceView(dev,(ID3D11Resource*)texture,NULL,&srv));
    const FLOAT blue[4]={0,0,1,1};
    ID3D11DeviceContext_ClearRenderTargetView(ctx,rtv,blue);
    ID3D11DeviceContext_OMSetRenderTargets(ctx,1,&rtv,NULL);
    ID3D11DeviceContext_PSSetShaderResources(ctx,0,1,&srv);
    ID3D11DeviceContext_Draw(ctx,3,0);
    ID3D11ShaderResourceView *empty=NULL;
    ID3D11DeviceContext_PSSetShaderResources(ctx,0,1,&empty);
    ID3D11DeviceContext_OMSetRenderTargets(ctx,0,NULL,NULL);
    int result=verify(ctx,target,staging,label,1);
    ID3D11ShaderResourceView_Release(srv);
    ID3D11Texture2D_Release(texture);
    return result;
}

/* Record the actual DXGI adapter chosen by D3D11, not merely the requested type.
 * Vendor ID may be translated by a wrapper, so retain it for comparison with
 * raw Vulkan evidence; a software adapter is never a successful sample.
 */
static int inspect_adapter(ID3D11Device *dev) {
    IDXGIDevice *dxgi_device=NULL;
    IDXGIAdapter *adapter=NULL;
    IDXGIAdapter1 *adapter1=NULL;
    CHECK("query_dxgi_device",ID3D11Device_QueryInterface(dev,&IID_IDXGIDevice,(void**)&dxgi_device));
    CHECK("get_dxgi_adapter",IDXGIDevice_GetAdapter(dxgi_device,&adapter));
    CHECK("query_dxgi_adapter1",IDXGIAdapter_QueryInterface(adapter,&IID_IDXGIAdapter1,(void**)&adapter1));
    DXGI_ADAPTER_DESC1 desc={0};
    CHECK("get_dxgi_adapter_desc",IDXGIAdapter1_GetDesc1(adapter1,&desc));
    char name[512]={0};
    int n=WideCharToMultiByte(CP_UTF8,0,desc.Description,-1,name,sizeof(name),NULL,NULL);
    if(n<=0) strcpy(name,"unknown");
    for(char *p=name;*p;++p) if(*p=='\r'||*p=='\n'||*p=='=') *p='?';
    printf("adapter_name=%s\nadapter_vendor_id=%u\nadapter_device_id=%u\nadapter_flags=%u\n",
        name,(unsigned)desc.VendorId,(unsigned)desc.DeviceId,(unsigned)desc.Flags);
    const int software=(desc.Flags&DXGI_ADAPTER_FLAG_SOFTWARE)!=0;
    puts(software?"adapter_hardware=FAIL":"adapter_hardware=PASS");
    IDXGIAdapter1_Release(adapter1);
    IDXGIAdapter_Release(adapter);
    IDXGIDevice_Release(dxgi_device);
    return software?fail("software_adapter",E_FAIL):0;
}

/* Independent visible-window path, using the very same adapter and device.
 * A successful DXGI Present is not proof of actual Android compositor output.
 * Keep a visible RGB sequence for the tester; no synthetic display PASS.
 */
static int window_closed=0;
static LRESULT CALLBACK smoke_window_proc(HWND w,UINT msg,WPARAM wp,LPARAM lp) {
    if(msg==WM_CLOSE) {window_closed=1;return 0;}
    if(msg==WM_DESTROY) {window_closed=1;return 0;}
    return DefWindowProcW(w,msg,wp,lp);
}
static int pump_window(void) {
    MSG msg;
    while(PeekMessageW(&msg,NULL,0,0,PM_REMOVE)) {
        if(msg.message==WM_QUIT) window_closed=1;
        else {TranslateMessage(&msg);DispatchMessageW(&msg);}
    }
    return !window_closed;
}
static int visible_swapchain(ID3D11Device *dev,ID3D11DeviceContext *ctx) {
    const wchar_t cls[]=L"WfpGpuSmokeWindow";
    HINSTANCE instance=GetModuleHandleW(NULL);
    WNDCLASSW wc={0};
    wc.lpfnWndProc=smoke_window_proc;wc.hInstance=instance;wc.lpszClassName=cls;
    wc.hCursor=LoadCursorW(NULL,MAKEINTRESOURCEW(32512));
    if(!RegisterClassW(&wc)) return fail("present_register_window",HRESULT_FROM_WIN32(GetLastError()));
    RECT bounds={0,0,320,240};
    const DWORD style=WS_OVERLAPPED|WS_CAPTION|WS_SYSMENU;
    if(!AdjustWindowRect(&bounds,style,FALSE))
        return fail("present_adjust_window",HRESULT_FROM_WIN32(GetLastError()));
    HWND hwnd=CreateWindowExW(0,cls,L"WFP GPU: RED -> GREEN -> BLUE",style,
        CW_USEDEFAULT,CW_USEDEFAULT,bounds.right-bounds.left,bounds.bottom-bounds.top,
        NULL,NULL,instance,NULL);
    if(!hwnd) return fail("present_create_window",HRESULT_FROM_WIN32(GetLastError()));
    ShowWindow(hwnd,SW_SHOW);UpdateWindow(hwnd);
    if(!pump_window()) return fail("present_window_closed",E_ABORT);
    IDXGIDevice *dxgi=NULL;IDXGIAdapter *adapter=NULL;IDXGIFactory *factory=NULL;
    CHECK("present_query_device",ID3D11Device_QueryInterface(dev,&IID_IDXGIDevice,(void**)&dxgi));
    CHECK("present_get_adapter",IDXGIDevice_GetAdapter(dxgi,&adapter));
    CHECK("present_get_factory",IDXGIAdapter_GetParent(adapter,&IID_IDXGIFactory,(void**)&factory));
    DXGI_SWAP_CHAIN_DESC sc={0};
    sc.BufferDesc.Width=320;sc.BufferDesc.Height=240;sc.BufferDesc.Format=DXGI_FORMAT_R8G8B8A8_UNORM;
    sc.SampleDesc.Count=1;sc.BufferUsage=DXGI_USAGE_RENDER_TARGET_OUTPUT;
    sc.BufferCount=1;sc.OutputWindow=hwnd;sc.Windowed=TRUE;sc.SwapEffect=DXGI_SWAP_EFFECT_DISCARD;
    IDXGISwapChain *swap=NULL;
    CHECK("present_create_swapchain",IDXGIFactory_CreateSwapChain(factory,(IUnknown*)dev,&sc,&swap));
    puts("present_swapchain=PASS");
    ID3D11Texture2D *back=NULL;
    CHECK("present_get_backbuffer",IDXGISwapChain_GetBuffer(swap,0,&IID_ID3D11Texture2D,(void**)&back));
    ID3D11RenderTargetView *rtv=NULL;
    CHECK("present_create_rtv",ID3D11Device_CreateRenderTargetView(dev,(ID3D11Resource*)back,NULL,&rtv));
    D3D11_TEXTURE2D_DESC td={0};
    td.Width=4;td.Height=4;td.MipLevels=1;td.ArraySize=1;td.Format=DXGI_FORMAT_R8G8B8A8_UNORM;
    td.SampleDesc.Count=1;td.Usage=D3D11_USAGE_STAGING;td.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
    ID3D11Texture2D *staging=NULL;
    CHECK("present_create_staging",ID3D11Device_CreateTexture2D(dev,&td,NULL,&staging));
    const FLOAT colors[3][4]={{1,0,0,1},{0,1,0,1},{0,0,1,1}};
    const D3D11_BOX region={158,118,0,162,122,1};
    for(unsigned i=0;i<3;++i) {
        if(!pump_window()) return fail("present_window_closed",E_ABORT);
        ID3D11DeviceContext_ClearRenderTargetView(ctx,rtv,colors[i]);
        ID3D11DeviceContext_CopySubresourceRegion(ctx,(ID3D11Resource*)staging,0,0,0,0,
            (ID3D11Resource*)back,0,&region);
        D3D11_MAPPED_SUBRESOURCE m={0};
        CHECK("present_map",ID3D11DeviceContext_Map(ctx,(ID3D11Resource*)staging,0,D3D11_MAP_READ,0,&m));
        const uint8_t expected[4]={i==0?255:0,i==1?255:0,i==2?255:0,255};
        int correct=m.pData!=NULL && m.RowPitch>=16;
        for(unsigned y=0;y<4 && correct;++y)
            for(unsigned x=0;x<4;++x) {
                const uint8_t *p=(const uint8_t*)m.pData+y*m.RowPitch+4*x;
                if(memcmp(p,expected,4)) {correct=0;break;}
            }
        ID3D11DeviceContext_Unmap(ctx,(ID3D11Resource*)staging,0);
        if(!correct) return fail("present_backbuffer_mismatch",E_FAIL);
        HRESULT hr=IDXGISwapChain_Present(swap,1,0);
        printf("present_frame_%u_hresult=0x%08lx\n",i+1,(unsigned long)hr);
        /* DXGI_STATUS_OCCLUDED and other success-status codes are NOT displayed-frame evidence. */
        if(hr!=S_OK) return fail("present_frame",hr);
        for(unsigned j=0;j<30;++j) {
            Sleep(50);
            if(!pump_window()) return fail("present_window_closed",E_ABORT);
        }
    }
    puts("present_backbuffer=PASS\npresent_frames=3\npresent_calls=PASS");
    ID3D11DeviceContext_ClearState(ctx);
    ID3D11Texture2D_Release(staging);ID3D11RenderTargetView_Release(rtv);ID3D11Texture2D_Release(back);
    IDXGISwapChain_Release(swap);IDXGIFactory_Release(factory);IDXGIAdapter_Release(adapter);IDXGIDevice_Release(dxgi);
    DestroyWindow(hwnd);UnregisterClassW(cls,instance);
    return 0;
}

int main(void) {
    setvbuf(stdout,NULL,_IONBF,0);
    const int isolated=GetEnvironmentVariableW(L"WFP_GUEST_SMOKE",NULL,0)>0;
    char run_id[64]={0};
    if(isolated) {
        DWORD size=GetEnvironmentVariableA("WFP_GUEST_RUN_ID",run_id,sizeof(run_id));
        if(size!=36) return fail("missing_run_identity",E_FAIL);
        for(unsigned i=0;i<36;++i) {
            char v=run_id[i];
            if(i==8 || i==13 || i==18 || i==23) { if(v!='-') return fail("invalid_run_identity",E_FAIL); }
            else if(!((v>='0'&&v<='9')||(v>='a'&&v<='f'))) return fail("invalid_run_identity",E_FAIL);
        }
        char report[96];
        int len=snprintf(report,sizeof(report),"G:\\report-%s.txt",run_id);
        if(len<=0 || (size_t)len>=sizeof(report) || !freopen(report,"w",stdout)) return 3;
        setvbuf(stdout,NULL,_IONBF,0);
    }
    puts("schema=1\nscope=guest-d3d11");
    if(isolated) {
        printf("run_id=%s\n",run_id);
        HMODULE d3d=GetModuleHandleW(L"d3d11.dll");
        HMODULE dxgi=LoadLibraryW(L"dxgi.dll");
        WCHAR path[MAX_PATH];
        DWORD n=d3d?GetModuleFileNameW(d3d,path,MAX_PATH):0;
        if(!n || n>=MAX_PATH || _wcsicmp(path,L"G:\\d3d11.dll"))
            return fail("unexpected_d3d11_module",E_FAIL);
        puts("candidate_d3d11=PASS");
        n=dxgi?GetModuleFileNameW(dxgi,path,MAX_PATH):0;
        if(!n || n>=MAX_PATH || _wcsicmp(path,L"G:\\dxgi.dll"))
            return fail("unexpected_dxgi_module",E_FAIL);
        puts("candidate_dxgi=PASS");
    }
    ID3D11Device *dev=NULL;
    ID3D11DeviceContext *ctx=NULL;
    D3D_FEATURE_LEVEL requested=D3D_FEATURE_LEVEL_11_0,actual=0;
    CHECK("create_device_fl11_0",D3D11CreateDevice(NULL,D3D_DRIVER_TYPE_HARDWARE,NULL,0,
        &requested,1,D3D11_SDK_VERSION,&dev,&actual,&ctx));
    printf("feature_level=0x%x\n",(unsigned)actual);
    if(actual!=D3D_FEATURE_LEVEL_11_0 || !dev || !ctx) return fail("unexpected_device",E_FAIL);
    if(inspect_adapter(dev)) return 1;
    D3D11_TEXTURE2D_DESC td={0};
    td.Width=4;td.Height=4;td.MipLevels=1;td.ArraySize=1;td.Format=DXGI_FORMAT_R8G8B8A8_UNORM;
    td.SampleDesc.Count=1;td.Usage=D3D11_USAGE_DEFAULT;td.BindFlags=D3D11_BIND_RENDER_TARGET;
    ID3D11Texture2D *target=NULL;
    CHECK("create_render_target",ID3D11Device_CreateTexture2D(dev,&td,NULL,&target));
    ID3D11RenderTargetView *rtv=NULL;
    CHECK("create_rtv",ID3D11Device_CreateRenderTargetView(dev,(ID3D11Resource*)target,NULL,&rtv));
    td.Usage=D3D11_USAGE_STAGING;td.BindFlags=0;td.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
    ID3D11Texture2D *staging=NULL;
    CHECK("create_staging",ID3D11Device_CreateTexture2D(dev,&td,NULL,&staging));
    const FLOAT red[4]={1,0,0,1};
    ID3D11DeviceContext_ClearRenderTargetView(ctx,rtv,red);
    if(verify(ctx,target,staging,"clear_readback",0)) return 1;

    /* Runtime compiler is optional; keep clear/device results if unavailable. */
    HMODULE module=LoadLibraryW(L"d3dcompiler_47.dll");
    FARPROC proc=module?GetProcAddress(module,"D3DCompile"):NULL;
    if(!proc) {
        puts("shader_compile=SKIP_COMPILER\nstatus=PARTIAL");
        return 2;
    }
    compile_fn compile=NULL;
    _Static_assert(sizeof(compile)==sizeof(proc),"function pointer ABI");
    memcpy(&compile,&proc,sizeof(compile));
    const char vs_src[]="float4 main(uint id:SV_VertexID):SV_Position {"
        "float2 p=float2((id<<1)&2,id&2);return float4(p*float2(2,-2)+float2(-1,1),0,1);}";
    const char ps_src[]="Texture2D<float4> tex:register(t0);"
        "float4 main(float4 p:SV_Position):SV_Target {return tex.Load(int3(int2(p.xy),0));}";
    ID3DBlob *vs_code=NULL,*ps_code=NULL;
    CHECK("compile_vs",compile(vs_src,sizeof(vs_src)-1,"probe_vs",NULL,NULL,"main","vs_5_0",0,0,&vs_code,NULL));
    CHECK("compile_ps",compile(ps_src,sizeof(ps_src)-1,"probe_ps",NULL,NULL,"main","ps_5_0",0,0,&ps_code,NULL));
    puts("shader_compile=PASS");
    ID3D11VertexShader *vs=NULL;ID3D11PixelShader *ps=NULL;
    CHECK("create_vs",ID3D11Device_CreateVertexShader(dev,ID3D10Blob_GetBufferPointer(vs_code),
        ID3D10Blob_GetBufferSize(vs_code),NULL,&vs));
    CHECK("create_ps",ID3D11Device_CreatePixelShader(dev,ID3D10Blob_GetBufferPointer(ps_code),
        ID3D10Blob_GetBufferSize(ps_code),NULL,&ps));
    ID3D10Blob_Release(vs_code);ID3D10Blob_Release(ps_code);
    ID3D11DeviceContext_VSSetShader(ctx,vs,NULL,0);
    ID3D11DeviceContext_PSSetShader(ctx,ps,NULL,0);
    ID3D11DeviceContext_IASetPrimitiveTopology(ctx,D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    D3D11_VIEWPORT viewport={0,0,4,4,0,1};
    ID3D11DeviceContext_RSSetViewports(ctx,1,&viewport);
    D3D11_RASTERIZER_DESC raster={0};
    raster.FillMode=D3D11_FILL_SOLID;raster.CullMode=D3D11_CULL_NONE;raster.DepthClipEnable=TRUE;
    ID3D11RasterizerState *rs=NULL;
    CHECK("create_rasterizer",ID3D11Device_CreateRasterizerState(dev,&raster,&rs));
    ID3D11DeviceContext_RSSetState(ctx,rs);
    uint8_t rgba[64];
    for(unsigned i=0;i<16;++i) {rgba[i*4]=i%2?0:255;rgba[i*4+1]=i%2?255:0;rgba[i*4+2]=0;rgba[i*4+3]=255;}
    const uint8_t bc1[8]={0,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    const uint8_t bc2[16]={255,255,255,255,255,255,255,255,0,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    const uint8_t bc3[16]={255,0,0,0,0,0,0,0,0,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    if(sample(dev,ctx,target,rtv,staging,"sample_rgba8",DXGI_FORMAT_R8G8B8A8_UNORM,rgba,16)) return 1;
    if(sample(dev,ctx,target,rtv,staging,"sample_bc1",DXGI_FORMAT_BC1_UNORM,bc1,8)) return 1;
    if(sample(dev,ctx,target,rtv,staging,"sample_bc2",DXGI_FORMAT_BC2_UNORM,bc2,16)) return 1;
    if(sample(dev,ctx,target,rtv,staging,"sample_bc3",DXGI_FORMAT_BC3_UNORM,bc3,16)) return 1;
    ID3D11DeviceContext_ClearState(ctx);
    puts("offscreen_sequence=COMPLETE");
    if(isolated && visible_swapchain(dev,ctx)) return 1;
    ID3D11RasterizerState_Release(rs);ID3D11VertexShader_Release(vs);ID3D11PixelShader_Release(ps);
    ID3D11Texture2D_Release(staging);ID3D11RenderTargetView_Release(rtv);ID3D11Texture2D_Release(target);
    ID3D11DeviceContext_Release(ctx);ID3D11Device_Release(dev);FreeLibrary(module);
    puts("status=PASS");
    return 0;
}
