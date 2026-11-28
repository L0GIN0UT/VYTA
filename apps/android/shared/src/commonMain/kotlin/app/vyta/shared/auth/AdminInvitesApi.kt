package app.vyta.shared.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType

interface AdminInvitesApi {
    suspend fun create(
        expiresInDays: Int = CreateInviteRequest.DEFAULT_INVITE_DAYS,
        note: String? = null,
    ): AuthResult<CreatedInvite>

    suspend fun list(limit: Int = DEFAULT_PAGE, cursor: String? = null): AuthResult<InviteList>

    suspend fun revoke(id: String): AuthResult<Unit>

    companion object {
        const val DEFAULT_PAGE = 50
    }
}

class KtorAdminInvitesApi(
    private val client: HttpClient,
    private val config: ApiConfig,
) : AdminInvitesApi {
    override suspend fun create(expiresInDays: Int, note: String?): AuthResult<CreatedInvite> =
        client.callJson {
            method = HttpMethod.Post
            url(config.url("/v1/admin/invites"))
            contentType(ContentType.Application.Json)
            setBody(CreateInviteRequest(expiresInDays, note))
        }

    override suspend fun list(limit: Int, cursor: String?): AuthResult<InviteList> =
        client.callJson {
            method = HttpMethod.Get
            url(config.url("/v1/admin/invites"))
            parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
        }

    override suspend fun revoke(id: String): AuthResult<Unit> =
        client.callJson {
            method = HttpMethod.Delete
            url(config.url("/v1/admin/invites/$id"))
        }
}
