package app.gamenative.ui.screen.xserver

import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import com.winlator.widget.InputControlsView

internal fun copyInputControlsProfileElements(
    sourceProfile: ControlsProfile,
    targetProfile: ControlsProfile,
    view: InputControlsView
) {
    if (sourceProfile === targetProfile) return
    sourceProfile.loadElements(view)
    targetProfile.elements.toList().forEach(targetProfile::removeElement)
    sourceProfile.elements.forEach { targetProfile.addElement(it.copyForView(view)) }
    targetProfile.setRadialMenus(sourceProfile.radialMenus.map { it.deepCopy() }, sourceProfile.defaultRadialMenu.id)
    view.onControlsProfileContentChanged(true)
    view.invalidate()
}

private fun RadialMenu.deepCopy(): RadialMenu {
    return toJSONObject()?.let(RadialMenu::fromJSONObject) ?: RadialMenu.createDefault()
}
