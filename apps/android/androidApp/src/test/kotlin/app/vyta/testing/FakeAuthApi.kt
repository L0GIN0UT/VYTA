package app.vyta.testing

import app.vyta.shared.auth.AuthApi
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.ForgotPasswordRequest
import app.vyta.shared.auth.LoginRequest
import app.vyta.shared.auth.MeResponse
import app.vyta.shared.auth.RegisterCompleteRequest
import app.vyta.shared.auth.RegisterStartRequest
import app.vyta.shared.auth.RegistrationTokenResponse
import app.vyta.shared.auth.ResetPasswordRequest
import app.vyta.shared.auth.ResetTokenResponse
import app.vyta.shared.auth.SessionDto
import app.vyta.shared.auth.User
import app.vyta.shared.auth.VerifyCodeRequest
import org.koin.dsl.module

/**
 * Scriptable server for UI journeys of the auth screens. The accepted code is [CODE]; everything else is "wrong".
 * Install it with [install] BEFORE the app boots, so the real repository is built on top of it.
 */
class FakeAuthApi : AuthApi {
    val user = User("user-1", "demo@example.com", "user")

    /** What `login` answers; a test replaces it to script a failure. */
    var loginResult: AuthResult<SessionDto> = AuthResult.Success(session())
    val sent = mutableListOf<String>()

    private fun session() = SessionDto("access", "refresh", "bearer", EXPIRES_IN, user)

    override suspend fun registerStart(request: RegisterStartRequest): AuthResult<Unit> {
        sent += "registerStart"
        return AuthResult.Success(Unit)
    }

    override suspend fun registerVerify(request: VerifyCodeRequest): AuthResult<RegistrationTokenResponse> =
        if (request.code == CODE) {
            AuthResult.Success(RegistrationTokenResponse("registration-token", TOKEN_TTL))
        } else {
            AuthResult.Failure(AuthError.CodeInvalid)
        }

    override suspend fun registerComplete(request: RegisterCompleteRequest): AuthResult<SessionDto> =
        AuthResult.Success(session())

    override suspend fun passwordForgot(request: ForgotPasswordRequest): AuthResult<Unit> {
        sent += "passwordForgot"
        return AuthResult.Success(Unit)
    }

    override suspend fun passwordVerify(request: VerifyCodeRequest): AuthResult<ResetTokenResponse> =
        if (request.code == CODE) {
            AuthResult.Success(ResetTokenResponse("reset-token", TOKEN_TTL))
        } else {
            AuthResult.Failure(AuthError.CodeInvalid)
        }

    override suspend fun passwordReset(request: ResetPasswordRequest): AuthResult<Unit> = AuthResult.Success(Unit)

    override suspend fun login(request: LoginRequest): AuthResult<SessionDto> = loginResult

    override suspend fun refresh(refreshToken: String): AuthResult<SessionDto> = AuthResult.Failure(AuthError.Network)

    override suspend fun logout(refreshToken: String): AuthResult<Unit> = AuthResult.Success(Unit)

    override suspend fun me(): AuthResult<MeResponse> = AuthResult.Failure(AuthError.Network)

    fun install() {
        TestApp.koin.loadModules(listOf(module { single<AuthApi> { this@FakeAuthApi } }))
    }

    companion object {
        const val CODE = "123456"
        private const val EXPIRES_IN = 900L
        private const val TOKEN_TTL = 600L
    }
}
