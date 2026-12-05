# 多 GPU 架构详细设计 V0.1
## 现状与切入点（基线 4c89c2f）
WoWForeverScreen.kt GpuProfile.detect 把非8xx默认归为 a7xx；DriverCatalog.candidates 未知 family 回退 a7xx、current 可复用旧 driver 名；prepareLaunch 安装两个 Turnip 包、固定 DXVK；containerConfig 固定 Wrapper、TU_DEBUG、Mesa/Freedreno env。ContainerUtils 有非 Adreno Wrapper-gamenative 但 WoW 专用配置覆盖它。
GPUInformation.java EGL 缓存及 JNI Vulkan 查询；getVulkanVersion 注释有设备 crash。GPUHelper.vkGetApiVersionSafe 未完成/异常会返回 1.3，不能当真实证据。XServerScreen.extractGraphicsDriverFiles/setupXEnvironment 设置 wrapper ICD、WRAPPER_VK_VERSION、BCn、GPU spoof、DXVK env；BionicProgramLauncherComponent.execGuestProgram 最终合并 overlay/env；VulkanRenderer native 是 Android compositor，非 guest D3D11 Vulkan。逐层分离。

## 架构
DeviceIdentity (renderer/vendor/SoC/sdk/ABI) -> GpuFamily classifier -> BackendCatalog -> CapabilityEvidence -> BackendResolver -> LaunchDecision -> LaunchPlan -> Runtime installer -> XServer guest setup -> final env policy -> Wine/DXVK -> Wrapper/ICD -> raw GPU；Android compositor 单独 probe。
Identity 不能代替 capability，GL renderer 优先，Maleoon/Mali/Immortalis/Adreno token 明确；SoC 只辅助，冲突 fail closed；unknown 不回退 Turnip。GPU family 与 driver package 类型、transport、DXVK ABI、compat layer、presentation mode 独立。
P0 实现纯 Kotlin catalog/resolver/gates、launcher 分类与阻断、Android package-manager 声明信息（仅 hint），保持 Adreno 7xx/8xx原路径/参数/分辨率/驱动管理；系统后端均为候选，不提供启动按钮绕过。Adreno 6xx/A12/不明 GPU 不作为已验证的 7xx。GPU 分类冲突时阻断。只在用户授权 Android 系统侧运行。

## Backend manifest contract
id stable; family set; transport: ADRENOTOOLS/ANDROID_SYSTEM/PANVK_KBASE/BRIDGE; guest wrapper id+sha+license+ABI; guest DXVK id+sha+PE machine+source revision; required raw/guest API/features/formats; implemented compat transforms; compositor path (AHB or verified copy); env allowlist/denylist; GPU/kernel/firmware match; evidence level+test log; enable gate; last-known-good fingerprint.
首批：ADRENO_TURNIP_7XX/8XX stable legacy；MALI_SYSTEM candidate（stock/pinned wrapper/BCn variant）；MALI_PANVK candidate（Mali-only kernel allowlist）；MALEOON_SYSTEM candidate（stock driver；DXVK 1.2-compatible variant 未确定）；MALI_BRIDGE research only。候选不是已安装驱动。
P0 typed metadata 不代表可部署 package，future installer 要校验 sha、签名/manifest、路径穿越、PE machine 0xaa64（ARM64）/明确 ARM64EC 配对、ELF ABI，原子 staging+rollback，独立 profile key/cache/prefix；不删除现有数据或全局修改 Config.wtf。签名规则更新不能自动跨 GPU family、提升未验证候选的级别。

## Capability probe P1
四个 scope：Android raw (isolated process, system libvulkan loader)，guest wrapper，actual D3D11 DLL+Wine，Android compositor。记录 raw physical apiVersion（不是 instance loader）、vendor/device/driver/UUID、queue、extensions、VkPhysicalDeviceFeatures2 chains、BC1-7 format usage、limits、memory heaps、external memory/AHB/FD sync、surface/present；真实 create device graphics queue、submit/fence、纹理采样 readback，区分 UNKNOWN/UNSUPPORTED/PASS；超时/崩溃 fail closed、设备层不能伪造成功。PackageManager feature 只用于显示，不用于通过 gate。
D3D11 FL11_0 smoke：ARM64 cube、depth/stencil、geometry/transform feedback、multiDrawIndirect、BC1-7 texture readback、large shader、descriptor/robustness/null descriptors、timeline/dynamicRendering/synchronization2、swapchain、resize/background/resume。以实际选定 DXVK build 的 requirements 为准，raw 缺失只能由有真实测试的兼容实现补足；不能只报告 extension/feature bit。
9010 原始 1.2.231 案例：先 stock probe、native renderer、guest Vulkan1.2 + D3D11 old ARM64 build 研究；不强制 WRAPPER_VK_VERSION=1.3，不能全局改 DXVK；若无法达到 FL11_0 则停止。桥接不是默认路径。禁止加载 Mali kbase driver 到 Maleoon。

## launch/config/env contract P1+
LaunchPlan 生成 container fields 与锁定 package ids，按后端分开装组件；Adreno 原始值照旧。Mali/Maleoon system 禁止 adrenotools hooks/TU_DEBUG/FD_DEV_FEATURES/driver spoof/旧 ICD，清理 inherited overlays 后再设实际 wrapper ICD 与日志（包括最终 Bionic merge）；不要删除系统 Vulkan 所需路径，不能把 Android loader 当 desktop ICD。P0 仅定义冲突 key 与策略，不接入最终 guest env，避免假称适配。
Mali BCn 候选 A: pinned wrapper+DXVK legacy calls patch；B: wrapper/layer 覆盖 core/KHR format/copy2；比较 CPU/GPU decode 与 cache，精确记录 cache bytes，避免 double decode。Shader workaround 仅经 A/B 证明的 build/profile 使用。AHB external memory importer 与 fallback copy 分开评估，禁用 LSFG 直到 raw/guest/present 验证。
Fallback 顺序同 family 同 ABI verified package；显式切换，不能 silently 回退 Adreno、不能自动重启崩溃循环。每次启动记录 plan fingerprint、stage、VkResult、logs、first frame；不采集账号/凭证/角色名。恢复上次已知好配置，旧驱动不删除。用户可导出脱敏报告。

## 实现边界
P0 gate 只允许原有明确 Adreno 7/8 路径；非 Adreno 无真实 raw/guest/present evidence，无可部署签名包，故明确阻断。即使将来测试证据 PASS，仍需实现并审查 runtime installer 和 env/presentation 接入方可放行；不得仅翻一个布尔值。后续每一阶段独立 PR 和真机证据。