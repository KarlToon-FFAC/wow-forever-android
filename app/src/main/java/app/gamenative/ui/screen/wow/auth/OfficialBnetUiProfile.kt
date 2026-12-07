package app.gamenative.ui.screen.wow.auth

/** CEF compositor experiments. GPU arms deliberately share the exact same game engine. */
internal enum class OfficialBnetUiProfile(val id: String, val label: String, val flags: String, val gpu: Boolean) {
    NO_DCOMP("gpu-no-dcomp", "GPU · 禁用 DirectComposition（默认）",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --disable-direct-composition", true),
    IN_PROCESS("gpu-in-process", "GPU · 同进程合成",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt --in-process-gpu", true),
    GPU("gpu-arm64x-control", "GPU · 1106 原参数",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", true),
    LEGACY("software-1101", "软件渲染 · 1101 对照",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", false);

    fun next() = values()[(ordinal + 1) % values().size]

    companion object {
        // Old gpu-arm64x preference intentionally migrates to the new default.
        // The explicit control ID is separate, so the 1106 control remains selectable.
        fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: NO_DCOMP
    }
}
