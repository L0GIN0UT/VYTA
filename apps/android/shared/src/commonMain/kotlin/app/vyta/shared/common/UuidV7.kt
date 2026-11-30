package app.vyta.shared.common

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Source of client-generated entity ids. */
fun interface IdGenerator {
    fun newId(): String
}

/**
 * UUIDv7 (RFC 9562) stamped with the injected clock. Ids are monotonic: those made in the same millisecond (or after
 * the clock went backwards) are ordered by a 12-bit counter in the `rand_a` field, so the order of operations is kept
 * even where the server clamps timestamps and has to break a tie by op id. Safe to call from several threads: the
 * (millisecond, counter) pair is one atomic value advanced by compare-and-set, so no two ids share it.
 */
@OptIn(ExperimentalUuidApi::class, ExperimentalAtomicApi::class)
class UuidV7Generator(
    private val clock: AppClock,
) : IdGenerator {
    /** `millis shl COUNTER_BITS or counter` of the last id handed out. */
    private val last = AtomicLong(0L)

    override fun newId(): String {
        while (true) {
            val previous = last.load()
            val previousMillis = previous shr COUNTER_BITS
            val previousCounter = (previous and COUNTER_MASK).toInt()
            val now = maxOf(clock.nowMillis(), previousMillis)
            val (millis, counter) =
                when {
                    now > previousMillis -> now to 0
                    previousCounter < MAX_COUNTER -> previousMillis to previousCounter + 1
                    else -> (previousMillis + 1) to 0 // 4096 ids in one millisecond: borrow the next one
                }
            if (last.compareAndSet(
                    previous,
                    (millis shl COUNTER_BITS) or counter.toLong(),
                )
            ) {
                return build(millis, counter)
            }
        }
    }

    private fun build(millis: Long, counter: Int): String {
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
        const val COUNTER_BITS = 12
        const val COUNTER_MASK = 0xFFFL
        const val VERSION_BYTE = 6
        const val COUNTER_BYTE = 7
        const val VARIANT_BYTE = 8
        const val VERSION_7 = 0x70
        const val VARIANT_KEEP = 0x3F
        const val VARIANT_RFC = 0x80
        const val MAX_COUNTER = 0xFFF
    }
}
