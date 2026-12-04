# AzerothGPS 镜头导航实验 — 技术设计 V0.1

## 证据
- https://azerothgps.com/guide/route-api/：API >=24；Guidance() 提供当前步行路线点，Journey() 的 legs[1] 表示当前段，JourneyState() 提供 busy/pending/settling/blocked；每次返回新表。
- https://azerothgps.com/guide/api/：PlayerWorld() 返回 x（北）、y（西）、continent、z，Facing() 为从北逆时针的弧度，PlayerLevel() 返回当前层级。受限制的场景可能没有数据。
- https://warcraft.wiki.gg/wiki/API ：公开镜头 API 与 protected 移动 API 分离。Lua 镜头转动是否触发手柄朝向耦合未确认。
- 用户实测：原生右摇杆可在自动奔跑时控制朝向；不能推断所有镜头 API 都等价。

## 目录与模块
experimental/addons/WFP_NavigationAssist：独立插件（不自动安装到 APK）。
Geometry.lua：纯函数，读取有限数值；选择同层级下一路点，计算 atan2(dy,dx)、归一化角差、距离。
Navigation.lua：GPS 适配、状态采样、诊断和 HUD；不接触 Android 输入。HUD 底色为全幅纯色纹理，CreateFrame 不依赖 BackdropTemplate。
tools/tests/navigation_geometry.lua：离线 Lua 测试。

## 控制与失效策略
初始状态 OFF；用户开启 HUD 后为 ADVISORY。通过单次手动实验验证镜头与角色响应后才允许显式开启实验；每次登录/重载清空资格。禁止静默自动恢复。
读取 GPS 路线每 0.25s，使用同一份当前采样；不缓存过期路线，不修改 GPS 的路线、不修改 CVar。方向使用世界坐标（北为 x，西为 y）和归一化角差。首版使用 GPS 自身的下一路点，不跨越道路拐角做长距离捷径。
镜头 API 只使用公开接口。角色是否处于原生自动奔跑不一定能可靠读取，不能仅凭移动速度声称识别到自动奔跑；用户负责启动和停止。遇到异常退回提示模式。角色停止、交通段变化或战斗时取消任何实验状态。无法保证即时识别所有手动接管情形，必须提供显式停止。无移动控制命令、无输入模拟。

## 性能
HUD 隐藏或停用时不轮询；采样 4Hz，不逐帧分配路径，不遍历超过 GPS 的 200 点上限；调用失败只显示状态，不刷屏。

## 测试矩阵
离线：角度归一化、四象限、距离、跨层级、nil/NaN、到点判定、API 缺失；在线：静止/奔跑下分别观察镜头和角色，确认偏转符号、延迟、不同帧率；战斗/停步/交通段/清除路线/加载屏/手动停用。
记录实测结果前仅为实验原型。不要将镜头操作成功等同于角色转向成功。该实验存在游戏协议风险，不默认启用或自动分发。
