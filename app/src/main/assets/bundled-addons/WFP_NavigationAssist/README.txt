WFP_NavigationAssist（竖屏 GPS 导航）

启动器每次进入游戏都会把本目录写到 _forever_/Interface/AddOns/WFP_NavigationAssist（以及按需加载的 WFP_NavObs_* 障碍数据包）。
本插件默认关闭（.toc.disabled），在游戏角色界面的插件列表中勾选启用后生效；已启用的安装会在后续 APK 更新中保留。

需要另外安装 AzerothGPS（公开 API >= 24）。

使用方式：
1. 在插件列表中启用「竖屏 GPS 导航」。
2. 在竖屏屏幕控件编辑器里，把「额外 -> 导航自动奔跑」绑到一个按钮（或聊天输入 /wfpnav on 显示可拖动 HUD）。
3. 在 AzerothGPS 中设置步行目标后，按下导航按钮或 HUD「跟随」即可自动对准路线方向并沿步行路线前进。
4. 再次按下导航按钮、点击 HUD「停止」或输入 /wfpnav stop 即可立即停止，停止后浮窗会自动隐藏并在聊天栏提示原因。
5. 正常巡航不加载本地障碍数据；仅在发生卡阻或贴墙滑行时按需加载当前区域的 WFP_NavObs_* 数据包并规划局部绕障路径，重新汇入路线后立即退出绕障。

实现说明：
WoW Forever 1.60.1 中 ToggleAutoRun() 与 TurnLeftStart()/TurnRightStart() 均为暴雪受保护接口（Lua 直接调用会触发 ADDON_ACTION_FORBIDDEN），且 FlipCameraYaw() 在自动奔跑时仅旋转镜头而不改变角色朝向。
因此本插件在非战斗下通过合法的 SetOverrideBinding 绑定安全动作：
- ALT-CTRL-SHIFT-F12 -> CLICK WFP_NavAssistToggle:LeftButton
- ALT-CTRL-SHIFT-F11 -> TOGGLEAUTORUN
- LEFT / RIGHT       -> TURNLEFT / TURNRIGHT（射击视角模式下由启动器自动改用相对鼠标偏移转向）
并通过左上角像素条（WFP_NavAssistRequest）通知启动器注入对应硬件按键完成自动奔跑与持续转向。
