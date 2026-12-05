# P1-A：真实系统 Vulkan 探针
本轮只验证 Android raw Vulkan，不加载 Wine/DXVK/Wrapper/Turnip。麒麟9010按双系统 Android 侧。
- 原生 PIE 作为 APK 自带 libwfp_vulkan_probe.so，直接从 nativeLibraryDir 执行，不从可写文件目录执行代码。没有 JNI/PluviaApp 初始化，无用户可选命令/参数；Android API29+。如果 ROM 禁止 exec/不提供 libvulkan，则报告失败，不绕过系统权限。
- 读取 loader API 与 physical API（分别报告）、单物理 GPU vendor/device/driver/cache UUID、features、扩展、BC1-7 UNORM/SRGB/SNORM 格式 flags、queue/memory/limits。多物理 GPU 不猜测，明确 fail；CPU software GPU fail。
- 创建真实 Vulkan graphics device、buffer、coherent memory、command pool，GPU fill 4096 字节，transfer-to-host barrier、fence 3 秒和 CPU 全量 readback；PASS 不是 shader/BCn/present 证明。缺 coherent memory 不代表 GPU 绝对不可用，本探针保守 fail。
- 进程 15 秒超时 kill；JNI/原生崩溃不会直接杀死启动器。独立进程不能解决整个系统 GPU reset/hang；没有后台持续任务。日志仅 stdout 的有限 key=value 字段（128KiB 解析上限），不采集账号、文件路径或序列号。失败保留已有合法字段；异常输出不放行。
- 进入启动器“GPU 诊断”→“测试真实系统 Vulkan”→复制报告。报告包含 raw evidence 并更新诊断门槛说明，但候选后端继续 blocked。没有写入持久化 launch evidence。
- 编译：ANDROID_HOME 指向已安装 SDK，bash tools/build-gpu-probe.sh，然后执行原项目构建；NDK 27.3.13750724。验证工作流只生成测试 artifact，不发布 release，不覆盖正式分支。
- 后续 P1-B：Vulkan shader/BCn 采样 readback、AHB import/present、guest D3D11 FL11_0 smoke、实际 wrapper+Wine 路径。P2 Mali 组件；P3 Maleoon 根据真机 API 及 features 选择 DXVK。不得凭本报告宣称运行成功。
- 验收：真实设备分别执行探针三次并对照驱动信息；失败/超时/进程退出时 launcher 仍可使用；对 Adreno 740 做回归；完整 Android 构建和 APK 中 probe ELF/ABI/执行验证。Android 真机仍需测试。

## 本轮离线证据
本地使用 kotlinc 和 java -jar 实际运行 RawVulkanSmoke（23 checks passed），核心 blob 49f77db6ce317bea970d2978afdf0d2f1f6956f2、解析器 blob 00032d8a1be0dcd7e9a9c5f7944a3aa70e812e3a 与 GitHub 一致；复现 bash tools/test-raw-vulkan.sh。测试的是合成报告/策略，未执行 Vulkan 原生探针。包括 1.2.231 精确解码、两个候选不放行、错误/崩溃/截断/重复/超大报告、保留失败 stage 和已知属性、Adreno legacy 策略。JNI/Android 进程管理和 APK 仍以 CI 与实际手机为准。
CI 首次验证 run 47494730883（提交 246ae38），本记录写入时仍在运行。诊断 artifact 使用现有应用 ID 和 debug 签名；不要覆盖日常使用的正式版本，优先安装到待适配的另一台手机。无新 release。
