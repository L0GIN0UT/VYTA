package app.vyta.shared.common

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val THREADS = 8
private const val PER_THREAD = 2_000

class UuidV7ConcurrencyTest {
    @Test
    fun idsFromSeveralThreadsInOneMillisecondAreAllDistinctAndEachThreadSeesThemRising() {
        val generator = UuidV7Generator(MutableClock())
        val pool = Executors.newFixedThreadPool(THREADS)
        val start = CountDownLatch(1)
        val results =
            (1..THREADS).map {
                pool.submit<List<String>> {
                    start.await()
                    List(PER_THREAD) { generator.newId() }
                }
            }
        start.countDown()
        val perThread = results.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals(THREADS * PER_THREAD, perThread.flatten().toSet().size)
        perThread.forEach { assertEquals(it.sorted(), it) }
    }
}
