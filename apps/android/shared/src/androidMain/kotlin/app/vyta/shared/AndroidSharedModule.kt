package app.vyta.shared

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.auth.TokenStore
import app.vyta.shared.auth.createAndroidTokenStore
import app.vyta.shared.db.VytaDatabase
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private const val DATABASE_NAME = "vyta.db"

val androidSharedModule =
    module {
        single<SqlDriver> { AndroidSqliteDriver(VytaDatabase.Schema, androidContext(), DATABASE_NAME) }
        single { VytaDatabase(get()) }
        single<HttpClient> { createHttpClient(OkHttp.create(), get<ApiConfig>()) { get<SessionManager>() } }
        single<TokenStore> { createAndroidTokenStore(androidContext()) }
        single<CoroutineDispatcher>(DbDispatcher) { Dispatchers.IO }
    }
