package app.gamenative.ui.screen.wow.auth

/** Keep the same rendering/network switches in all arms; vary only V8 execution mode. */
internal enum class OfficialBnetUiProfile(val id: String, val label: String, val flags: String) {
    JITLESS("jitless", "JITless（本轮默认）",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--jitless"),
    DEFAULT_JS("default-js", "默认 JS 引擎",
        "--disable-gpu --enable-features=NetworkServiceInProcess2"),
    LEGACY("legacy-no-opt", "1100 原参数",
        "--disable-gpu --enable-features=NetworkServiceInProcess2 --js-flags=--no-opt");

    fun next() = values()[(ordinal + 1) % values().size]

    companion object {
        fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: JITLESS
    }
}
