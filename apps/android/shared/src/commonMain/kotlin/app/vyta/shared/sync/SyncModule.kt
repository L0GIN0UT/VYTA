package app.vyta.shared.sync

import app.cash.sqldelight.db.SqlDriver
import app.vyta.shared.AppBootstrap
import app.vyta.shared.DbDispatcher
import app.vyta.shared.DefaultDispatcher
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.catalog.CatalogBackground
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.ProfileOutboxBackfill
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Qualifier of the process-lifetime scope that hosts the outbox trigger and the session lifecycle. */
val AppScope = named("app")

/** Qualifier of the `String` binding with the app version (changes requeue parked outbox ops). */
val AppVersionName = named("appVersion")

/**
 * Sync bindings. The platform must provide [SyncScheduler], [SyncLogger], [DefaultDispatcher] and
 * [AppVersionName] in addition to everything `sharedModule` and `authModule` need.
 */
val syncModule =
    module {
        single<SyncApi> { KtorSyncApi(get<HttpClient>(), get<ApiConfig>(), get()) }
        single { OutboxPusher(get(), get(), get(DbDispatcher)) }
        single { PullApplier(get(), get(DbDispatcher), get()) }
        single { RequeueDeadOps(get(), get(DbDispatcher)) }
        single {
            SyncEngine(
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get<String>(AppVersionName),
                afterPull = { get<CatalogBackground>().afterPull() },
                profileBackfill = {
                    withContext(get<CoroutineDispatcher>(DbDispatcher)) {
                        ProfileOutboxBackfill.queue(get<SqlDriver>(), get(), get())
                    }
                },
            )
        }
        single<CoroutineScope>(AppScope) {
            val logger = get<SyncLogger>()
            CoroutineScope(
                SupervisorJob() + get<CoroutineDispatcher>(DefaultDispatcher) +
                    CoroutineExceptionHandler { _, e -> logger.warn("background failure: ${e::class.simpleName}") },
            )
        }
        single { OutboxSyncTrigger(get(), get(), get(AppScope), get(DbDispatcher)) }
        single { SyncLifecycle(get(), get(), get(), get(AppScope)) }
        factory { SyncNow(get()) }
        factory { ObserveSyncStatus(get(), get(), get(DbDispatcher)) }
        factory { RetryUnsynced(get(), get()) }
        single {
            AppBootstrap(
                get(),
                get(),
                { get<LocalDataGuard>().finishPendingWipe() },
                { get<SyncEngine>().requeueAfterUpgrade() },
            ) {
                get<SyncLifecycle>().start()
                get<CatalogBackground>().start(
                    get<NetworkMonitor>().isOnline,
                    get<AuthRepository>().currentUser.map { it is SessionState.SignedIn },
                )
            }
        }
    }
