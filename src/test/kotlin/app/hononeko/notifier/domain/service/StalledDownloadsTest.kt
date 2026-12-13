package app.hononeko.notifier.domain.service

import app.hononeko.notifier.adapter.outbound.state.InMemoryStateStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StalledDownloadsTest {
    @Test
    fun `should suppress a stalled hash until cooldown expires or it is cleared`() =
        runTest {
            var now = 1_000_000L
            val store = InMemoryStateStore()
            val stalled = StalledDownloads(stateStore = store, cooldownSeconds = 60L, clock = { now })

            assertFalse(stalled.isSuppressed("abc123"))

            stalled.markStalled("  ABC123  ", downloadedBytes = 5_710_000_000L)
            assertTrue(stalled.isSuppressed("abc123"))
            assertTrue(stalled.isSuppressed("ABC123"))

            // Still suppressed just before TTL
            now += 59_000L
            assertTrue(stalled.isSuppressed("abc123"))

            // Expired after cooldown
            now += 2_000L
            assertFalse(stalled.isSuppressed("abc123"))

            // Explicit clear removes immediately
            stalled.markStalled("abc123")
            assertTrue(stalled.isSuppressed("abc123"))
            stalled.clear("abc123")
            assertFalse(stalled.isSuppressed("abc123"))
        }

    @Test
    fun `should suppress multi-hash batches only when every hash in the batch is stalled`() =
        runTest {
            val stalled = StalledDownloads(stateStore = InMemoryStateStore(), cooldownSeconds = 3600L)

            stalled.markStalled("ep1|ep2")

            assertTrue(stalled.isSuppressed("ep1"))
            assertTrue(stalled.isSuppressed("ep2"))
            assertTrue(stalled.isSuppressed("ep1|ep2"))
            assertFalse(stalled.isSuppressed("ep1|ep3"), "a batch containing a fresh download must not be suppressed")
            assertFalse(stalled.isSuppressed("   "))
        }

    @Test
    fun `should no-op when cooldown is zero or negative`() =
        runTest {
            val disabled = StalledDownloads(stateStore = InMemoryStateStore(), cooldownSeconds = 0L)

            assertFalse(disabled.isEnabled)
            disabled.markStalled("abc123")
            assertFalse(disabled.isSuppressed("abc123"))
        }
}
