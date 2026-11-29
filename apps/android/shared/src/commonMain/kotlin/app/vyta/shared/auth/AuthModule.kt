package app.vyta.shared.auth

import io.ktor.client.HttpClient
import org.koin.dsl.module

/**
 * Requires bindings from the platform: [ApiConfig], [TokenStore], `SyncScheduler`, and an [HttpClient] built
 * with `createHttpClient(engine) { get<SessionManager>() }`; `LocalDataGuard` comes from `sharedModule`.
 */
val authModule =
    module {
        single<AuthApi> { KtorAuthApi(get<HttpClient>(), get<ApiConfig>()) }
        single<AdminInvitesApi> { KtorAdminInvitesApi(get<HttpClient>(), get<ApiConfig>()) }
        single { SessionManager(get(), get()) }
        single<AuthRepository> { DefaultAuthRepository(get(), get(), get(), get(), get(), get()) }
    }
