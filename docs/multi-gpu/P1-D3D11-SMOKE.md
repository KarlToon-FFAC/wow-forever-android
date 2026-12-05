# P1-B2: Windows ARM64 D3D11 guest smoke
目标：在与游戏相同的 Wine prefix、DXVK DLL、wrapper ICD、环境和 ABI 下测试 D3D11，不依赖魔兽资源/登录。当前交付独立 EXE 和构建产物，尚未接入启动器的 guest runner。
- 只请求 HARDWARE / D3D_FEATURE_LEVEL_11_0，不回退 WARP；报告实际 FL。
- 创建 4x4 RGBA8 render target；Clear 红色，CopyResource 到 staging，Map 后逐像素检查。
- 动态 D3DCompile（d3dcompiler_47.dll）编译 vs_5_0/ps_5_0；缺编译器时 status=PARTIAL、exit=2，保留 clear 证据，不能判 shader PASS。
- fullscreen triangle + Texture2D.Load，检查 RGBA8/BC1/BC2/BC3 红绿交替 16 个像素，format 不支持独立 SKIP_FORMAT；status=PASS 表示执行过的测试通过，要求每个 sample PASS 才能宣称相关格式覆盖。输出失败 HRESULT 或像素。未验证 BC4-7、sRGB、复杂 shader、多 draw、AHB/WSI。
- CI 使用既有锁定 SHA256 的 llvm-mingw，验证 PE machine=0xaa64，独立 artifact；不注入正式游戏、不替换任何 DXVK/Wine 文件。
- 真机开发验证：使用待测后端实际 guest 环境运行 WFP-D3D11-Smoke-arm64.exe，捕获 stdout/exit code、实际 d3d11.dll/dxgi.dll 路径与哈希、DXVK logs、ICD 和驱动指纹；设置外部 watchdog，禁止无限等待 Map。没有后端 runtime 和报告一致性校验前，不能把 EXE 的 PASS 写入 CapabilityEvidence 或放开候选后端。
- 先前 P1-B1 软件 Vulkan CI run 47495520289/job 145597639342，llvmpipe，transfer、RGBA8、BC1、BC2、BC3 均 PASS；不是 Android 真机。
- 麒麟9010仅双系统的 Android 侧。下一步独立 AHB import/present 及实际 guest runner/系统 wrapper 集成。无官方 release。
