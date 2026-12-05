竖屏 GPS 导航（随竖屏 APK 安装）

启动器每次进入游戏都会把本目录写到 _forever_/Interface/AddOns/WFP_NavigationAssist。
插件默认关闭（.toc.disabled）；需要时在插件列表里启用。已启用过的角色会保持启用。

依赖：另装 AzerothGPS，并选好一条步行路线。

自动奔跑不在键盘绑定里。编辑屏幕控件按钮，在「额外」一类选择「导航自动奔跑」并赋给一个按钮。
开始跟随后，镜头转向由启动器注入 ALT-CTRL-SHIFT-F11 完成（硬件点击），不会从 OnUpdate 调用受保护 API。

/wfpnav on   显示 HUD
/wfpnav off  隐藏 HUD
/wfpnav stop 停止跟随
