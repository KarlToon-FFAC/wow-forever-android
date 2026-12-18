package app.gamenative.combat

import android.util.Log
import app.gamenative.actionbar.ActionBarSync
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer

/**
 * Layer 3 (Action Execution): translates a [CombatAction] into hardware input, targeting,
 * or future full-auto extension actions (navigation, interact, loot, rest).
 */
interface CombatActionExecutor {
    fun execute(action: CombatAction, snapshot: CombatStateSnapshot): Boolean
}

/** Handler interface for future full-auto extension actions (e.g. navigate, loot, rest). */
fun interface CombatExtensionHandler {
    fun handle(params: Map<String, String>, snapshot: CombatStateSnapshot): Boolean
}

/**
 * Live executor backed by [XServer] hardware key injection and existing enemy targeting helpers.
 */
class XServerCombatActionExecutor(
    private val xServerProvider: () -> XServer?,
    private val targetEnemyByIndex: ((Int) -> Boolean)? = null,
) : CombatActionExecutor {

    private val extensionHandlers = HashMap<String, CombatExtensionHandler>()

    fun registerExtensionHandler(kind: String, handler: CombatExtensionHandler) {
        extensionHandlers[kind] = handler
    }

    override fun execute(action: CombatAction, snapshot: CombatStateSnapshot): Boolean {
        return when (action) {
            is CombatAction.PressActionSlot -> {
                val combo = ActionBarSync.binding(action.slotId)
                if (combo.isEmpty) {
                    val token = snapshot.slots[action.slotId]?.keyToken ?: 0
                    val fallback = ActionBarSync.keyCombo(token)
                    if (fallback.isEmpty) return false
                    injectCombo(fallback)
                } else {
                    injectCombo(combo)
                }
            }
            is CombatAction.PressKeyCombo -> {
                val bindings = action.bindingNames.mapNotNull { name ->
                    runCatching { Binding.valueOf(name) }.getOrNull()
                }
                if (bindings.isEmpty()) return false
                injectCombo(BindingCombo.fromBindings(bindings))
            }
            is CombatAction.TargetEnemy -> {
                val idx = action.preferredEnemyIndex
                if (idx != null && targetEnemyByIndex != null && targetEnemyByIndex.invoke(idx)) {
                    return true
                }
                // Fallback: press the player's "target nearest enemy" (Tab) key from EnemySync.
                val cycle = ActionBarSync.keyCombo(snapshot.cycleTargetKeyToken)
                if (!cycle.isEmpty) {
                    injectCombo(cycle)
                } else {
                    injectCombo(BindingCombo.of(Binding.KEY_TAB))
                }
            }
            is CombatAction.Extension -> {
                val handler = extensionHandlers[action.kind]
                if (handler != null) {
                    handler.handle(action.params, snapshot)
                } else {
                    Log.d("CombatAssist", "No handler registered for extension action: ${action.kind}")
                    false
                }
            }
        }
    }

    private fun injectCombo(combo: BindingCombo): Boolean {
        val server = xServerProvider() ?: return false
        if (combo.isEmpty) return false
        val keycodes = ArrayList<XKeycode>(combo.bindings.size)
        for (b in combo.bindings) {
            if (b.isKeyboard && b.keycode != XKeycode.KEY_NONE) {
                keycodes.add(b.keycode)
            }
        }
        if (keycodes.isEmpty()) return false
        return runCatching {
            val pressed = ArrayList<XKeycode>(keycodes.size)
            for (kc in keycodes) {
                server.injectKeyPress(kc, 0, false)
                pressed.add(kc)
            }
            for (i in pressed.indices.reversed()) {
                server.injectKeyRelease(pressed[i])
            }
            true
        }.getOrElse {
            Log.w("CombatAssist", "Key injection failed", it)
            false
        }
    }
}
