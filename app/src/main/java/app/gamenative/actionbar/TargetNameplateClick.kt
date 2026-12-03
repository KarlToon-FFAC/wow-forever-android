package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding

/**
 * The "点击当前目标姓名板" action ([Binding.CLICK_TARGET_NAMEPLATE_LEFT] / [Binding.CLICK_TARGET_NAMEPLATE_RIGHT]),
 * bindable on any on-screen button, radial slot or controller button. Every input path hands the binding
 * here instead of to the game; the game screen registers the [handler] that runs the click.
 */
object TargetNameplateClick {
    fun interface Handler { fun click(button: NameplateClickButton) }

    @Volatile var handler: Handler? = null

    @JvmStatic fun buttonFor(binding: Binding?): NameplateClickButton? = when (binding) {
        Binding.CLICK_TARGET_NAMEPLATE_LEFT -> NameplateClickButton.LEFT
        Binding.CLICK_TARGET_NAMEPLATE_RIGHT -> NameplateClickButton.RIGHT
        else -> null
    }

    /** True when [binding] is this action (consumed: nothing reaches the game); a press starts the click. */
    @JvmStatic fun handle(binding: Binding?, isActionDown: Boolean): Boolean {
        val button = buttonFor(binding) ?: return false
        if (isActionDown) handler?.click(button)
        return true
    }
}
