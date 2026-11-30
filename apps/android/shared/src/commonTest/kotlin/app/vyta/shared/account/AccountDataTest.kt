package app.vyta.shared.account

import app.cash.turbine.test
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.createHttpClient
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.profile.AccountDataProblem
import app.vyta.shared.presentation.profile.DeleteAccountEvent
import app.vyta.shared.presentation.profile.DeleteAccountViewModel
import app.vyta.shared.presentation.profile.ExportEffect
import app.vyta.shared.presentation.profile.ExportEvent
import app.vyta.shared.presentation.profile.ExportViewModel
import app.vyta.shared.presentation.runVmTest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val COMPLETE_JSON = """{"format":"vyta-export","end":{"row_counts":{"foods":0},"complete":true}}"""

/** Scripted [AccountDataApi]; every call is recorded as `format:dataset` or `delete`. */
private class ScriptedAccountData : AccountDataApi {
    val calls = mutableListOf<String>()
    var downloads = mutableMapOf<String?, AccountDataResult<ByteArray>>()
    var deleteResult: AccountDataResult<Unit> = AccountDataResult.Success(Unit)
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun download(format: ExportFormat, dataset: String?): AccountDataResult<ByteArray> {
        calls += "${format.name.lowercase()}:$dataset"
        gate?.await()
        return downloads[dataset] ?: AccountDataResult.Failure(AccountDataError.Network)
    }

    override suspend fun deleteAccount(password: String): AccountDataResult<Unit> {
        calls += "delete"
        return deleteResult
    }
}

class MapAccountDataProblemTest {
    @Test
    fun statusesAndCodesMapToTypedErrors() {
        assertEquals(AccountDataError.SessionExpired, mapAccountDataProblem(401, "token_invalid", null))
        assertEquals(AccountDataError.WrongPassword, mapAccountDataProblem(403, "invalid_password", null))
        assertEquals(AccountDataError.LastAdmin, mapAccountDataProblem(409, "last_admin", null))
        assertEquals(AccountDataError.RateLimited(60), mapAccountDataProblem(429, "rate_limited", 60))
        assertEquals(AccountDataError.Unavailable, mapAccountDataProblem(503, "temporarily_unavailable", 5))
        assertEquals(AccountDataError.Unknown(500, null), mapAccountDataProblem(500, null, null))
        // A 403 with another code is NOT a wrong password: no guess.
        assertEquals(AccountDataError.Unknown(403, "forbidden"), mapAccountDataProblem(403, "forbidden", null))
    }
}

class KtorAccountDataApiTest {
    private fun api(
        status: HttpStatusCode,
        body: String,
        seen: MutableList<String> = mutableListOf(),
    ): KtorAccountDataApi {
        val config = ApiConfig("https://api.test")
        val client =
            createHttpClient(
                MockEngine { request ->
                    seen += "${request.method.value} ${request.url.encodedPath}?${request.url.encodedQuery}"
                    if (status == HttpStatusCode.NoContent) {
                        respond("", status)
                    } else if (status.value >= HttpStatusCode.BadRequest.value) {
                        respond(body, status, headersOf(HttpHeaders.ContentType, "application/problem+json"))
                    } else {
                        respond(body, status)
                    }
                },
            )
        return KtorAccountDataApi(client, config)
    }

    @Test
    fun downloadsTheWholeJsonWithTheFormatQuery() =
        runTest {
            val seen = mutableListOf<String>()
            val result = api(HttpStatusCode.OK, COMPLETE_JSON, seen).download(ExportFormat.JSON, null)
            assertContentEquals(COMPLETE_JSON.encodeToByteArray(), (result as AccountDataResult.Success).value)
            assertEquals(listOf("GET /v1/me/export?format=json"), seen)
        }

    @Test
    fun csvAsksForADataset() =
        runTest {
            val seen = mutableListOf<String>()
            api(HttpStatusCode.OK, "a;b", seen).download(ExportFormat.CSV, "diary")
            assertEquals(listOf("GET /v1/me/export?format=csv&dataset=diary"), seen)
        }

