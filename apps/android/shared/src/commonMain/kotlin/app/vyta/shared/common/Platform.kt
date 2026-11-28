package app.vyta.shared.common

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.random.Random
import kotlin.time.Instant

private const val MINUTES_PER_HOUR = 60

/** Injectable time source so tests (and the sync engine) never depend on the wall clock. */
interface AppClock {
    fun nowMillis(): Long

    fun timeZone(): TimeZone
}

fun AppClock.today(): LocalDate = localDateTime().date

/** Minutes since local midnight, 0..1439. */
fun AppClock.minuteOfDay(): Int {
    val time = localDateTime().time
    return time.hour * MINUTES_PER_HOUR + time.minute
}

private fun AppClock.localDateTime() = Instant.fromEpochMilliseconds(nowMillis()).toLocalDateTime(timeZone())

object SystemAppClock : AppClock {
    override fun nowMillis(): Long =
        kotlin.time.Clock.System
            .now()
            .toEpochMilliseconds()

    override fun timeZone(): TimeZone = TimeZone.currentSystemDefault()
}

/** Source of client-generated entity ids. */
fun interface IdGenerator {
    fun newId(): String
}

/**
 * UUIDv7 (RFC 9562): 48-bit unix-ms timestamp, version 7, 74 random bits.
 * Stateless, hence thread-safe; ids created in the same millisecond are ordered randomly relative to
 * each other, so strict ordering of operations relies on the outbox `seq`, not on the id.
 */
class UuidV7Generator(
    private val clock: AppClock,
    private val random: Random = Random.Default,
) : IdGenerator {
    override fun newId(): String = uuidV7(clock.nowMillis(), random)
}

private const val TIMESTAMP_HEX_LENGTH = 12
private const val RAND_A_BITS = 12
private const val RAND_B_HEX_LENGTH = 15
private const val VARIANT_BASE = 0x8
private const val VARIANT_RANGE = 4
private const val NIBBLE_BITS = 4
private const val HEX_RADIX = 16

@Suppress("MagicNumber")
fun uuidV7(millis: Long, random: Random): String {
    val timestamp = millis.toString(HEX_RADIX).padStart(TIMESTAMP_HEX_LENGTH, '0').takeLast(TIMESTAMP_HEX_LENGTH)
    val randA = random.nextBits(RAND_A_BITS).toString(HEX_RADIX).padStart(3, '0')
    val variant = (VARIANT_BASE + random.nextInt(VARIANT_RANGE)).toString(HEX_RADIX)
    val randB =
        buildString {
            repeat(RAND_B_HEX_LENGTH) { append(random.nextBits(NIBBLE_BITS).toString(HEX_RADIX)) }
        }
    val hex = "$timestamp" + "7" + randA + variant + randB
    return buildString {
        append(hex, 0, 8).append('-')
        append(hex, 8, 12).append('-')
        append(hex, 12, 16).append('-')
        append(hex, 16, 20).append('-')
        append(hex, 20, 32)
    }
}
