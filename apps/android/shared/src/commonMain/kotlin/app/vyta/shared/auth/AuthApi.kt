package app.vyta.shared.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType

interface AuthApi {
    /** Always succeeds for a valid invite, whether or not the email is already registered (no enumeration). */
    suspend fun registerStart(request: RegisterStartRequest): AuthResult<Unit>

    suspend fun registerVerify(request: VerifyCodeRequest): AuthResult<RegistrationTokenResponse>

    suspend fun registerComplete(request: RegisterCompleteRequest): AuthResult<SessionDto>

    /** Always succeeds, whether or not the email has an account (no enumeration). */
    suspend fun passwordForgot(request: ForgotPasswordRequest): AuthResult<Unit>

    suspend fun passwordVerify(request: VerifyCodeRequest): AuthResult<ResetTokenResponse>

    suspend fun passwordReset(request: ResetPasswordRequest): AuthResult<Unit>

    suspend fun login(request: LoginRequest): AuthResult<SessionDto>

    suspend fun refresh(refreshToken: String): AuthResult<SessionDto>

    suspend fun logout(refreshToken: String): AuthResult<Unit>

    suspend fun me(): AuthResult<MeResponse>
}

// One method per endpoint of the contract: splitting the class would only hide that list.
@Suppress("TooManyFunctions")
class KtorAuthApi(
    private val client: HttpClient,
    private val config: ApiConfig,
) : AuthApi {
    override suspend fun registerStart(request: RegisterStartRequest): AuthResult<Unit> =
        post("/v1/auth/register/start", request)

    override suspend fun registerVerify(request: VerifyCodeRequest): AuthResult<RegistrationTokenResponse> =
        post("/v1/auth/register/verify", request)

    override suspend fun registerComplete(request: RegisterCompleteRequest): AuthResult<SessionDto> =
        post("/v1/auth/register/complete", request)

    override suspend fun passwordForgot(request: ForgotPasswordRequest): AuthResult<Unit> =
        post("/v1/auth/password/forgot", request)

    override suspend fun passwordVerify(request: VerifyCodeRequest): AuthResult<ResetTokenResponse> =
        post("/v1/auth/password/verify", request)

    override suspend fun passwordReset(request: ResetPasswordRequest): AuthResult<Unit> =
        post("/v1/auth/password/reset", request)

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
