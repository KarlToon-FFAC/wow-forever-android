# 多 GPU 后端适配：需求与执行索引
日期：2026-12-05。基线：feat/portrait-handheld @ 4c89c2f43db6d791bad6017db4a187ee17c113cd。
目标：同一 APK 支持原有 Adreno、天玑 Mali/Immortalis 和麒麟9010 Maleoon 910；保留竖屏、输入、插件、国服登录、账号及游戏文件。
麒麟9010为用户的双系统设备，本项目仅面向能运行 Android APK 的系统侧；HarmonyOS NEXT/HAP 原生移植不在范围内。仍须实测 ARM64 native、子进程、共享内存和 Vulkan，APK 能安装不等于兼容。
天玑具体型号待采集；不将某个 Mali-G615/G720 测试外推到所有天玑。禁止把 Maleoon 当 Mali 或加载 Turnip/PanVK 到 Maleoon。

## 交付阶段
- P0：研究、架构、分类/后端契约/能力门槛、启动保护、单元测试（本分支第一阶段）；保留 Adreno 已有路径。
- P1：独立系统 Vulkan probe，D3D11 ARM64 smoke test、X11/AHB present；Mali stock wrapper + BCn 修补；真正验证后才开放实验启动。
- P2：麒麟9010 stock wrapper，依据 raw Vulkan 1.2/1.3、实际功能选择 DXVK，比较兼容层；不得冒充 Vulkan 1.3。
- P3：Mali PanVK 与 MaliBridge 对比，按 kernel uAPI 和硬件白名单启用；Maleoon 独立 stock 路径。
- P4：进入世界、性能、竖屏、回退、签名组件与发布。

文档：[证据矩阵](RESEARCH.md)、[架构与接口](DESIGN.md)、[验证任务](VALIDATION.md)。
P0 不是非 Adreno 游戏可运行声明，不修改正式分支，不默认下载/安装新驱动。