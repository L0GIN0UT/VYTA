package app.vyta.shared

import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.auth.TokenStore
import app.vyta.shared.auth.createAndroidTokenStore
import app.vyta.shared.common.SystemAppClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.db.ProfileOutboxBackfill
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.clampPendingOutboxPayloads
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.createAndroidSettingsStore
import app.vyta.shared.sync.AndroidNetworkMonitor
import app.vyta.shared.sync.AndroidSyncLogger
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncScheduler
import app.vyta.shared.sync.WorkManagerSyncScheduler
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private const val DATABASE_NAME = "vyta.db"

/**
 * A backfill problem must never fail the app upgrade (the user would be locked out of an app that opened before):
 * it is logged and the profile then syncs with the next plan save. The class name only, no data.
 */
@Suppress("TooGenericExceptionCaught")
private fun backfillProfileOutbox(driver: SqlDriver) {
    try {
        val result = ProfileOutboxBackfill.queue(driver, UuidV7Generator(SystemAppClock), SystemAppClock)
        if (result.skipped > 0) AndroidSyncLogger.warn("profile backfill skipped ${result.skipped} invalid row(s)")
    } catch (e: RuntimeException) {
        AndroidSyncLogger.warn("profile backfill failed: ${e::class.simpleName}")
    }
}

val androidSharedModule =
    module {
        // Foreign keys are intentionally NOT enabled (the default): references between synced rows are soft
        // (a pulled unit may arrive before its food), see ADR-0008 D3. Do not turn PRAGMA foreign_keys on.
        single<SqlDriver> {
            AndroidSqliteDriver(
                VytaDatabase.Schema,
                androidContext(),
                DATABASE_NAME,
                callback =
                    object : AndroidSqliteDriver.Callback(
                        VytaDatabase.Schema,
                        // Migration 2.sqm clamps out-of-range values; pending ops must carry the clamped ones.
                        AfterVersion(2) { clampPendingOutboxPayloads(it) },
                        // Migration 4.sqm made the profile and plans synced: queue the existing rows once.
                        AfterVersion(4) { backfillProfileOutbox(it) },
                    ) {
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            // A sign-out wipe must not leave the deleted diary readable in free pages of the file.
                            db.query("PRAGMA secure_delete = ON").close()
                        }
                    },
            )
        }
        single { VytaDatabase(get()) }
        single<HttpClient> { createHttpClient(OkHttp.create(), get<ApiConfig>()) { get<SessionManager>() } }
        single<TokenStore> { createAndroidTokenStore(androidContext()) }
        single<CoroutineDispatcher>(DbDispatcher) { Dispatchers.IO }
        single<CoroutineDispatcher>(DefaultDispatcher) { Dispatchers.Default }
        single<SyncScheduler> { WorkManagerSyncScheduler(androidContext(), get()) }
        single<SyncLogger> { AndroidSyncLogger }
        single<NetworkMonitor> { AndroidNetworkMonitor(androidContext()) }
        single<SettingsStore> { createAndroidSettingsStore(androidContext()) }
    }
