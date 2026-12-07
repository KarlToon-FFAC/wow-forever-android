# WeHavePhones 源码移植记录（国服官方登录）

上游锁定：ashmerra/wehavephones @ ebf46cf05434b5a25fb47afe4099fa96dcf31145，MIT 许可证见 THIRD_PARTY_WHP_LICENSE.txt。基线：官方登录 VC1093 尝试（构建失败，未发布）。

## 直接移植
- BattleNetAgentApi / BattleNetAgentClient：保留上游 HTTP、端口、token、Agent 回包解析。新增 registerExisting 单次登记接口，避免非幂等操作的自动重试。
- BattleNetProductDb / WowFlavor / WowInstallLocation：使用上游 protobuf 解析及产品、路径识别，读取但不写入 Agent 数据库。仅将 normalize 改为 public。
- WeHavePhonesBnetConfig / WeHavePhonesLaunchPlan：首次登录偏好种子及 installerBat、openFlags 使用上游实现。上游 runtime profile 原样保留为参考资产，仅读取 bnetFlags，不应用其 Proton/DLL/驱动。
- AgentPipe C 源码：原样移植，在 CI 中用现有 llvm-mingw 编译 ARM64 版本。Android 的 Agent 客户端通过该 pipe 与 Wine 内 Agent 通信，取代自研 WinHTTP/JSON 实现。
- 官方 ARM64 helper 只负责已有容器中的进程生命周期、安装器诊断、AgentPipe 启动及关闭、等待登记结果、启动战网页面；不再实现 Agent HTTP 协议。Java worker 与本次会话的随机标识绑定，返回启动器后取消。日志不记录 Agent token、响应体或 pipe 密钥。

## 适配边界
原 WHP 完整 BattleNetManager、BattleNetAgentJobs、OneButtonLauncher 和 RuntimeApplier 依赖其 Activity、容器与 GUI，不能直接替换本项目。保留竖屏版安装器缓存/下载、会话管理与 ARM64 游戏渲染。移植已用到的纯 Java/C 逻辑，其余 UI/进程控制由本项目适配。游戏 Play 暂时由用户确认，未移植完整自动点击和 launch ladder。

登记已有 CN wowf 的 POST /register 是先前本项目 WHP fork 的扩展，不是 upstream 原生已有游戏定位功能，尚待国服 Agent 实测。安全门禁：只允许读取 /agent、/game/wowf、product.db 以及一次 /register；已有其他 wowf 路径立即停止；要求 product.db 路径确认；不自动安装、更新、修复、卸载，不覆盖其他游戏登记。官方战网自身可能修改共享文件。

## 运行时前置条件
VC1092 实机 32 位 cmd.exe 退出 0xc0000135，原配置 FEXCore 2609-0 是当时的最强假设，现已通过原定 FEXCore 2609-0 补充资产和 32 位 cmd.exe 探针。官方战网绘制 A/B 不更换 FEXCore：浏览器登录仍用原 Proton 11.0-90624；官方模式选择 GameNative Proton 11.0-3 ARM64EC（release proton-11.0-3-20261203，源码 commit 4e69a3f34c9346413f864108fe83e39688c3ca04，WCP SHA256 c4be4fd1e883ee67b4a73fecc1fbc6e74d96e8869e2d4ed8febad092121d8a78）。该构建脚本包含 PR #122 的跨进程 Vulkan readback、Android X11 窗口层级补丁和 ARM64EC syscall patch。官方 32 位补充包由同一 11.0-3 WCP 生成，避免把 90624 runtime 的 i386 文件混入新 runtime；补齐 prefix 时只写缺失文件，不覆盖现有 DLL。两种模式仍共用同一个 wow_forever 容器与 .wine prefix、G: 游戏数据、DXVK 和 FEXCore 2609-0，不创建第二容器。现有 prefix 中已存在的 90624 syswow64 文件不会被覆盖，因此其与 11.0-3 runtime 的兼容性是本轮实机验证风险，不能宣称已解决。

## 验收
CI 编译 ARM64 helper、AgentPipe、检查补充组件及固定哈希、运行 JVM/Python 回归。手机覆盖升级，不清理 Data、容器或配置；首装横屏 1280x800，先通过 32 位执行探针；安装战网后重启，AgentPipe 登记并确认 G:，通过官方 Play 启动原 Wow-ARM64.exe。原登录方式回归。日志 official-bnet.log、official-bnet-helper.log、last-run.log。未实机验证，不保证解决 243。

