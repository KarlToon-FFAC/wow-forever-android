package app.gamenative.ui.screen.wow.auth

/** Same certified GPU engine; installed-client X11 drawing mode is independent of CEF flags. */
internal enum class OfficialBnetUiProfile(val id: String, val label: String, val flags: String, val gpu: Boolean,
    val clientSideGraphics: Boolean = false) {
    X11_DEFAULT("gpu-client-graphics-v1", "GPU · 恢复 X11 客户端绘制（默认）",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --disable-direct-composition", true, true),
    NO_DCOMP("gpu-no-dcomp-control", "GPU · 1110 原配置",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --disable-direct-composition", true),
    IN_PROCESS("gpu-in-process", "GPU · 同进程合成",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --in-process-gpu", true),
    GPU("gpu-arm64x-control", "GPU · 1106 原参数",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", true),
    LEGACY("software-1101", "软件渲染 · 1101 对照",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", false);

    fun next() = values()[(ordinal + 1) % values().size]

    companion object {
        // Old 1110 default migrates; explicit 1110 control remains available.
        fun fromId(id: String?, whp: Boolean = false) =
            values().firstOrNull { it.id == id } ?: if (whp) LEGACY else X11_DEFAULT
    }
}
