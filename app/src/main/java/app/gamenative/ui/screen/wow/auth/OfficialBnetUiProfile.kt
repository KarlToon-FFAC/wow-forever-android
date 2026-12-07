package app.gamenative.ui.screen.wow.auth

internal enum class OfficialBnetUiProfile(val id: String, val label: String, val flags: String, val gpu: Boolean) {
    GPU("gpu-arm64x", "GPU 加速 · ARM64X（本轮默认）",
        "--enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", true),
    LEGACY("software-1101", "软件渲染 · 1101 对照",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt", false);

    fun next() = values()[(ordinal + 1) % values().size]

    companion object {
        fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: GPU
    }
}