    @Test
    fun aWrongPasswordIsTyped() =
        runTest {
            val result = api(HttpStatusCode.Forbidden, """{"code":"invalid_password"}""").deleteAccount("x")
            assertEquals(AccountDataResult.Failure(AccountDataError.WrongPassword), result)
        }

    @Test
    fun deletionSendsThePasswordAndAnswers204() =
        runTest {
            val seen = mutableListOf<String>()
            val result = api(HttpStatusCode.NoContent, "", seen).deleteAccount("secret")
            assertEquals(AccountDataResult.Success(Unit), result)
            assertEquals(listOf("POST /v1/me/delete?"), seen)
        }

    @Test
    fun anUnreachableServerIsANetworkError() =
        runTest {
            val config = ApiConfig("https://api.test")
            val client = createHttpClient(MockEngine { throw IllegalStateException("down") })
            val result = KtorAccountDataApi(client, config).download(ExportFormat.JSON, null)
            assertEquals(AccountDataResult.Failure(AccountDataError.Network), result)
        }
}

class AccountDataRepositoryTest {
    private val api = ScriptedAccountData()
    private val auth = FakeAuthRepository()
    private val repository = DefaultAccountDataRepository(api, auth, ManualClock())

    @Test
    fun jsonExportIsOneNamedFile() =
        runTest {
            api.downloads[null] = AccountDataResult.Success(COMPLETE_JSON.encodeToByteArray())
            val files = (repository.export(ExportFormat.JSON) as AccountDataResult.Success).value
            assertEquals(listOf("vyta-export-20261129.json"), files.map { it.name })
            assertEquals("application/json", files.single().mimeType)
        }

    @Test
    fun anInterruptedJsonIsNeverOffered() =
        runTest {
            api.downloads[null] =
                AccountDataResult.Success("""{"format":"vyta-export","foods":[{"id":""".encodeToByteArray())
            assertEquals(
                AccountDataResult.Failure(AccountDataError.Incomplete),
                repository.export(ExportFormat.JSON),
            )
        }

    @Test
    fun csvExportIsTheDiaryAndWaterTables() =
        runTest {
            api.downloads["diary"] = AccountDataResult.Success("d".encodeToByteArray())
            api.downloads["water"] = AccountDataResult.Success("w".encodeToByteArray())
            val files = (repository.export(ExportFormat.CSV) as AccountDataResult.Success).value
            assertEquals(
                listOf("vyta-export-20261129-diary.csv", "vyta-export-20261129-water.csv"),
                files.map { it.name },
            )
            assertEquals(listOf("csv:diary", "csv:water"), api.calls)
        }

    @Test
    fun aFailingSecondCsvTableFailsTheWholeExport() =
        runTest {
            api.downloads["diary"] = AccountDataResult.Success("d".encodeToByteArray())
            api.downloads["water"] = AccountDataResult.Failure(AccountDataError.RateLimited(10))
            assertEquals(
                AccountDataResult.Failure(AccountDataError.RateLimited(10)),
                repository.export(ExportFormat.CSV),
            )
        }

    @Test
    fun aSuccessfulDeletionSignsThePhoneOut() =
        runTest {
            repository.deleteAccount("pw")
            assertEquals(listOf("delete"), api.calls)
            assertEquals(listOf("logout"), auth.calls)
        }

    @Test
    fun aFailedDeletionKeepsTheSession() =
        runTest {
            api.deleteResult = AccountDataResult.Failure(AccountDataError.WrongPassword)
            repository.deleteAccount("pw")
            assertTrue(auth.calls.isEmpty())
        }

    @Test
    fun anEmptyPasswordNeverReachesTheServer() =
        runTest {
            val result = repository.deleteAccount("")
            assertEquals(AccountDataResult.Failure(AccountDataError.WrongPassword), result)
            assertTrue(api.calls.isEmpty())
        }
}

class AccountDataViewModelsTest {
    private val api = ScriptedAccountData()
    private val auth = FakeAuthRepository()
    private val repository = DefaultAccountDataRepository(api, auth, ManualClock())

