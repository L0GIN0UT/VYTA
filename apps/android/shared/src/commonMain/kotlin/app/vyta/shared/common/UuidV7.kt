package app.vyta.shared.common

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Source of client-generated entity ids. */
fun interface IdGenerator {
    fun newId(): String
}

/**
 * UUIDv7 (RFC 9562) stamped with the injected clock. Ids are monotonic: those made in the same millisecond (or after
 * the clock went backwards) are ordered by a 12-bit counter in the `rand_a` field, so the order of operations is kept
 * even where the server clamps timestamps and has to break a tie by op id. Meant for one writer at a time (ids are made
 * inside database transactions, which are serial).
 */
@OptIn(ExperimentalUuidApi::class)
class UuidV7Generator(
    private val clock: AppClock,
) : IdGenerator {
    private var lastMillis = -1L
    private var counter = 0

    override fun newId(): String {
        var millis = maxOf(clock.nowMillis(), lastMillis)
        if (millis == lastMillis) {
            counter++
            if (counter > MAX_COUNTER) {
                millis++
                counter = 0
            }
        } else {
            counter = 0
        }
        lastMillis = millis
        val bytes = Uuid.random().toByteArray()
        for (i in 0 until TIMESTAMP_BYTES) bytes[i] = (millis shr (BITS_PER_BYTE * (TIMESTAMP_BYTES - 1 - i))).toByte()
        bytes[VERSION_BYTE] = (VERSION_7 or (counter shr BITS_PER_BYTE)).toByte()
        bytes[COUNTER_BYTE] = counter.toByte()
        bytes[VARIANT_BYTE] = ((bytes[VARIANT_BYTE].toInt() and VARIANT_KEEP) or VARIANT_RFC).toByte()
        return Uuid.fromByteArray(bytes).toString()
    }

    private companion object {
        const val TIMESTAMP_BYTES = 6
        const val BITS_PER_BYTE = 8
        const val VERSION_BYTE = 6
        const val COUNTER_BYTE = 7
        const val VARIANT_BYTE = 8
        const val VERSION_7 = 0x70
        const val VARIANT_KEEP = 0x3F
        const val VARIANT_RFC = 0x80
        const val MAX_COUNTER = 0xFFF
    }
}
