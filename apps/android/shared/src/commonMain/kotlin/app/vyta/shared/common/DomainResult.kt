package app.vyta.shared.common

/** Typed error at the use-case/repository boundary. User-facing text is mapped in the UI layer. */
sealed interface DomainError {
    data class NotFound(
        val entity: String,
        val id: String,
    ) : DomainError

    /** [field] names the offending input, e.g. "grams", "name", "portion". */
    data class Invalid(
        val field: String,
    ) : DomainError

    /** The edit needs the first full sync of this account to finish first (e.g. meal slots on a fresh install). */
    data object SyncPending : DomainError
}

sealed interface DomainResult<out T> {
    data class Success<out T>(
        val value: T,
    ) : DomainResult<T>

    data class Failure(
        val error: DomainError,
    ) : DomainResult<Nothing>
}

fun invalid(field: String): DomainResult.Failure = DomainResult.Failure(DomainError.Invalid(field))

fun notFound(entity: String, id: String): DomainResult.Failure = DomainResult.Failure(DomainError.NotFound(entity, id))

inline fun <T, R> DomainResult<T>.map(transform: (T) -> R): DomainResult<R> =
    when (this) {
        is DomainResult.Success -> DomainResult.Success(transform(value))
        is DomainResult.Failure -> this
    }

inline fun <T, R> DomainResult<T>.flatMap(transform: (T) -> DomainResult<R>): DomainResult<R> =
    when (this) {
        is DomainResult.Success -> transform(value)
        is DomainResult.Failure -> this
    }

inline fun <T> DomainResult<T>.getOrElse(onFailure: (DomainResult.Failure) -> T): T =
    when (this) {
        is DomainResult.Success -> value
        is DomainResult.Failure -> onFailure(this)
    }
