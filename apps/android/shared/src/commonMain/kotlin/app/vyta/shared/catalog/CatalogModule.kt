package app.vyta.shared.catalog

import app.vyta.shared.DbDispatcher
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.sync.AppScope
import io.ktor.client.HttpClient
import org.koin.dsl.module

/** Catalog bindings: the API client, the local cache, deferred lookups and their background work. */
val catalogModule =
    module {
        single<CatalogApi> { KtorCatalogApi(get<HttpClient>(), get<ApiConfig>()) }
        single<CatalogRepository> { SqlDelightCatalogRepository(get(), get(), get(DbDispatcher)) }
        single<PendingLookupStore> { SqlDelightPendingLookupStore(get(), get(), get(DbDispatcher)) }
        single { RemoteFoodSearch(get(), get(), get()) }
        single { LookupBarcode(get(), get(), get(), get(), get(AppScope)) }
        factory { ResolvePendingLookups(get(), get()) }
        factory { HydrateCatalogFoods(get(), get()) }
        factory { PruneCatalogCache(get(), get()) }
        single { CatalogBackground(get(), get(), get(), get(AppScope)) }
    }
