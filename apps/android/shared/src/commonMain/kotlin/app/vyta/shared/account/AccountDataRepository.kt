package app.vyta.shared.account

import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.AuthValidation
import app.vyta.shared.common.AppClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Export and deletion of the signed-in account. The export is complete only if the server's stream ended with its
 * closing marker; an interrupted file is an error, never something to hand to the share sheet.
 */
interface AccountDataRepository {
    suspend fun export(format: ExportFormat): AccountDataResult<List<ExportFile>>

    /** Deletes the account on the server; on success the phone is signed out and its data wiped, like on sign-out. */
    suspend fun deleteAccount(password: String): AccountDataResult<Unit>
}

class DefaultAccountDataRepository(
    private val api: AccountDataApi,
    private val auth: AuthRepository,
    private val clock: AppClock,
) : AccountDataRepository {
    override suspend fun export(format: ExportFormat): AccountDataResult<List<ExportFile>> {
        val stamp = stamp()
        return when (format) {
            ExportFormat.JSON -> exportJson(stamp)
            ExportFormat.CSV -> exportCsv(stamp)
        }
    }

    private suspend fun exportJson(stamp: String): AccountDataResult<List<ExportFile>> =
        when (val result = api.download(ExportFormat.JSON, null)) {
            is AccountDataResult.Failure -> {
                result
            }

            is AccountDataResult.Success -> {
                if (isComplete(result.value)) {
                    AccountDataResult.Success(listOf(ExportFile("vyta-export-$stamp.json", MIME_JSON, result.value)))
                } else {
                    AccountDataResult.Failure(AccountDataError.Incomplete)
                }
            }
        }

    private suspend fun exportCsv(stamp: String): AccountDataResult<List<ExportFile>> {
        val files = mutableListOf<ExportFile>()
        for (dataset in CSV_DATASETS) {
            when (val result = api.download(ExportFormat.CSV, dataset)) {
                is AccountDataResult.Failure -> {
                    return result
                }

                is AccountDataResult.Success -> {
                    files += ExportFile("vyta-export-$stamp-$dataset.csv", MIME_CSV, result.value)
                }
            }
        }
        return AccountDataResult.Success(files)
    }

    override suspend fun deleteAccount(password: String): AccountDataResult<Unit> {
        if (password.isEmpty() || password.length > AuthValidation.PASSWORD_MAX) {
            return AccountDataResult.Failure(AccountDataError.WrongPassword)
        }
        val result = api.deleteAccount(password)
        if (result is AccountDataResult.Success) auth.logout()
        return result
    }

    private fun stamp(): String {
        val date: LocalDate = Instant.fromEpochMilliseconds(clock.nowMillis()).toLocalDateTime(clock.timeZone()).date
        return date.toString().replace("-", "")
    }

    companion object {
        const val MIME_JSON = "application/json"
        const val MIME_CSV = "text/csv"
        private val CSV_DATASETS = listOf("diary", "water")
        private const val TAIL_BYTES = 512
        private val COMPLETE_MARKER = Regex("\"complete\"\\s*:\\s*true")

        /** The document must end with `"end": {"row_counts": {...}, "complete": true}` (docs/api/account.md). */
        internal fun isComplete(json: ByteArray): Boolean {
            val tail = json.copyOfRange(maxOf(0, json.size - TAIL_BYTES), json.size).decodeToString()
            return COMPLETE_MARKER.containsMatchIn(tail)
        }
    }
}