    @Test
    fun exportSharesTheFilesWhenDone() =
        runVmTest {
            api.downloads[null] = AccountDataResult.Success(COMPLETE_JSON.encodeToByteArray())
            val vm = ExportViewModel(repository)
            vm.effects.test {
                vm.onEvent(ExportEvent.Start)
                val share = assertIs<ExportEffect.Share>(awaitItem())
                assertEquals(1, share.files.size)
            }
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun exportShowsABusyStateAndCancelStopsIt() =
        runVmTest {
            api.gate = CompletableDeferred()
            val vm = ExportViewModel(repository)
            vm.onEvent(ExportEvent.Start)
            assertTrue(vm.state.value.busy)
            vm.onEvent(ExportEvent.Start)
            assertEquals(1, api.calls.size)
            vm.onEvent(ExportEvent.Cancel)
            assertFalse(vm.state.value.busy)
            assertNull(vm.state.value.problem)
        }

    @Test
    fun exportFailureIsShownAndRetryable() =
        runVmTest {
            val vm = ExportViewModel(repository)
            vm.onEvent(ExportEvent.Start)
            assertEquals(AccountDataProblem.TRY_AGAIN, vm.state.value.problem)
            api.downloads[null] = AccountDataResult.Success(COMPLETE_JSON.encodeToByteArray())
            vm.onEvent(ExportEvent.Start)
            assertNull(vm.state.value.problem)
        }

    @Test
    fun aShareThatCouldNotBeStartedIsShownAsAFailure() =
        runVmTest {
            val vm = ExportViewModel(repository)
            vm.onEvent(ExportEvent.ShareFailed)
            assertEquals(AccountDataProblem.TRY_AGAIN, vm.state.value.problem)
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun deleteNeedsTheTickThePasswordAndANetwork() =
        runVmTest {
            val online = MutableStateFlow(true)
            val vm = DeleteAccountViewModel(repository, online)
            vm.onEvent(DeleteAccountEvent.Delete)
            assertTrue(api.calls.isEmpty())
            vm.onEvent(DeleteAccountEvent.ToggleConfirmed)
            vm.onEvent(DeleteAccountEvent.Delete)
            assertTrue(api.calls.isEmpty())
            vm.onEvent(DeleteAccountEvent.PasswordChanged("pw"))
            online.value = false
            assertFalse(vm.state.value.canDelete)
            vm.onEvent(DeleteAccountEvent.Delete)
            assertTrue(api.calls.isEmpty())
            online.value = true
            assertTrue(vm.state.value.canDelete)
            vm.onEvent(DeleteAccountEvent.Delete)
            assertEquals(listOf("delete"), api.calls)
            assertEquals(listOf("logout"), auth.calls)
        }

    @Test
    fun dismissingTheSheetForgetsThePasswordAndTheTick() =
        runVmTest {
            val vm = DeleteAccountViewModel(repository, MutableStateFlow(true))
            vm.onEvent(DeleteAccountEvent.ToggleConfirmed)
            vm.onEvent(DeleteAccountEvent.PasswordChanged("secret"))
            vm.onEvent(DeleteAccountEvent.Dismissed)
            assertEquals("", vm.state.value.password)
            assertFalse(vm.state.value.confirmed)
        }

    @Test
    fun aWrongPasswordIsShownAndNothingIsDeleted() =
        runVmTest {
            api.deleteResult = AccountDataResult.Failure(AccountDataError.WrongPassword)
            val vm = DeleteAccountViewModel(repository, MutableStateFlow(true))
            vm.onEvent(DeleteAccountEvent.ToggleConfirmed)
            vm.onEvent(DeleteAccountEvent.PasswordChanged("nope"))
            vm.onEvent(DeleteAccountEvent.Delete)
            assertEquals(AccountDataProblem.WRONG_PASSWORD, vm.state.value.problem)
            assertEquals("", vm.state.value.password, "a refused password is not kept in memory")
            assertFalse(vm.state.value.deleting)
            assertTrue(auth.calls.isEmpty())
            vm.onEvent(DeleteAccountEvent.PasswordChanged("nope2"))
            assertNull(vm.state.value.problem)
        }
}
