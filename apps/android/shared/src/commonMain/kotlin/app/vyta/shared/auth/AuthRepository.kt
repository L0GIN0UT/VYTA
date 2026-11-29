package app.vyta.shared.auth

import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val currentUser: StateFlow<SessionState>

    /** Loads the persisted session into [currentUser]; call once on app start. */
    suspend fun restore()

    suspend fun register(
        inviteCode: String,
        email: String,
        password: String,
    ): AuthResult<User>

    suspend fun login(email: String, password: String): AuthResult<User>

    /** Always clears the local session, even if the network call fails. */
    suspend fun logout()
}

class DefaultAuthRepository(
    private val api: AuthApi,
    private val sessions: SessionManager,
) : AuthRepository {
    override val currentUser: StateFlow<SessionState> get() = sessions.state

    override suspend fun restore() = sessions.restore()

    override suspend fun register(
        inviteCode: String,
        email: String,
        password: String,
    ): AuthResult<User> {
        val code = InviteCode.normalize(inviteCode)
        val mail = AuthValidation.normalizeEmail(email)
        val rejected =
            when {
                !InviteCode.isValid(code) -> AuthError.InviteInvalid
                !AuthValidation.isValidEmail(mail) -> AuthError.InvalidEmail
                !AuthValidation.isValidNewPassword(password) -> AuthError.WeakPassword
                else -> null
            }
        if (rejected != null) return AuthResult.Failure(rejected)
        return establish(api.register(RegisterRequest(code, mail, password)))
    }

    override suspend fun login(email: String, password: String): AuthResult<User> {
        val mail = AuthValidation.normalizeEmail(email)
        val rejected =
            when {
                !AuthValidation.isValidEmail(mail) -> AuthError.InvalidEmail
                password.isEmpty() || password.length > AuthValidation.PASSWORD_MAX -> AuthError.InvalidCredentials
                else -> null
            }
        if (rejected != null) return AuthResult.Failure(rejected)
        return establish(api.login(LoginRequest(mail, password)))
    }

    override suspend fun logout() {
        val refresh = sessions.refreshToken()
        sessions.clear()
        if (refresh != null) api.logout(refresh)
    }

    private suspend fun establish(result: AuthResult<SessionDto>): AuthResult<User> =
        when (result) {
            is AuthResult.Success -> {
                sessions.startSession(result.value)
                AuthResult.Success(result.value.user)
            }

            is AuthResult.Failure -> {
                result
            }
        }
}
