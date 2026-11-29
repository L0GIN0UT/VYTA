package app.vyta.shared.auth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Json configuration shared by all auth/invite wire traffic and local persistence. */
val AuthJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

@Serializable
data class User(
    val id: String,
    val email: String,
    val role: String,
)

@Serializable
data class SessionDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("expires_in") val expiresIn: Long,
    val user: User,
) {
    override fun toString() = "SessionDto(user=$user, tokens=<redacted>)"
}

@Serializable
data class MeResponse(
    val id: String,
    val email: String,
    val role: String,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class RegisterStartRequest(
    @SerialName("invite_code") val inviteCode: String,
    val email: String,
) {
    override fun toString() = "RegisterStartRequest(<redacted>)"
}

/** Used for both `register/verify` and `password/verify`: the 6-digit code that was mailed to [email]. */
@Serializable
data class VerifyCodeRequest(
    val email: String,
    val code: String,
) {
    override fun toString() = "VerifyCodeRequest(<redacted>)"
}

@Serializable
data class RegistrationTokenResponse(
    @SerialName("registration_token") val registrationToken: String,
    @SerialName("expires_in_s") val expiresInSeconds: Long,
) {
    override fun toString() = "RegistrationTokenResponse(<redacted>)"
}

@Serializable
data class ResetTokenResponse(
    @SerialName("reset_token") val resetToken: String,
    @SerialName("expires_in_s") val expiresInSeconds: Long,
) {
    override fun toString() = "ResetTokenResponse(<redacted>)"
}

@Serializable
data class RegisterCompleteRequest(
    @SerialName("registration_token") val registrationToken: String,
    val password: String,
) {
    override fun toString() = "RegisterCompleteRequest(<redacted>)"
}

@Serializable
data class ForgotPasswordRequest(
    val email: String,
) {
    override fun toString() = "ForgotPasswordRequest(<redacted>)"
}

@Serializable
data class ResetPasswordRequest(
    @SerialName("reset_token") val resetToken: String,
    @SerialName("new_password") val newPassword: String,
) {
    override fun toString() = "ResetPasswordRequest(<redacted>)"
}

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
) {
    override fun toString() = "LoginRequest(<redacted>)"
}

@Serializable
data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
) {
    override fun toString() = "RefreshRequest(<redacted>)"
}

@Serializable
data class LogoutRequest(
    @SerialName("refresh_token") val refreshToken: String,
) {
    override fun toString() = "LogoutRequest(<redacted>)"
}

@Serializable
data class ProblemDetails(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val code: String? = null,
)

@Serializable
data class CreateInviteRequest(
    @SerialName("expires_in_days") val expiresInDays: Int = DEFAULT_INVITE_DAYS,
    val note: String? = null,
) {
    companion object {
        const val DEFAULT_INVITE_DAYS = 7
    }
}

/** The plain `code` is only ever returned by the create call. */
@Serializable
data class CreatedInvite(
    val id: String,
    val code: String,
    @SerialName("expires_at") val expiresAt: String,
    val note: String? = null,
) {
    override fun toString() = "CreatedInvite(id=$id, code=<redacted>)"
}

/** `status` is one of active, used, expired, revoked; kept as String so unknown values never break parsing. */
@Serializable
data class InviteItem(
    val id: String,
    val note: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("expires_at") val expiresAt: String,
    val status: String,
    @SerialName("used_by_email") val usedByEmail: String? = null,
)

@Serializable
data class InviteList(
    val items: List<InviteItem>,
    @SerialName("next_cursor") val nextCursor: String? = null,
)
