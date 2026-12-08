package app.gamenative.ui.screen.wow.auth

import android.content.Context
import com.winlator.xenvironment.EnvironmentComponent
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.XEnvironment

/** Private environment: start in dependency order, stop in reverse even on partial failure. */
internal class WhpSessionEnvironment(context: Context, image: ImageFs, private val log: WhpSessionLog) : XEnvironment(context, image) {
    private val started = mutableListOf<EnvironmentComponent>()

    @Synchronized
    override fun startEnvironmentComponents() {
        check(started.isEmpty())
        try {
            for (component in this) {
                started.add(component)
                log.event("component start ${component.javaClass.simpleName}")
                component.start()
                log.event("component ready ${component.javaClass.simpleName}")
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
                log.failure("stop-${component.javaClass.simpleName}", e)
                android.util.Log.e("WHP", "Component stop failed", e)
            }
        }
        started.clear()
    }
}
