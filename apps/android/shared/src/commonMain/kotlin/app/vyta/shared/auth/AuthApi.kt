package app.vyta.shared.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType

interface AuthApi {
    suspend fun register(request: RegisterRequest): AuthResult<SessionDto>

    suspend fun login(request: LoginRequest): AuthResult<SessionDto>

    suspend fun refresh(refreshToken: String): AuthResult<SessionDto>

    suspend fun logout(refreshToken: String): AuthResult<Unit>

    suspend fun me(): AuthResult<MeResponse>
}

class KtorAuthApi(
    private val client: HttpClient,
    private val config: ApiConfig,
) : AuthApi {
    override suspend fun register(request: RegisterRequest): AuthResult<SessionDto> = post("/v1/auth/register", request)

    override suspend fun login(request: LoginRequest): AuthResult<SessionDto> = post("/v1/auth/login", request)

    override suspend fun refresh(refreshToken: String): AuthResult<SessionDto> =
        post("/v1/auth/refresh", RefreshRequest(refreshToken))

    override suspend fun logout(refreshToken: String): AuthResult<Unit> =
        post("/v1/auth/logout", LogoutRequest(refreshToken))

    override suspend fun me(): AuthResult<MeResponse> =
        client.callJson {
            method = HttpMethod.Get
            url(config.url("/v1/me"))
        }

    private suspend inline fun <reified B : Any, reified T> post(path: String, payload: B): AuthResult<T> =
        client.callJson {
            method = HttpMethod.Post
            url(config.url(path))
            attributes.put(SkipAuthKey, true)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
}
