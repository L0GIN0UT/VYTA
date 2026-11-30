package app.vyta

import android.app.Application
import androidx.work.Configuration
import app.vyta.shared.AppBootstrap
import app.vyta.shared.account.ExportFiles
import app.vyta.shared.reminders.KeepRemindersInSync
import app.vyta.shared.sync.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
        }
        // An export the share sheet left behind (the app was killed first) is data on disk: sweep the stale ones.
        koin.get<CoroutineScope>(AppScope).launch(Dispatchers.IO) {
            koin.get<ExportFiles>().clearOlderThan(STALE_EXPORT_MILLIS)
        }
        // Never returns: keeps the reminder jobs equal to the settings and the meal slots.
        koin.get<CoroutineScope>(AppScope).launch { koin.get<KeepRemindersInSync>()() }
    }
}

private const val STALE_EXPORT_MILLIS = 60 * 60 * 1000L
