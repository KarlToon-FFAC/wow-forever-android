package app.gamenative.ui.screen.xserver

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.gamenative.PrefManager
import app.gamenative.actionbar.OrientationRestart
import app.gamenative.ui.screen.wow.InGameOrientation
import app.gamenative.ui.screen.wow.PORTRAIT_CONTROLS_PERCENT
import app.gamenative.ui.screen.wow.PORTRAIT_GAME_PERCENT
import com.winlator.container.Container
import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.xserver.XServer
import kotlin.math.roundToInt
import timber.log.Timber

/**
 * Holds the Android view pieces needed to flip portrait handheld ↔ landscape without
 * recreating the XServerView (which can black-screen the GL/Vulkan surface).
 */
class OrientationViewSlots(
    val mainRoot: FrameLayout,
    val split: LinearLayout,
    val gamePane: FrameLayout,
    val controlsPane: FrameLayout,
    val floatingChrome: View?,
    val landscapeDragHintHost: FrameLayout,
)

object InGameOrientationSwitch {
    /**
     * Relayout the existing split: portrait keeps upper ~45% game + lower controls;
     * landscape collapses the controls band so the game pane fills the phone.
     * Portrait = absolute follow-finger; landscape = classic relative touchpad.
     */
    @JvmStatic
    fun applyAndroidLayout(
        slots: OrientationViewSlots,
        portrait: Boolean,
        icView: InputControlsView?,
        touchpad: TouchpadView?,
        containerId: String?,
        wowContainerId: String,
    ) {
        val gameLp = slots.gamePane.layoutParams as LinearLayout.LayoutParams
        val controlsLp = slots.controlsPane.layoutParams as LinearLayout.LayoutParams
        val forever = containerId == wowContainerId
        if (portrait) {
            gameLp.weight = PORTRAIT_GAME_PERCENT.toFloat()
            controlsLp.weight = PORTRAIT_CONTROLS_PERCENT.toFloat()
            slots.controlsPane.visibility = View.VISIBLE
            slots.floatingChrome?.visibility = View.VISIBLE
            icView?.setLayoutOriginFraction(PORTRAIT_GAME_PERCENT / 100f)
            icView?.setSeparateGameSurface(true)
            icView?.setLandscapeShooterCornersEnabled(false)
            touchpad?.setPortraitHoldDragEnabled(forever)
            touchpad?.setLandscapeTouchpadHoldDragEnabled(false)
            // Absolute follow-finger for portrait handheld.
            if (forever) touchpad?.setTouchscreenMode(true)
        } else {
            gameLp.weight = 100f
            controlsLp.weight = 0f
            slots.controlsPane.visibility = View.GONE
            slots.floatingChrome?.visibility = View.GONE
            icView?.setLayoutOriginFraction(0f)
            icView?.setSeparateGameSurface(false)
            icView?.setLandscapeShooterCornersEnabled(true)
            touchpad?.setPortraitHoldDragEnabled(false)
            touchpad?.setLandscapeTouchpadHoldDragEnabled(forever)
            // Classic relative touchpad for landscape (shorter long-press path stays on that flag).
            if (forever) touchpad?.setTouchscreenMode(false)
        }
        slots.gamePane.layoutParams = gameLp
        slots.controlsPane.layoutParams = controlsLp
        slots.split.requestLayout()
        slots.mainRoot.requestLayout()
        if (portrait) {
            slots.mainRoot.post {
                val top = (slots.mainRoot.height * PORTRAIT_GAME_PERCENT / 100f).roundToInt()
                (slots.gamePane.getChildAt(0) as? PortraitZoomHost)?.setFloatingControlsTopInset(top)
            }
        }
    }

    /**
     * Best-effort X + Wine desktop resize, then inject RestartGx chord for the target mode.
     * Android orientation / view layout are the caller's responsibility (Compose state).
     *
     * @return number of root children resized, or -1 if the X resize threw
     */
    @JvmStatic
    fun resizeDesktopAndRestartGx(
        xServer: XServer,
        toPortrait: Boolean,
        screenSize: String,
    ): Int {
        val parsed = InGameOrientation.parseSize(screenSize)
            ?: throw IllegalArgumentException("bad screen size $screenSize")
        val (w, h) = parsed
        val children = try {
            xServer.resizeScreen(w, h)
        } catch (t: Throwable) {
            Timber.e(t, "X screen resize to %s failed", screenSize)
            -1
        }
        // Give ConfigureNotify a beat to reach explorer before RestartGx.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                if (toPortrait) OrientationRestart.tapForPortrait(xServer)
                else OrientationRestart.tapForLandscape(xServer)
            } catch (t: Throwable) {
                Timber.e(t, "Orientation RestartGx chord failed")
            }
        }, 250L)
        return children
    }

    @JvmStatic
    fun persistChoice(
        context: Context,
        container: Container,
        portrait: Boolean,
        screenSize: String,
        portraitSize: String?,
        landscapeSize: String?,
    ) {
        context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(InGameOrientation.PREFS_PORTRAIT_CONTROLS, portrait)
            .apply()
        PrefManager.portraitMode = portrait
        PrefManager.screenSize = screenSize
        container.setPortraitMode(portrait)
        container.screenSize = screenSize
        if (!portraitSize.isNullOrBlank()) {
            container.putExtra(InGameOrientation.EXTRA_PORTRAIT_SIZE, portraitSize)
        }
        if (!landscapeSize.isNullOrBlank()) {
            container.putExtra(InGameOrientation.EXTRA_LANDSCAPE_SIZE, landscapeSize)
        }
        container.saveData()
    }
}
