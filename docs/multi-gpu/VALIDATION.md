# 调研执行任务与验收
每条证据记录 repo@commit、源文件/issue、设备型号（非个人标识）、SoC、GPU、OS/Android API、driver fingerprint、APK build、WoW build/region、resolution、DXVK/wrapper hashes、raw vs guest capabilities、result/log/screenshot。

## P0 regression
- 纯 JVM classifier/resolver: Adreno740/830/840；Mali G615/G720/Immortalis；Maleoon910/Kirin9010；blank/unknown/software; 冲突；不可从 MediaTek SoC 推断 GPU；不允许非 Adreno 选择 Turnip。
- raw hint 1.3 不等于真实 probe；raw1.2 vs DXVK2.4.1；缺 probe/失败/ABI/package/present 不得放行；候选不因人工选择而允许；环境冲突审计；保留旧 Adreno profile。
- Android assemble + unit tests；记录实际执行命令与退出码；未运行标记未验证。

## P1/P2 分阶段矩阵
0 Android arm64 ABI、native linker、Wine 子进程、Unix socket、shared memory、可读写测试目录；9010 双系统仅 Android 侧。收集 adb shell getprop ro.product.model/ro.build.version.sdk/ro.soc.model（不采集序列号/账户），PackageManager Vulkan hints 仅供参考。
1 raw Vulkan instance/physical/device/queue/fence/format sample readback；isolated probe crash/timeout; 导出 JSON。
2 guest wrapper Vulkan probe（同生产 Wine/ICD 环境）、DXVK ARM64 FL11_0 D3D11 cube/BCn/multidraw/large shader；核对 PE/DLL 与 actual logs，验证功能而不是伪造 capability。
3 compositor AHB import/present/resize/portrait/background；记录 frame checksum 和 synchronization，copy fallback 单独测。
4 登录/角色选择/进入世界；至少3次冷启动，30分钟实际任务（野外、城内、人多、战斗、切图），记录 crash/黑屏/纹理、p50/p95/p99 frametime、1% low、peak RSS/thermal；无账户自动化，不打包游戏文件。
5 骁龙现有设备同版本同配置配对复测；冻结1152竖屏、画质、视野、插件、控制与性能统计，>=3 runs；不得退化输入/IME/插件/国服登录。非 Adreno 首阶段 landscape/720p smoke 后切1152竖屏。
6 rollback 注入：组件缺失/坏 hash/错误 ABI、不同 GPU driver、probe 超时、shader fail、device lost、断电后 staging 恢复；保留原账号、WTF、addons、CASC 数据。日志脱敏。

## 优先级/门槛
Mali 先 G615/G720 stock 路径，实际用户天玑型号待采样；麒麟9010 并行先 raw probe。DXVK2.4.1 不能假设可用在 1.2；老 DXVK ARM64 build 未验证则保持 blocked。PanVK/bridge 后置。只有 E4 且回归通过才能考虑默认启用；本次 P0 不产出宣称兼容的 APK。
