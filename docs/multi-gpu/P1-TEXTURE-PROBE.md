# P1-B1: Shader / BCn 实际采样测试
基线 bc9955f。仍使用 Android stock loader、独立 ARM64 PIE；不安装第三方驱动、不放开游戏启动。
- GLSL 450 / SPIR-V Vulkan 1.0 compute，4x4 texelFetch -> SSBO packed RGBA8 -> fence -> 16 个像素逐个对比。基准红/绿交替。
- RGBA8 UNORM 原生基线；BC1 RGBA、BC2、BC3 各一个 4x4 block，RGB565 红绿端点、交替索引，BC2/3 alpha 255。实际验证上传、image layout、采样、descriptor、compute pipeline、GPU 写回与同步。不是只枚举 feature。
- format sampled+transfer-dst、image-format-properties、textureCompressionBC、compute queue 为先决条件。缺能力则 SKIP_FORMAT/SKIP_FEATURE/SKIP_QUEUE；失败输出阶段、VkResult、首个不匹配像素并结束子进程；后续未执行样本为 UNKNOWN。旧报告仍可解析。原生 transfer PASS 与 sample 状态独立记录，发生执行失败总状态 FAIL。原生 PASS 不等于纹理全 PASS、DXVK FL11_0 或呈现 PASS。
- BC4/5/6/7 仍只有 format flags，未实际采样；sRGB、插值、mipmap、多图层、复杂 shader、graphics pipeline、AHardwareBuffer import/present 留待后续。所有 BCn 结果是 raw GPU 能力，不代表 wrapper 软件解码是否可用。
- 编译脚本使用 glslangValidator 生成 C header；Android NDK 构建及 APK 校验沿用 P1-A。新增 Linux Mesa lavapipe 软件 Vulkan 实际执行 CI，编译宏 WFP_HOST_TEST 仅用于 host，报告 scope=host-software-test 且 Android parser 拒绝。host CI 验证 shader/测试向量/同步，不是 Mali/Maleoon 真机证据。
- 诊断界面可复制采样结果；候选后端保持 blocked。真机仍需测试，尤其麒麟9010双系统 Android 侧 Vulkan 1.2。
