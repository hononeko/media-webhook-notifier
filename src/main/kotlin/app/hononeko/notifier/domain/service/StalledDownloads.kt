package app.hononeko.notifier.domain.service

import app.hononeko.notifier.domain.port.outbound.StateStorePort
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Remembers downloads whose tracking loop already ended as stalled (or hit the max polling limit), so retries and
 * reconciliation sweeps don't keep spawning duplicate download cards. Entries live in [StateStorePort], so they are
 * shared across replicas and protect tagless download clients too; download-client tags (`<tagPrefix>stalled`) back
 * this up across restarts and beyond the cooldown window.
 */
class StalledDownloads(
    private val stateStore: StateStorePort,
    val cooldownSeconds: Long = DEFAULT_COOLDOWN_SECONDS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        const val KEY_PREFIX = "tracker:stalled:"
        const val DEFAULT_COOLDOWN_MINUTES = 1440L
        const val DEFAULT_COOLDOWN_SECONDS = DEFAULT_COOLDOWN_MINUTES * 60L

        internal fun hashesOf(downloadId: String): List<String> =
            downloadId
                .split('|')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
    }

    @Serializable
    private data class Entry(
        val downloadedBytes: Long,
        val stalledAtMillis: Long
    )

    val isEnabled: Boolean get() = cooldownSeconds > 0L

    /** Marks every hash in [downloadId] as stalled for [cooldownSeconds]. No-op when disabled. */
    suspend fun markStalled(
        downloadId: String,
        downloadedBytes: Long = 0L
    ) {
        if (!isEnabled) return
        val now = clock()
        val encoded = Json.encodeToString(Entry.serializer(), Entry(downloadedBytes, now))
        hashesOf(downloadId).forEach { hash ->
            stateStore.set(KEY_PREFIX + hash, encoded, cooldownSeconds, now)
        }
    }

    /**
     * Returns `true` when suppression is enabled and every hash in [downloadId] is currently marked stalled.
     * A multi-item batch that mixes a previously stalled hash with a fresh one is not suppressed.
     */
    suspend fun isSuppressed(downloadId: String): Boolean {
        if (!isEnabled) return false
        val hashes = hashesOf(downloadId)
        if (hashes.isEmpty()) return false
        val now = clock()
        return hashes.all { hash -> stateStore.exists(KEY_PREFIX + hash, now) }
    }

    /** Removes stalled markers for every hash in [downloadId] (e.g. once it completes). */
    suspend fun clear(downloadId: String) {
        hashesOf(downloadId).forEach { hash ->
            stateStore.delete(KEY_PREFIX + hash)
        }
    }
}
