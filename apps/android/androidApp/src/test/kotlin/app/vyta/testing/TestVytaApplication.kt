package app.vyta.testing

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.MainActivity
import app.vyta.appModules
import app.vyta.shared.DbDispatcher
import app.vyta.shared.DefaultDispatcher
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.InMemoryTokenStore
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.auth.TokenStore
import app.vyta.shared.common.AppClock
import app.vyta.shared.createHttpClient
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncScheduler
import app.vyta.ui.scanner.ScannerCameraHost
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.module

/** Wall clock replaced by a fixed instant (2026-03-10 12:00 UTC) so screens never depend on today's date. */
class FixedClock(
    var millis: Long = START_MILLIS,
) : AppClock {
    override fun nowMillis(): Long = millis

    override fun timeZone(): TimeZone = TimeZone.UTC

    companion object {
        const val START_MILLIS = 1_773_144_000_000L
    }
}

class FakeNetworkMonitor(
    initiallyOnline: Boolean = true,
) : NetworkMonitor {
    override val isOnline = MutableStateFlow(initiallyOnline)
}

class RecordingScheduler : SyncScheduler {
    var syncRequests = 0

    override fun requestSync() {
        syncRequests++
    }

    override fun requestSyncAfter(delaySeconds: Long) = Unit

    override fun schedulePeriodic() = Unit

    override fun cancelAll() = Unit
}

private object SilentSyncLogger : SyncLogger {
    override fun warn(message: String) = Unit
}

/**
 * Every binding that needs a real device replaced by an in-process fake: in-memory SQLite (same schema as
 * production), in-memory token store, an HTTP client whose engine answers 503, immediate dispatchers, a fixed
 * clock and no-op platform services. Repositories, use cases and ViewModels stay the real ones.
 */
fun testPlatformModule(): Module =
    module {
        single<SqlDriver> {
            // Inside the Robolectric sandbox the JDBC driver registers itself only when its class is loaded.
            Class.forName("org.sqlite.JDBC")
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { VytaDatabase.Schema.create(it) }
        }
        single<TokenStore> { InMemoryTokenStore() }
        single<HttpClient> {
            createHttpClient(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }, get<ApiConfig>()) {
                get<SessionManager>()
            }
        }
        single<CoroutineDispatcher>(DbDispatcher) { Dispatchers.Unconfined }
        single<CoroutineDispatcher>(DefaultDispatcher) { Dispatchers.Unconfined }
        single<SyncScheduler> { RecordingScheduler() }
        single<SyncLogger> { SilentSyncLogger }
        single<NetworkMonitor> { FakeNetworkMonitor() }
        single<SettingsStore> { InMemorySettingsStore() }
        single<AppClock> { FixedClock() }
        single { FakeScannerCameraHost() }
        single<ScannerCameraHost> { get<FakeScannerCameraHost>() }
    }

/** Production modules with [testPlatformModule] on top (later definitions override earlier ones). */
fun testAppModules(): List<Module> = appModules() + testPlatformModule()

/**
 * Application of Robolectric UI tests (selected in `robolectric.properties`). It only starts Koin: a test decides
 * when [app.vyta.shared.AppBootstrap] runs, so it can prepare a stored session or a plan first.
 */
class TestVytaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MainActivity.holdSplash = false
        // Robolectric builds a new Application per test; the previous one never terminates.
        if (GlobalContext.getOrNull() != null) stopKoin()
        startKoin {
            androidContext(this@TestVytaApplication)
            modules(testAppModules())
        }
    }
}
