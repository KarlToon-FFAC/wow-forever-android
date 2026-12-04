# 竖屏 GPS 导航 — 设计

## 安装
`NavigationAssistAddon` 在 `prepareLaunch` 里把 `app/src/main/assets/bundled-addons/WFP_NavigationAssist` 写到 `Interface/AddOns/WFP_NavigationAssist`，与 GamepadCursorFix 同一条覆盖安装路径。AzerothGPS 仍由用户自己安装。

## 默认开启
`Navigation.lua` 加载结束就 `hud:Show()`。`/wfpnav off` 会记住本次会话内不再自动打开；`/reload` 后重新显示。HUD 底色是全幅纯色纹理，CreateFrame 不依赖 BackdropTemplate。

## 热键与自动奔跑
控件绑定 `Binding.GPS_NAV_AUTORUN`（界面文字「GPS 导航奔跑」），出现在按钮、轮盘和手柄的「额外」分类。按下时启动器点击 Ctrl+Shift+F12。插件用 `SetOverrideBindingClick` 把这个组合接到安全按钮 `WFPNavAutorun`，宏为 `/autorun`，也就是本客户端数字锁定键所切换的自动奔跑。

按下时先采样路线。`Geometry.autorunAction` 在已跟随时返回 stop，在有失败原因时返回 nil（不写宏，因此不会开始奔跑），否则返回 start。HUD「停止」只走 stop。战斗、死亡、飞行、游泳和载具用安全状态驱动立刻再切一次 `/autorun`；其他失效在非战斗时通过安全属性处理器做同样的切换。

跟随中的镜头修正仍用公开的 `FlipCameraYaw`，每拍最多 15 度，第一次有效响应记下转向符号。不再用单独的诊断步骤挡住热键。

## 测试
`lua tools/tests/navigation_geometry.lua` 覆盖几何和启停条件。安装与按键分类有对应的单元测试。
