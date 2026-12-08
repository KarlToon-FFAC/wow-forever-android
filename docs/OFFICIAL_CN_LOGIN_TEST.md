# 国服官方战网登录实验（P0）
基线 562a5812702f1128ea3761fb82c74818adc99473（feat/portrait-handheld）。独立预发布，不合并正式分支。

## 边界
- 两种登录使用同一 Android 应用、wow_forever 容器、G: 游戏根目录、Wow-ARM64.exe、原 GPU/分辨率/性能/触控/插件/角色布局。保留原浏览器及原直接登录配置。只有官方模式改变启动命令。官方战网自行管理登录凭据；不复制 WebView cookie/token，不依赖 WeHavePhones。
- 浏览器登录继续使用原 Proton 11.0-90624 ARM64EC；官方战网登录单独选择 GameNative Proton 11.0-3 ARM64EC（2026-12-03 release，源码 commit 4e69a3f34c9346413f864108fe83e39688c3ca04），其构建脚本包含 GameNative/proton-wine PR #122 的跨进程 Vulkan readback、Android X11 窗口层级补丁及 ARM64EC syscall 修复。两种登录共用同一个 wow_forever 容器、同一个 .wine prefix、G: 游戏根目录、Wow-ARM64.exe、DXVK 与 FEXCore 2609；只按登录模式切换 wineVersion，不创建第二个容器。官方运行时的 i386 补充包由同一 11.0-3 WCP 生成，只补缺失文件，不覆盖现有 prefix 文件。由于旧 prefix 中已有的 90624 内置 DLL 不会被覆盖，11.0-3 与 prefix 内置 DLL 的版本一致性仍需实机验证。
- 按需 HTTPS 下载国服官方安装器，检查大小与 PE 文件头、缓存私有目录。Windows 安装器及登录/MFA 由用户完成。安装器不进行魔兽安装。
- ARM64 helper 通过 Windows 官方 Agent 本地接口登记 G:，只 GET /agent、GET /game/wowf、POST /register，拒绝覆盖不明已有安装，校验 HTTP/业务错误、登记路径，失败停止，无安装/更新/修复/卸载回退。公开 macOS Agent 资料：https://us.forums.blizzard.com/en/wow/t/2395842 。国服 Windows Agent 的 register 行为未经实机验证。
- 复用 WeHavePhones 公开国服安装器地址及启动参数思路，不引用其运行时或已安装数据。参考 https://github.com/ashmerra/wehavephones 。官方战网本身可能修改/更新游戏数据，非只读沙箱；不自动点击 Play，不自动卸载或更新游戏，不关闭官方服务以强制登录。
- 原容器的 target executable 仍然为 Wow-ARM64.exe，官方 helper 监测是否出现 ARM64 游戏进程并记录；若发现单独 x64 Wow.exe，提示退出而非继续游戏。不替换原游戏程序、认证或反作弊逻辑。

## 手机验收
0. 备份 WTF、Interface、.build.info；停止原游戏。不删除原 APP，不卸载游戏。使用同 package 签名覆盖（失败则停止，不能卸载原版）。解除版本锁定，确认 CN。
1. 启动器的「登录方式」切换到官方国服战网，然后点击「官方战网登录」；按需恢复 32 位组件并下载国服安装器。
2. 首次安装按官方窗口提示完成；若战网安装后自动打开，登录账号后退出战网，再次点击官方登录（同一容器继续）。无需输入新游戏路径。
3. helper 自动尝试登记 G:；成功后打开 wowf 游戏页。若登记失败，停止并导出诊断；禁止点击游戏安装/卸载或使用会卡死的文件选择器。官方 UI 若要求大量下载，取消。
4. 手动确认官方 Play（必须显示 ARM64），选择角色，观察是否出现 243。游戏画面、竖屏布局与原模式比较。退出后切回原登录方式，验证无需重新配置。
5. 正常返回启动器后，日志在 Download/WoWForever/logs/official-bnet.log、official-bnet-helper.log、official-bnet-Connection.log，失败时发这三份。若日志尚未导出，可再返回启动器；发送前删除账号或其他敏感字段。
6. 第一次启动官方战网仍需手工完成安装/MFA，可能需二次启动；未实现自动 Play、自动登录凭据转移、官方进程自动关闭或自动跨账号识别。Agent 登记、32 位组件恢复、输入和游戏生命周期都需实机验证，不能保证解决 243。

## P0 修订 2：旧 prefix 的 32 位组件恢复
VC1090 的准备失败发生于 Wine 启动之前，原日志只在准备完成后生成。CI 证明补充包包含 1012 个 i386 runtime 条目及 49 个 prefix PE 文件。旧容器的 syswow64 缺少 ContainerManager 创建新 prefix 时从 i386-windows 补齐的内置库，这是目前的首要假设，手机端未证实。修订版增加幂等的缺失库补齐、不替换已有文件，校验 4 个核心 DLL 的 PE machine=0x014c，真实构建包预检与两个 JVM 回归测试。任何准备失败都在 official-bnet.log 记录准备开始、解压计数、关键文件长度/架构和异常。保留 VC1090 已恢复的组件，覆盖安装后无需清除缓存或游戏文件。若再次失败只需先提交 official-bnet.log；后两个日志仅在 Wine/helper/游戏实际运行后才可能生成。

