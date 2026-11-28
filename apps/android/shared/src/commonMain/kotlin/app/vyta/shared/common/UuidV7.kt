package app.vyta.shared.common

import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Source of client-generated entity ids. */
fun interface IdGenerator {
    fun newId(): String
}

/**
 * UUIDv7 (RFC 9562) from the Kotlin stdlib, stamped with the injected clock.
 * Ids created in the same millisecond are not ordered relative to each other, so strict ordering of
 * operations relies on the outbox `seq`, not on the id.
 */
@OptIn(ExperimentalUuidApi::class)
class UuidV7Generator(
    private val clock: AppClock,
) : IdGenerator {
    override fun newId(): String =
        Uuid.generateV7NonMonotonicAt(Instant.fromEpochMilliseconds(clock.nowMillis())).toString()
}
