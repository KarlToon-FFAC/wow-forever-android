# 竖屏 GPS 导航

插件源码在 `app/src/main/assets/bundled-addons/WFP_NavigationAssist/`，由竖屏 APK 安装。这里不再放第二份 Lua。

V0.1 的「不打包、不自动开始、插件不开关自动奔跑」已作废。需求见 `docs/GPS_CAMERA_REQUIREMENTS.md`，实现见 `docs/GPS_CAMERA_DESIGN.md`。

## 玩家怎么用
启动器每次进入游戏都会把插件写到 `_forever_/Interface/AddOns/WFP_NavigationAssist` 并保持启用。AzerothGPS 需另外安装，API >= 24。

登录或 `/reload` 后路线 HUD 会自己出现。有步行路线时显示转向和距离。

编辑屏幕控件，在绑定列表的「额外」里把「导航自动奔跑」赋给一个按钮。按下开始沿当前步行路线自动奔跑；再按一次，或点 HUD 的「停止」，立即停止。没有可用步行路线时只说明原因。

这不是键盘热键，也不要在游戏的按键设置里绑定。

## 测试
在仓库根目录执行 `lua tools/tests/navigation_geometry.lua`。它只验证几何和开始/停止条件。
