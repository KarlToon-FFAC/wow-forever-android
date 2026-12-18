package app.gamenative.chat

import app.gamenative.PluviaApp
import app.gamenative.actionbar.SoftKeyboardAssist

/**
 * Switches WoW's in-game chat channel and opens the Android soft keyboard in one step.
 */
object ChatChannelDispatcher {
    fun interface Handler {
        fun onActivateChannel(command: String, clearExistingFocus: Boolean): Boolean
    }

    @Volatile internal var overrideHandler: Handler? = null

    /**
     * Activates [rawCommand] (e.g. `/s `, `/p `, `/g `, `/w 玩家名 `, `/r `) by opening
     * the WoW chat EditBox, typing/injecting the channel prefix, and showing the Android IME.
     */
    @JvmStatic fun activate(rawCommand: String): Boolean {
        val command = ChatChannelPreset.normalizeCommand(rawCommand)
        if (command.isEmpty()) return false
        val clearExistingFocus = SoftKeyboardAssist.isEditFocused
        overrideHandler?.let { return it.onActivateChannel(command, clearExistingFocus) }
        val ime = PluviaApp.imeInputReceiver ?: return false
        ime.openChatChannel(command, clearExistingFocus = clearExistingFocus)
        return true
    }
}
