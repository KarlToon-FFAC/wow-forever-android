package app.gamenative.chat

import com.winlator.inputcontrols.RadialMenu

/**
 * Chat channel definitions, dynamic radial menu slot construction, and WoW channel accent colours.
 */
object ChatChannelPreset {
    const val CMD_SAY = "/s "
    const val CMD_PARTY = "/p "
    const val CMD_GUILD = "/g "
    const val CMD_RAID = "/ra "
    const val CMD_REPLY = "/r "
    const val CMD_WHISPER_PREFIX = "/w "

    /** Standard WoW chat channel accent colours (opaque ARGB). */
    const val COLOR_SAY = 0xFFE5E7EB.toInt()
    const val COLOR_PARTY = 0xFF7FA7FF.toInt()
    const val COLOR_GUILD = 0xFF4ADE80.toInt()
    const val COLOR_RAID = 0xFFFB923C.toInt()
    const val COLOR_WHISPER = 0xFFF472B6.toInt()

    const val MAX_DYNAMIC_WHISPERS = ChatWhisperWire.MAX_WHISPERS

    /**
     * Builds the live slot list for a chat-channel radial menu:
     * - Base channels: 本地 (/s), 队伍 (/p), 公会 (/g), 团队 (/ra)
     * - Dynamic whisper replies: up to 4 "回复 <玩家名>" slots (/w <FullName> ) ordered newest-first;
     *   falls back to a single "回复" (/r ) slot when no recent whispers have been observed yet.
     * Total slot count is 5..8, staying within [RadialMenu.AUTO_GRID_ABOVE] for crisp wheel layout.
     */
    @JvmStatic fun buildRadialSlots(recentWhispers: List<String> = ChatWhisperSync.recentTargets()): List<RadialMenu.Slot> {
        val slots = ArrayList<RadialMenu.Slot>(4 + MAX_DYNAMIC_WHISPERS)
        slots.add(chatSlot("本地", CMD_SAY))
        slots.add(chatSlot("队伍", CMD_PARTY))
        slots.add(chatSlot("公会", CMD_GUILD))
        slots.add(chatSlot("团队", CMD_RAID))

        val unique = LinkedHashMap<String, String>(MAX_DYNAMIC_WHISPERS)
        for (raw in recentWhispers) {
            val cleaned = sanitizeWhisperTarget(raw)
            if (cleaned.isEmpty()) continue
            val key = cleaned.lowercase()
            if (key !in unique) {
                unique[key] = cleaned
                if (unique.size >= MAX_DYNAMIC_WHISPERS) break
            }
        }

        if (unique.isEmpty()) {
            slots.add(chatSlot("回复", CMD_REPLY))
        } else {
            for (fullTarget in unique.values) {
                val shortName = ChatWhisperSync.shortDisplayName(fullTarget)
                slots.add(chatSlot("回复 $shortName", whisperCommand(fullTarget)))
            }
        }
        return slots
    }

    @JvmStatic fun whisperCommand(target: String): String {
        val cleaned = sanitizeWhisperTarget(target)
        return if (cleaned.isEmpty()) CMD_REPLY else "$CMD_WHISPER_PREFIX$cleaned "
    }

    @JvmStatic fun sanitizeWhisperTarget(raw: String): String =
        raw.filter { it >= ' ' && it != '\u007F' }.trim()

    /** Ensures a chat slash command has no control chars and ends with a single space so WoW switches channel immediately. */
    @JvmStatic fun normalizeCommand(raw: String): String {
        val cleaned = raw.filter { it >= ' ' && it != '\u007F' }.trim()
        if (cleaned.isEmpty()) return ""
        return "$cleaned "
    }

    @JvmStatic fun defaultLabel(chatCommand: String): String {
        val cmd = chatCommand.trim()
        if (cmd.isEmpty()) return ""
        val lower = cmd.lowercase()
        return when {
            lower == "/s" || lower == "/say" -> "本地"
            lower == "/p" || lower == "/party" -> "队伍"
            lower == "/g" || lower == "/guild" -> "公会"
            lower == "/ra" || lower == "/raid" -> "团队"
            lower == "/y" || lower == "/yell" -> "大喊"
            lower == "/r" || lower == "/reply" -> "回复"
            lower.startsWith("/w ") || lower.startsWith("/whisper ") -> {
                val target = cmd.substringAfter(' ').trim()
                if (target.isEmpty()) "私聊" else "回复 ${ChatWhisperSync.shortDisplayName(target)}"
            }
            else -> cmd
        }
    }

    @JvmStatic fun accentColor(chatCommand: String): Int {
        val lower = chatCommand.trim().lowercase()
        return when {
            lower.startsWith("/p") -> COLOR_PARTY
            lower.startsWith("/g") -> COLOR_GUILD
            lower.startsWith("/ra") || lower.startsWith("/y") -> COLOR_RAID
            lower.startsWith("/w") || lower.startsWith("/r") -> COLOR_WHISPER
            else -> COLOR_SAY
        }
    }

    private fun chatSlot(label: String, command: String): RadialMenu.Slot =
        RadialMenu.Slot().apply {
            this.label = label
            this.chatCommand = command
        }
}
