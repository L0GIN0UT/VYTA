package app.vyta.shared.catalog

import app.vyta.shared.DbDispatcher
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.sync.AppScope
import app.vyta.shared.sync.SyncScheduler
import io.ktor.client.HttpClient
import org.koin.dsl.module

/** Catalog bindings: the API client, the local cache, deferred lookups and their background work. */
val catalogModule =
    module {
        single<CatalogApi> { KtorCatalogApi(get<HttpClient>(), get<ApiConfig>()) }
        single<CatalogRepository> { SqlDelightCatalogRepository(get(), get(), get(DbDispatcher)) }
        single<PendingLookupStore> { SqlDelightPendingLookupStore(get(), get(), get(DbDispatcher)) }
        single { RemoteFoodSearch(get(), get(), get(), get()) }
        single {
            // The background loop is looked up lazily: it needs this very lookup (through the retry of codes).
            LookupBarcode(
                get(),
                get(),
                get(),
                get(),
                get(AppScope),
                get(),
                onDeferred = { get<CatalogBackground>().nudge() },
                requestPull = { get<SyncScheduler>().requestSync() },
            )
        }
        factory { ResolvePendingLookups(get(), get(), get()) }
        factory { HydrateCatalogFoods(get(), get(), get(), get()) }
        factory { PruneCatalogCache(get(), get()) }
        single {
            val lookup = get<LookupBarcode>()
            val search = get<RemoteFoodSearch>()
            CatalogBackground(get(), get(), get(), get(), get(), get(), get(AppScope)) {
                lookup.clear()
                search.clear()
            }
        }
    }
