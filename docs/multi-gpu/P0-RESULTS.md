# P0 验证记录（2026-12-05）
基线 4c89c2f；文档 c94a400；首版策略 ede4d74。
纯 Kotlin 核心 WowGraphicsBackends.kt 本地文件通过 git hash-object 确认 blob 49f77db6ce317bea970d2978afdf0d2f1f6956f2，与 GitHub 一致。使用 kotlinc 编译核心和独立 smoke harness、java -jar 实际运行，输出：WFP GPU policy smoke: 24 checks passed。复现：bash tools/test-gpu-policy.sh。
JVM JUnit 测试代码已提交，但此处未运行完整 Gradle/JUnit/Robolectric，也未编译 Android APK：本地环境无法访问 GitHub（DNS 失败），未取得完整 checkout 和 Android SDK/NDK 构建链。未进行任何真机测试。
新增独立 EGL renderer reader（1x1 pbuffer、IO 调度、3s bounded wait、释放 context/surface）；避免既有无限 wait，失败返回 unknown，不以 Android 声明 Vulkan version 作为 raw 证据。此 Android 代码尚未编译/验证；线程 timeout 不保证 native hang 可中断，真正 Vulkan probe 必须隔离进程。
启动保护已接入 launchGame、prepareLaunch；非 Adreno 不访问 Turnip catalog，诊断可复制；既有 Adreno 7/8 仍走原驱动安装与 container config。Adreno 6xx/A12/unknown 不再被误归 740；真实骁龙设备需回归。未实现 raw/guest/present probe、package manifest installer、最终 env sanitizer、Mali/Maleoon Vulkan runtime；候选禁止运行。
无正式分支合并、APK 发布或第三方二进制引入。麒麟9010为双系统，Android 侧适配；没有要求迁移纯血鸿蒙。