## VC1095 构建修复
VC1094 Actions 失败在固定 SHA256 的 FEXCore WCP 解析：aarch64-unix/ 与 system32/ 存在同名 ELF，旧版用 basename 去重误拒绝 system32/libarm64ecfex.so。修订按完整归档路径读取四个 canonical 文件，验证别名的文件内容或链接目标白名单，不解包任意路径，不跟随外部链接；将已验证的 canonical ELF 复制至原包声明的 system32 别名位置，保留既有文件。增加普通文件、符号链接、硬链接、错误链接、重复 canonical 测试。旧预发布清理使用本次请求时的明确 release ID/tag 白名单，只有新 APK 发布成功后执行，只删除 prerelease release 和附件，保留 tags/commits/正式 release；不自动清理未来版本。

## VC1096 构建修复
VC1095 真包目录清单确认 system32/lib{arm64ec,wow64}fex.so 各 18344 字节，aarch64-unix/ 同名各 113184 字节，均普通文件；上次假设为别名且强制内容相等错误。现在严格保留完整路径及独立哈希，固定源包 SHA256、六文件完整性及已知大小、PE/ELF 架构校验仍在；不解引用任何归档链接。Android 按完整路径恢复六文件，已有不一致文件拒绝覆盖。测试 fixture 复现真实目录、大小、不同 payload 及两种 PE machine，覆盖缺失、链接、重复、错误架构。将真实包预检提前到 SDK 和 Proton 重打包之前。此前 16 个 prerelease 的发布后清理保留。实际 APK 尚需 CI 验证；不更换游戏运行环境。

## VC1097 实机反馈与下一步
VC1096 32位 cmd exit=0，官方安装器 exit=0 (127336ms)，已安装；AgentPipe hello 正常，POST /register HTTP200/error2800 连续两次；尚未启动 WoW。用户报告战网空白重复齿轮、重启竖屏弹窗模糊、退出后崩溃，last-run.log 无明确 Android 崩溃堆栈。现改为已安装但未登记也使用独立1280x800横屏桌面，实验性使用 GL XServer 显示后端（不是更换游戏 GPU/Proton），仅真正 WoW 窗口触发游戏映射回调；登记成功后返回启动器再进入原画面/渲染器。失败不强制退出，打开战网供登录/界面检查，警告勿安装/更新/卸载。既有 G: 路径报2800，试验同一目录的具名 C:\wow-official\existing-game 符号链接，Android isSameFile + Wine 可见性预检，不复制、覆盖或删除游戏，冲突保留；只发送一次 register，Agent DB 路径必须匹配已验证路径，不写 DB。记录游戏元数据存在性和 Agent 日志关键词计数（不导出原始 token/路径）。2800 原因仍未证实，C: 路径可能仍被拒；GL 显示和退出行为需要手机验证，已登记后战网 UI 的动态竖屏切换仍未完成。正式分支不变。

## 下一版：修复 VC1097 启动遮罩回归
实机 official-bnet.log 显示 FEX 与安装仍正常、具名 C: 映射验证成功、Agent hello 成功、具名 C: 登记仍连续返回2800；helper 未出现启动战网命令记录，停在登记失败后的模态提示；last-run.log 末尾 X connection broken，不能据此认定游戏崩溃。VC1097 的 onMapWindow 将官方非游戏窗口排除后未单独 ClearBootingSplash，MainViewModel 的清除遮罩仍依赖该回调，阻挡用户操作。修复：官方会话 environment.startEnvironmentComponents 返回后立即发 ClearBootingSplash，官方应用窗口 map 时也清除；真实游戏窗口识别不放宽，原模式不变。暂时停止未登记时自动 POST/register，不再显示2800模态弹窗，直接进入上游战网 bat（无 wowf 跳转），记录启动命令和 Battle.net 进程可见性；已有登记走原只读确认流程。沿用同容器/临时横屏/GL 实验显示，未完成登记不要点击安装、更新、卸载。保留原具名目录映射，不删除游戏或重装战网。仅解决启动遮罩、隔离 UI；2800 根因、战网 CEF 显示和真正游戏启动尚未通过实机。