## P0 修订 3：安装器生命周期与临时桌面
VC1091 实机日志已确认 syswow64 从12到1023个文件，核心4个 DLL 架构通过，安装器下载正常，ARM64 helper 已运行。但截图显示 helper 判定战网未安装；旧代码未记录 bootstrapper exit code，也未等待其可能派生的子进程，无法确认是 32-bit 执行失败还是异步安装未完成。修订版仅在官方战网未安装时使用 1280x800 临时横屏桌面，仍用同一容器，不写回游戏分辨率或 portraitMode。安装阶段记录 i386 cmd.exe PE machine/等待结果/退出码、安装器 PE machine/退出码/耗时、安装相关进程计数，启动子进程后给45秒发现窗口或安装完成的宽限，总限时20分钟。仅首次安装启用 Wine process/seh 调试日志。首次安装结束后退出并重新启动，恢复原游戏画面。已安装战网的竖屏登录显示优化仍需单独实机验证。禁止在安装阶段点击游戏安装或开始游戏。日志仍为 official-bnet.log、official-bnet-helper.log、last-run.log；helper 保留阶段历史。未引入新兼容层，不删除游戏或用户数据。

## P0 修订 4：恢复原先配置的 FEXCore 2609-0
VC1092 手机探针 cmd.exe PE=332，退出 3221225781（0xc0000135），Wine 报 wow:load_64bit_module failed to load dll。32 位库完整，故障位于 64 位 WoW64 模块加载。仓库默认 FEXCore，容器指定 2609-0，Bionic 启动时 HODLL=libwow64fex.dll；APK 没有 fexcore/ 对应资产，旧 extractEmulatorsDlls 未检查返回值即写入 appliedFexcoreVersion。此为最强假设，具体缺失模块仍待探针验证。使用 GameNative 官方 manifest 中 FEXCore 2609-0 的下载地址 https://downloads.gamenative.app/FEXCore-2609.wcp，CI 只提取白名单 DLL/可选 ARM64 Unix 模块并校验架构、记录源包及文件 SHA256（上游 manifest 没有固定哈希，不声称已独立验证发布者签名）。仅官方模式补齐原配置组件，不换模拟器、不覆盖不一致的原文件、不复制或删除游戏资源。新增 helper 对四个 64 位模块和 HODLL 的可见性诊断、Wine loaddll/wow 诊断；32 位探针仍为硬门禁。CI 预检、实机 32 位执行和战网安装仍需通过。

## 修订 5：WHP 源码移植
详见 [WHP 源码移植记录](WHP_OFFICIAL_LOGIN_PORT.md)。VC1093 构建失败，不发布；此版继续原运行时并使用真实 WHP AgentPipe/Java 协议客户端。上游 /register 扩展尚待实机验证。


## 2026-12-07：官方战网绘制运行时 A/B
- 官方模式选择独立目录 `proton-11.0-3-arm64ec`，来自 GameNative 发布 `proton-11.0-3-20261203`，SHA256 `c4be4fd1e883ee67b4a73fecc1fbc6e74d96e8869e2d4ed8febad092121d8a78`；源码提交 `4e69a3f34c9346413f864108fe83e39688c3ca04`。上游构建脚本确认包含 PR #122 的 `dlls_win32u_vulkan_c_other_process_readback.patch`、`dlls_winex11_drv_init_c.patch` 与 ARM64EC copyable syscall patch。
- 浏览器登录仍选择原 `proton-11.0-90624-arm64ec`，不删除旧 runtime。官方模式只切换容器的 Wine runtime 版本，继续使用同一容器与 .wine prefix；官方模式 32 位补充包来自 11.0-3 自身，已有 prefix 文件不覆盖。旧 prefix DLL 与新 runtime 的混合兼容性是本轮明确测试项。
- 安装新版 APK 时覆盖安装，不卸载旧 APK、不清理容器、不清理游戏目录。先测官方模式：战网窗口是否正常绘制、输入是否可用、登录是否完成；不要点击魔兽安装/更新/修复/卸载。再切回浏览器模式，确认旧登录仍可启动。
- 若仍为空白/重复齿轮，退出并导出 `official-bnet.log`、`official-bnet-helper.log`、`last-run.log`；同时记录手机型号、Android 版本、GPU/驱动名称、官方模式首次/二次启动结果。此 APK 只验证上游补丁是否适配本机，不预先宣称 2800、243 或 CEF 故障已解决。


## 2026-12-08：71309 国服同版本客户端清单校验（候选修复）
- 保留当前官方战网登录、WHP/Proton/FEX/GPU 运行时和现有游戏目录；不改 BGS Challenge、账号凭据、平台身份或认证协议。
- CN 版本表和 CDN 表必须都命中 CN 行；缺失时不再回退 US/第一行，避免把国际服 Build/CDN 元数据与国服客户端混用。
- 版本检查同时比较 Build Key 与 CDN Key。新增「校验修复客户端」入口：重新读取官方 CN patch metadata，要求官方版本与本机版本一致，再按官方 install manifest 校验 ARM64 客户端文件，只下载 MD5 不匹配的文件；要求 manifest 必须包含 Wow-ARM64.exe。
- 修复不会卸载游戏，不重置 WTF、Interface 或 Data 游戏资源。Data/config 与索引按官方 manifest 更新；客户端文件仅修复不匹配项。
- 测试：保持 CN、1.60.1.71309；覆盖安装 APK 后点击「校验修复客户端」，等待日志显示 matched/need repair 数量，再按原来的官方战网登录方式进入角色。若官方版本已变化，先正常更新，不要回退 71139。
- 若 manifest 校验后仍返回 243，说明本修复没有解决 Realm authentication；请提供 Download/WoWForever/logs/repair-client.log 与最新 official-bnet-Connection.log（分享前遮盖账号、Token 和私人 IP）。不要更改认证、反作弊或设备身份参数。
