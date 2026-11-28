package app.vyta.shared

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.AuthJson
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.auth.installBearerRefresh
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import org.koin.dsl.module

/**
 * Builds the app HTTP client. When [apiConfig] and [sessions] are given, a bearer token is attached (to that
 * origin only) and a 401 triggers a
 * single-flight refresh plus one retry.
 */
fun createHttpClient(
    engine: HttpClientEngine,
    apiConfig: ApiConfig? = null,
    sessions: (() -> SessionManager)? = null,
): HttpClient =
    HttpClient(engine) {
        install(ContentNegotiation) {
            json(AuthJson)
        }
    }.also { client -> if (apiConfig != null && sessions != null) client.installBearerRefresh(apiConfig, sessions) }

/** Platform-independent Koin bindings. Platform modules (database driver, HTTP engine) live in platform source sets. */
val sharedModule =
    module {
    }
