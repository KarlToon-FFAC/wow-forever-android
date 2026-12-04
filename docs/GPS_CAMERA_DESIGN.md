# 竖屏 GPS 导航 — 技术设计

V0.1 把插件放在 `experimental/`、默认隐藏，并禁止插件开关自动奔跑。那些约束已作废。

## 安装
源文件在 `app/src/main/assets/bundled-addons/WFP_NavigationAssist/`。`NavigationAssistAddon` 在 `prepareLaunch` 里按 `GamepadCursorFixAddon` 的方式整目录覆盖到 `Interface/AddOns/WFP_NavigationAssist`：删掉包内没有的旧文件和 `.toc.disabled`，不触碰 WTF 里的 SavedVariables，也不改其他插件。AzerothGPS 不在包内。

`experimental/addons/WFP_NavigationAssist/` 只保留说明，避免第二份 Lua。几何测试读取 APK 资源里的 `Geometry.lua`。

## 默认开启
插件加载时 HUD 显示，状态为提示（ADVISORY）。`/reload` 会重新执行加载，因此 HUD 再次出现。`/wfpnav off` 只在本次会话隐藏。提示模式只读路线并显示转向，不跑、不转镜头。没有诊断探针，也没有单独的“实验”开关。

## 控件按钮
`Binding.NAVIGATION_AUTO_RUN`（界面文字「导航自动奔跑」，按钮短标签「导航」）属于额外功能，出现在屏幕控件、转盘槽和实体控制器的绑定对话框里，不会进入键盘绑定列表。按下只在 `InputControlsView`、`PhysicalControllerHandler` 和 `RadialMenuCoordinator` 里被消费，不作为按键送进游戏。

这次按下要变成游戏内的硬件点击，`ToggleAutoRun` 才能过受保护检查。插件用 `SetOverrideBindingClick` 把 `ALT-CTRL-SHIFT-F12` 指到屏幕外的 `WFP_NavAssistToggle`。这个组合键不在动作条插件占用的备用键里，也不写入玩家的按键设置，玩家不需要、也不应该去按它。启动器只在控件功能被按下时点按该组合（已按住的修饰键不会被松开）。

## 自动奔跑
点击处理里先用 `Geometry.mayStart` 判断。不能开始时 HUD 和聊天都写出原因，不调用自动奔跑。可以开始时：

1. 若 `IsAutoRunActive` 已表明目标状态，就不再拨动。
2. 否则 `pcall(ToggleAutoRun)`。
3. 若该调用抛错，向插件目录追加一行 `nav-request.txt`。启动器约每 100ms 读一次，按行数点按 Num Lock（本客户端已有的自动奔跑键），单次最多 4 下，然后删掉文件。

停止走同一条路径，并立刻退出跟随，不再发送 `FlipCameraYaw`。战斗、死亡、离世界事件不等到下一拍。HUD 标题改为「已停止」并带上原因。

`nav-request.txt` 不在 APK 包内。下次启动安装会清掉上次残留，避免一进游戏就误触 Num Lock。

## 跟随与失效
跟随中用 `Geometry.followAbort`。除路线本身的失败原因外，还包括换图或换层、手柄转向 CVar 变化、鼠标视角、外部大幅转向、两秒内位移不足、转角过大，以及启动后两秒仍几乎没速度。镜头命令有界（±15 度），第一次响应用来学习镜头与朝向的符号；没有可解释的响应就停止。

采样 4Hz。HUD 隐藏时不采样。不修改 GPS 路线，不写 CVar。

## 已知限制
`ToggleAutoRun` 在更新循环里通常是受保护的，所以战斗中的自动停止依赖 Num Lock 回退。若客户端连 `io.open` 也没有，这一回退写不出去，HUD 会要求再按一次停止（那一次是硬件点击）。读不到自动奔跑开关时，按钮会拨动 Num Lock；若开始前已经在自动奔跑，第一次按下会把它关掉。`FlipCameraYaw` 能否带动角色仍取决于游戏里的镜头转向耦合，对不上就停，单测覆盖不了这一点。
