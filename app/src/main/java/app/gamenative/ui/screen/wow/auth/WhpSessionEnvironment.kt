package app.gamenative.ui.screen.wow.auth

import android.content.Context
import com.winlator.xenvironment.EnvironmentComponent
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.XEnvironment

/** Private environment: start in dependency order, stop in reverse even on partial failure. */
internal class WhpSessionEnvironment(context: Context, image: ImageFs) : XEnvironment(context, image) {
    private val started = mutableListOf<EnvironmentComponent>()

    @Synchronized
    override fun startEnvironmentComponents() {
        check(started.isEmpty())
        try {
            for (component in this) {
                started.add(component)
                component.start()
            }
        } catch (e: Exception) {
            stopEnvironmentComponents()
            throw e
        }
    }

    @Synchronized
    override fun stopEnvironmentComponents() {
        for (component in started.asReversed()) {
            try { component.stop() } catch (e: Exception) {
                android.util.Log.e("WHP", "Component stop failed", e)
            }
        }
        started.clear()
    }
}
