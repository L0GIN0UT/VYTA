package app.vyta

import android.app.Application
import androidx.work.Configuration
import app.vyta.shared.AppBootstrap
import app.vyta.shared.reminders.RestoreReminders
import app.vyta.shared.sync.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/**
 * WorkManager is initialised on demand (see the manifest), so a worker can never run before Koin is started:
 * the first `WorkManager.getInstance` call happens after [startKoin].
 */
class VytaApplication :
    Application(),
    Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        val koin =
            startKoin {
                androidContext(this@VytaApplication)
                modules(appModules())
            }.koin
        koin.get<CoroutineScope>(AppScope).launch {
            koin.get<AppBootstrap>().run()
            koin.get<RestoreReminders>()()
        }
    }
}
