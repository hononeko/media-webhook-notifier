package app.hononeko.notifier.domain.service

import app.hononeko.notifier.adapter.outbound.state.InMemoryStateStore
import app.hononeko.notifier.adapter.outbound.tracker.InMemoryActiveTrackerStore
import app.hononeko.notifier.domain.error.DomainError
import app.hononeko.notifier.domain.model.AppSource
import app.hononeko.notifier.domain.model.DownloadItemProgress
import app.hononeko.notifier.domain.model.DownloadState
import app.hononeko.notifier.domain.model.MediaPayload
import app.hononeko.notifier.domain.model.NotificationHandle
import app.hononeko.notifier.domain.model.TrackingStart
import app.hononeko.notifier.domain.port.inbound.TrackDownloadUseCase
import app.hononeko.notifier.domain.port.outbound.DownloadClientPort
import app.hononeko.notifier.testing.RecordingPublisher
import arrow.core.Either
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
/** The publisher these tests expect: Telegram-like ids the resume tags are checked against. */
private fun newPublisher(shouldFailStart: Boolean = false) =
    RecordingPublisher(
        providerId = "telegram",
        chatId = "chat123",
        sentMessageId = "msg_send",
        liveMessageId = "msg_live",
        shouldFailStart = shouldFailStart
    )

class DownloadReconciliationServiceTest {
    @Test
    fun `should resume existing tracked torrent without sending duplicate initial card`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val resumedExistingCalls = Collections.synchronizedList(mutableListOf<Pair<String, NotificationHandle>>())
            val newTrackCalls = Collections.synchronizedList(mutableListOf<String>())

            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> {
                        newTrackCalls.add(hash)
                        return Either.Right(TrackingStart.STARTED)
                    }

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumedExistingCalls.add(hash to handle)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val torrentWithTags =
                DownloadItemProgress(
                    id = "hash_with_tag",
                    name = "Severance.S02E01",
                    progressPercent = 60.0,
                    progressRatio = 0.6,
                    downloadSpeedBytesPerSec = 1000000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 60L,
                    totalSizeBytes = 1000000000L,
                    downloadedBytes = 600000000L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("tv-sonarr", "mwn_msg:48201", "mwn_photo:1")
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(torrentWithTags)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrentWithTags))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val resumedCount = reconciliationService.reconcile()
            assertEquals(1, resumedCount)
            assertEquals(1, reconciliationService.resumedCount)
            assertEquals(1, reconciliationService.runCount)
            assertEquals("hash_with_tag", resumedExistingCalls.first().first)
            assertEquals("48201", resumedExistingCalls.first().second.messageReferenceId)
            assertEquals("chat123", resumedExistingCalls.first().second.channelOrChatId)
            assertTrue(resumedExistingCalls.first().second.isPhoto)
            assertEquals(0, newTrackCalls.size)
        }

    @Test
    fun `should prioritize mwn_chat tag over default channel when present`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val resumedExistingCalls = Collections.synchronizedList(mutableListOf<Pair<String, NotificationHandle>>())

            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> = Either.Right(TrackingStart.STARTED)

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumedExistingCalls.add(hash to handle)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val torrentWithChatTag =
                DownloadItemProgress(
                    id = "hash_custom_chat",
                    name = "Custom.Movie",
                    progressPercent = 50.0,
                    progressRatio = 0.5,
                    downloadSpeedBytesPerSec = 1000000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 60L,
                    totalSizeBytes = 1000000000L,
                    downloadedBytes = 500000000L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("mwn_msg:9999", "mwn_photo:0", "mwn_chat:-100123456789", "mwn_topic:42")
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(torrentWithChatTag)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrentWithChatTag))
                }

            val service =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val resumedCount = service.reconcile()
            assertEquals(1, resumedCount)
            assertEquals("-100123456789", resumedExistingCalls.first().second.channelOrChatId)
            assertEquals("9999", resumedExistingCalls.first().second.messageReferenceId)
            assertEquals(42L, resumedExistingCalls.first().second.topicId)
            assertEquals(false, resumedExistingCalls.first().second.isPhoto)
        }

    @Test
    fun `should start new track for active download missing mwn tags`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val newTrackCalls = Collections.synchronizedList(mutableListOf<String>())
            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> {
                        newTrackCalls.add(hash)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val untrackedTorrent =
                DownloadItemProgress(
                    id = "hash_untracked",
                    name = "New.Movie.2026",
                    progressPercent = 10.0,
                    progressRatio = 0.1,
                    downloadSpeedBytesPerSec = 500000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 300L,
                    totalSizeBytes = 2000000000L,
                    downloadedBytes = 200000000L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("radarr")
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(untrackedTorrent)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(untrackedTorrent))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val count = reconciliationService.reconcile()
            assertEquals(1, count)
            assertEquals(1, newTrackCalls.size)
            assertEquals("hash_untracked", newTrackCalls.first())
        }

    @Test
    fun `should skip torrents already tracked in store or with blank hashes`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val trackCalls = Collections.synchronizedList(mutableListOf<String>())
            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> {
                        trackCalls.add(hash)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val torrent =
                DownloadItemProgress(
                    id = "already_tracked",
                    name = "Show",
                    progressPercent = 50.0,
                    progressRatio = 0.5,
                    downloadSpeedBytesPerSec = 1000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 10L,
                    totalSizeBytes = 1000L,
                    downloadedBytes = 500L,
                    state = DownloadState.DOWNLOADING
                )
            val blankTorrent =
                DownloadItemProgress(
                    id = "   ",
                    name = "Blank",
                    progressPercent = 0.0,
                    progressRatio = 0.0,
                    downloadSpeedBytesPerSec = 0L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    totalSizeBytes = 0L,
                    downloadedBytes = 0L,
                    state = DownloadState.DOWNLOADING
                )

            // Register in store beforehand
            val session =
                app.hononeko.notifier.domain.model.ActiveTrackerSession(
                    hash = "already_tracked",
                    payload =
                        MediaPayload.ArrGrab(
                            source = AppSource.SONARR,
                            downloadId = "already_tracked",
                            title = "Show",
                            seriesOrMovieTitle = "Show"
                        ),
                    handle = NotificationHandle("telegram", "chat", "msg"),
                    isPhoto = false,
                    job = kotlinx.coroutines.Job()
                )
            store.register(session)

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(torrent)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrent, blankTorrent))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val count = reconciliationService.reconcile()
            assertEquals(0, count)
            assertEquals(0, trackCalls.size)
        }

    @Test
    fun `should handle disabled state, client errors, and use case failures gracefully`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            // 1. Disabled state
            val disabledService =
                DownloadReconciliationService(
                    downloadClient =
                        object : DownloadClientPort {
                            override suspend fun getProgress(
                                hash: String
                            ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                            override suspend fun getActiveDownloads(
                                filter: String
                            ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                                Either.Right(emptyList())
                        },
                    trackDownloadUseCase = { _, _ -> Either.Right(TrackingStart.STARTED) },
                    activeTrackerStore = store,
                    notificationPublisher = publisher,
                    config = ReconciliationConfig(enabled = false)
                )
            assertEquals(0, disabledService.reconcile())
            assertNull(disabledService.start(this))

            // 2. Client query error
            val failingClientService =
                DownloadReconciliationService(
                    downloadClient =
                        object : DownloadClientPort {
                            override suspend fun getProgress(
                                hash: String
                            ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                            override suspend fun getActiveDownloads(
                                filter: String
                            ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                                Either.Left(
                                    DomainError.DownloadClientError.ConnectionFailed(
                                        "http://fail",
                                        RuntimeException("Boom")
                                    )
                                )
                        },
                    trackDownloadUseCase = { _, _ -> Either.Right(TrackingStart.STARTED) },
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )
            assertEquals(0, failingClientService.reconcile())

            // 3. Track use case failure
            val failingTrackService =
                DownloadReconciliationService(
                    downloadClient =
                        object : DownloadClientPort {
                            override suspend fun getProgress(
                                hash: String
                            ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                            override suspend fun getActiveDownloads(
                                filter: String
                            ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                                Either.Right(
                                    listOf(
                                        DownloadItemProgress(
                                            id = "hash_fail",
                                            name = "Fail",
                                            progressPercent = 10.0,
                                            progressRatio = 0.1,
                                            downloadSpeedBytesPerSec = 0L,
                                            uploadSpeedBytesPerSec = 0L,
                                            etaSeconds = 0L,
                                            totalSizeBytes = 100L,
                                            downloadedBytes = 10L,
                                            state = DownloadState.DOWNLOADING
                                        )
                                    )
                                )
                        },
                    trackDownloadUseCase = { _, _ ->
                        Either.Left(DomainError.NotificationError.DeliveryFailed("test", "Fail"))
                    },
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )
            assertEquals(0, failingTrackService.reconcile())
        }

    @Test
    fun `should run startup sync and periodic loops when started`() =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            val testScope = TestScope(testDispatcher)

            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val torrent =
                DownloadItemProgress(
                    id = "hash_periodic",
                    name = "Show",
                    progressPercent = 20.0,
                    progressRatio = 0.2,
                    downloadSpeedBytesPerSec = 1000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 100L,
                    totalSizeBytes = 10000L,
                    downloadedBytes = 2000L,
                    state = DownloadState.DOWNLOADING
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(torrent)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrent))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = { _, _ -> Either.Right(TrackingStart.STARTED) },
                    activeTrackerStore = store,
                    notificationPublisher = publisher,
                    config = ReconciliationConfig(intervalMinutes = 1)
                )

            val job = reconciliationService.start(testScope)
            assertTrue(job != null)

            // Startup sync executed
            testScope.advanceTimeBy(100L)
            assertEquals(1L, reconciliationService.runCount)

            // Periodic tick after 1 minute (60,000 ms)
            testScope.advanceTimeBy(61000L)
            assertEquals(2L, reconciliationService.runCount)

            job.cancel()
        }

    @Test
    fun `should group untracked torrents with same mwn_msg tag into a single trackExisting call`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val resumedCalls = Collections.synchronizedList(mutableListOf<Pair<String, MediaPayload.ArrGrab>>())
            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> = Either.Right(TrackingStart.STARTED)

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumedCalls.add(hash to payload)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val torrent1 =
                DownloadItemProgress(
                    id = "hash_ep01",
                    name = "Severance.S02E01.1080p",
                    progressPercent = 40.0,
                    progressRatio = 0.4,
                    downloadSpeedBytesPerSec = 1000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 100L,
                    totalSizeBytes = 1000L,
                    downloadedBytes = 400L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("mwn_msg:5555", "mwn_photo:1", "mwn_chat:chat123")
                )
            val torrent2 =
                DownloadItemProgress(
                    id = "hash_ep02",
                    name = "Severance.S02E02.1080p",
                    progressPercent = 60.0,
                    progressRatio = 0.6,
                    downloadSpeedBytesPerSec = 1000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 100L,
                    totalSizeBytes = 2000L,
                    downloadedBytes = 1200L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("mwn_msg:5555", "mwn_photo:1", "mwn_chat:chat123")
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrent1, torrent2))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val count = reconciliationService.reconcile()
            assertEquals(1, count)
            assertEquals(1, resumedCalls.size)
            val (hash, payload) = resumedCalls.first()
            assertEquals("hash_ep01|hash_ep02", hash)
            assertEquals("hash_ep01|hash_ep02", payload.downloadId)
            assertEquals(listOf("hash_ep01", "hash_ep02"), payload.downloadIds)
            assertEquals(listOf(1, 2), payload.episodeNumbers)
            assertEquals(3000L, payload.sizeBytes)
        }

    @Test
    fun `should skip torrents if their hash is part of an active multi-torrent session`() =
        runTest {
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()

            val resumedCalls = Collections.synchronizedList(mutableListOf<String>())
            val trackUseCase =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> = Either.Right(TrackingStart.STARTED)

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumedCalls.add(hash)
                        return Either.Right(TrackingStart.STARTED)
                    }
                }

            val session =
                app.hononeko.notifier.domain.model.ActiveTrackerSession(
                    hash = "hash_ep01|hash_ep02",
                    payload =
                        MediaPayload.ArrGrab(
                            source = AppSource.SONARR,
                            downloadId = "hash_ep01|hash_ep02",
                            downloadIds = listOf("hash_ep01", "hash_ep02"),
                            title = "Severance",
                            seriesOrMovieTitle = "Severance"
                        ),
                    handle = NotificationHandle("telegram", "chat123", "5555"),
                    isPhoto = false,
                    job = kotlinx.coroutines.Job()
                )
            store.register(session)

            val torrent1 =
                DownloadItemProgress(
                    id = "hash_ep01",
                    name = "Severance.S02E01.1080p",
                    progressPercent = 40.0,
                    progressRatio = 0.4,
                    downloadSpeedBytesPerSec = 1000L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 100L,
                    totalSizeBytes = 1000L,
                    downloadedBytes = 400L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("mwn_msg:5555", "mwn_photo:0")
                )

            val downloadClient =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        Either.Right(listOf(torrent1))
                }

            val reconciliationService =
                DownloadReconciliationService(
                    downloadClient = downloadClient,
                    trackDownloadUseCase = trackUseCase,
                    activeTrackerStore = store,
                    notificationPublisher = publisher
                )

            val count = reconciliationService.reconcile()
            assertEquals(0, count)
            assertEquals(0, resumedCalls.size)
        }

    private class LeaseSweep(
        results: List<TrackingStart>,
        leaseRetrySeconds: Long?,
        testScope: TestScope
    ) {
        val sweeps = AtomicInteger(0)
        private val remaining = ArrayDeque(results)
        private val tagged =
            DownloadItemProgress(
                id = "hash_leased",
                name = "Show",
                progressPercent = 20.0,
                progressRatio = 0.2,
                downloadSpeedBytesPerSec = 1000L,
                uploadSpeedBytesPerSec = 0L,
                etaSeconds = 100L,
                totalSizeBytes = 10000L,
                downloadedBytes = 2000L,
                state = DownloadState.DOWNLOADING,
                tags = listOf("mwn_msg:42")
            )
        private val client =
            object : DownloadClientPort {
                override suspend fun getProgress(
                    hash: String
                ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(tagged)

                override suspend fun getActiveDownloads(
                    filter: String
                ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> {
                    if (filter != "downloading") return Either.Right(emptyList())
                    sweeps.incrementAndGet()
                    return Either.Right(listOf(tagged))
                }
            }
        private val tracker =
            object : TrackDownloadUseCase {
                override suspend fun track(
                    hash: String,
                    initialPayload: MediaPayload.ArrGrab
                ): Either<DomainError, TrackingStart> = Either.Right(TrackingStart.STARTED)

                override suspend fun trackExisting(
                    hash: String,
                    payload: MediaPayload.ArrGrab,
                    handle: NotificationHandle,
                    isPhoto: Boolean
                ): Either<DomainError, TrackingStart> =
                    Either.Right(remaining.removeFirstOrNull() ?: TrackingStart.STARTED)
            }
        val service =
            DownloadReconciliationService(
                downloadClient = client,
                trackDownloadUseCase = tracker,
                activeTrackerStore = InMemoryActiveTrackerStore(),
                notificationPublisher = newPublisher(),
                config = ReconciliationConfig(intervalMinutes = 5, leaseRetrySeconds = leaseRetrySeconds)
            )
        val job = service.start(testScope)
    }

    @Test
    fun `a sweep that hit another pod's lease retries after the lease delay`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val sweep = LeaseSweep(List(10) { TrackingStart.TRACKED_ELSEWHERE }, leaseRetrySeconds = 35, testScope)

            testScope.advanceTimeBy(100)
            assertEquals(1, sweep.sweeps.get())
            assertEquals(1, sweep.service.heldElsewhereLastSweep)

            testScope.advanceTimeBy(35_000)
            assertEquals(2, sweep.sweeps.get())
            sweep.job?.cancel()
        }

    @Test
    fun `the fast re-sweep stops once the other pod lets go`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val sweep = LeaseSweep(listOf(TrackingStart.TRACKED_ELSEWHERE), leaseRetrySeconds = 35, testScope)

            testScope.advanceTimeBy(100 + 35_000)
            assertEquals(2, sweep.sweeps.get())

            testScope.advanceTimeBy(35_000)
            assertEquals(2, sweep.sweeps.get(), "back on the normal interval")

            testScope.advanceTimeBy(300_000)
            assertEquals(3, sweep.sweeps.get())
            sweep.job?.cancel()
        }

    @Test
    fun `without lease retry the interval is unchanged`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val sweep = LeaseSweep(List(10) { TrackingStart.TRACKED_ELSEWHERE }, leaseRetrySeconds = null, testScope)

            testScope.advanceTimeBy(100 + 35_000)
            assertEquals(1, sweep.sweeps.get())
            sweep.job?.cancel()
        }

    @Test
    fun `a tagged download that finished while untracked is resumed so its card completes`() =
        runTest {
            fun finished(
                id: String,
                tags: List<String>
            ) = DownloadItemProgress(
                id = id,
                name = "Show",
                progressPercent = 100.0,
                progressRatio = 1.0,
                downloadSpeedBytesPerSec = 0L,
                uploadSpeedBytesPerSec = 0L,
                etaSeconds = 0L,
                totalSizeBytes = 10000L,
                downloadedBytes = 10000L,
                state = DownloadState.COMPLETED,
                tags = tags
            )
            val client =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        hash: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        when (filter) {
                            "completed" ->
                                Either.Right(
                                    listOf(
                                        finished("hash_done", listOf("mwn_msg:42")),
                                        finished("hash_plain", emptyList())
                                    )
                                )
                            else -> Either.Right(emptyList())
                        }
                }
            val resumed = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val started = Collections.synchronizedList(mutableListOf<String>())
            val tracker =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> {
                        started += hash
                        return Either.Right(TrackingStart.STARTED)
                    }

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumed += hash to handle.messageReferenceId
                        return Either.Right(TrackingStart.STARTED)
                    }
                }
            val service =
                DownloadReconciliationService(
                    downloadClient = client,
                    trackDownloadUseCase = tracker,
                    activeTrackerStore = InMemoryActiveTrackerStore(),
                    notificationPublisher = newPublisher()
                )

            service.reconcile()

            assertEquals(listOf("hash_done" to "42"), resumed.toList())
            assertTrue(started.isEmpty(), "finished downloads without a card must not get one")
        }

    @Test
    fun `should skip stalled-tagged and recently-stalled downloads even when they briefly resume downloading`() =
        runTest {
            val stalledDownloads = StalledDownloads(stateStore = InMemoryStateStore(), cooldownSeconds = 3600L)
            stalledDownloads.markStalled("hash_in_store")

            val taggedStalled =
                DownloadItemProgress(
                    id = "hash_with_stalled_tag",
                    name = "Food Wars! S2",
                    progressPercent = 99.16,
                    progressRatio = 0.9916,
                    downloadSpeedBytesPerSec = 0L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    totalSizeBytes = 5_760_000_000L,
                    downloadedBytes = 5_710_000_000L,
                    state = DownloadState.DOWNLOADING,
                    tags = listOf("sonarr", "mwn_stalled")
                )
            val suppressedInStore =
                taggedStalled.copy(
                    id = "hash_in_store",
                    tags = emptyList()
                )
            val freshDownload =
                taggedStalled.copy(
                    id = "hash_fresh",
                    name = "Fresh Episode",
                    progressPercent = 12.0,
                    progressRatio = 0.12,
                    downloadSpeedBytesPerSec = 5_000_000L,
                    tags = emptyList()
                )

            val started = Collections.synchronizedList(mutableListOf<String>())
            val client =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        downloadId: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        if (filter == "downloading") {
                            Either.Right(listOf(taggedStalled, suppressedInStore, freshDownload))
                        } else {
                            Either.Right(emptyList())
                        }
                }
            val service =
                DownloadReconciliationService(
                    downloadClient = client,
                    trackDownloadUseCase = { hash, _ ->
                        started += hash
                        Either.Right(TrackingStart.STARTED)
                    },
                    activeTrackerStore = InMemoryActiveTrackerStore(),
                    notificationPublisher = newPublisher(),
                    stalledDownloads = stalledDownloads
                )

            val count = service.reconcile()
            assertEquals(1, count)
            assertEquals(listOf("hash_fresh"), started.toList())
        }

    @Test
    fun `should not adopt untagged torrents that are stalled, paused, queued, checking, or unknown`() =
        runTest {
            fun torrent(
                id: String,
                state: DownloadState,
                tags: List<String> = emptyList()
            ) = DownloadItemProgress(
                id = id,
                name = "Item-$id",
                progressPercent = 99.0,
                progressRatio = 0.99,
                downloadSpeedBytesPerSec = 0L,
                uploadSpeedBytesPerSec = 0L,
                etaSeconds = -1L,
                totalSizeBytes = 1000L,
                downloadedBytes = 990L,
                state = state,
                tags = tags
            )

            val started = Collections.synchronizedList(mutableListOf<String>())
            val resumed = Collections.synchronizedList(mutableListOf<String>())
            val client =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        downloadId: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        if (filter == "downloading") {
                            Either.Right(
                                listOf(
                                    torrent("untagged_stalled", DownloadState.STALLED),
                                    torrent("untagged_paused", DownloadState.PAUSED),
                                    torrent("untagged_queued", DownloadState.QUEUED),
                                    torrent("untagged_checking", DownloadState.CHECKING),
                                    torrent("untagged_unknown", DownloadState.UNKNOWN),
                                    torrent("untagged_meta", DownloadState.ALLOCATING_METADATA),
                                    torrent("tagged_stalled", DownloadState.STALLED, listOf("mwn_msg:77"))
                                )
                            )
                        } else {
                            Either.Right(emptyList())
                        }
                }
            val tracker =
                object : TrackDownloadUseCase {
                    override suspend fun track(
                        hash: String,
                        initialPayload: MediaPayload.ArrGrab
                    ): Either<DomainError, TrackingStart> {
                        started += hash
                        return Either.Right(TrackingStart.STARTED)
                    }

                    override suspend fun trackExisting(
                        hash: String,
                        payload: MediaPayload.ArrGrab,
                        handle: NotificationHandle,
                        isPhoto: Boolean
                    ): Either<DomainError, TrackingStart> {
                        resumed += hash
                        return Either.Right(TrackingStart.STARTED)
                    }
                }
            val service =
                DownloadReconciliationService(
                    downloadClient = client,
                    trackDownloadUseCase = tracker,
                    activeTrackerStore = InMemoryActiveTrackerStore(),
                    notificationPublisher = newPublisher()
                )

            val count = service.reconcile()
            assertEquals(2, count)
            assertEquals(listOf("untagged_meta"), started.toList())
            assertEquals(listOf("tagged_stalled"), resumed.toList())
        }

    @Test
    fun `should clear stalled tag and cooldown entry when a previously stalled download completes`() =
        runTest {
            val stalledDownloads = StalledDownloads(stateStore = InMemoryStateStore(), cooldownSeconds = 3600L)
            stalledDownloads.markStalled("hash_recovered")

            val removedTags = Collections.synchronizedList(mutableListOf<Pair<String, List<String>>>())
            val completedStalled =
                DownloadItemProgress(
                    id = "hash_recovered",
                    name = "Food Wars! S2",
                    progressPercent = 100.0,
                    progressRatio = 1.0,
                    downloadSpeedBytesPerSec = 0L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    totalSizeBytes = 5_760_000_000L,
                    downloadedBytes = 5_760_000_000L,
                    state = DownloadState.COMPLETED,
                    tags = listOf("sonarr", "mwn_stalled")
                )
            val client =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        downloadId: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(null)

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        if (filter == "completed") Either.Right(listOf(completedStalled)) else Either.Right(emptyList())

                    override suspend fun removeTags(
                        downloadId: String,
                        tags: List<String>
                    ): Either<DomainError.DownloadClientError, Unit> {
                        removedTags += downloadId to tags
                        return Either.Right(Unit)
                    }
                }
            val service =
                DownloadReconciliationService(
                    downloadClient = client,
                    trackDownloadUseCase = { _, _ -> Either.Right(TrackingStart.STARTED) },
                    activeTrackerStore = InMemoryActiveTrackerStore(),
                    notificationPublisher = newPublisher(),
                    stalledDownloads = stalledDownloads
                )

            val count = service.reconcile()
            assertEquals(0, count)
            assertEquals(listOf("hash_recovered" to listOf("mwn_stalled")), removedTags.toList())
            assertEquals(false, stalledDownloads.isSuppressed("hash_recovered"))
        }

    @Test
    fun `end-to-end stalled torrent never spawns duplicate cards on subsequent reconciliation sweeps`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val store = InMemoryActiveTrackerStore()
            val publisher = newPublisher()
            val stalledDownloads = StalledDownloads(stateStore = InMemoryStateStore(), cooldownSeconds = 3600L)

            val torrentTags = Collections.synchronizedSet(mutableSetOf("sonarr"))
            var torrentState = DownloadState.STALLED

            fun currentTorrent() =
                DownloadItemProgress(
                    id = "foodwars99",
                    name = "Food Wars! S2",
                    progressPercent = 99.16,
                    progressRatio = 0.9916,
                    downloadSpeedBytesPerSec = 0L,
                    uploadSpeedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    totalSizeBytes = 5_760_000_000L,
                    downloadedBytes = 5_710_000_000L,
                    state = torrentState,
                    tags = torrentTags.toList()
                )

            val client =
                object : DownloadClientPort {
                    override suspend fun getProgress(
                        downloadId: String
                    ): Either<DomainError.DownloadClientError, DownloadItemProgress?> = Either.Right(currentTorrent())

                    override suspend fun getActiveDownloads(
                        filter: String
                    ): Either<DomainError.DownloadClientError, List<DownloadItemProgress>> =
                        if (filter ==
                            "downloading"
                        ) {
                            Either.Right(listOf(currentTorrent()))
                        } else {
                            Either.Right(emptyList())
                        }

                    override suspend fun addTags(
                        downloadId: String,
                        tags: List<String>
                    ): Either<DomainError.DownloadClientError, Unit> {
                        torrentTags.addAll(tags)
                        return Either.Right(Unit)
                    }

                    override suspend fun removeTags(
                        downloadId: String,
                        tags: List<String>
                    ): Either<DomainError.DownloadClientError, Unit> {
                        torrentTags.removeAll(tags.toSet())
                        return Either.Right(Unit)
                    }
                }

            val engine =
                DownloadTrackerEngine(
                    downloadClient = client,
                    notificationPublisher = publisher,
                    activeTrackerStore = store,
                    config = DownloadTrackerConfig(pollIntervalSeconds = 1, stalledTimeoutMinutes = 1),
                    scope = testScope,
                    stalledDownloads = stalledDownloads
                )
            val reconciliation =
                DownloadReconciliationService(
                    downloadClient = client,
                    trackDownloadUseCase = engine,
                    activeTrackerStore = store,
                    notificationPublisher = publisher,
                    stalledDownloads = stalledDownloads
                )

            // Initial grab starts tracking and eventually stalls
            val grab =
                MediaPayload.ArrGrab(
                    source = AppSource.SONARR,
                    downloadId = "foodwars99",
                    title = "Food Wars! S2",
                    seriesOrMovieTitle = "Food Wars! S2"
                )
            assertEquals(Either.Right(TrackingStart.STARTED), engine.track("foodwars99", grab))
            testScope.advanceTimeBy(65_000L)
            assertEquals(1, publisher.sentCards.size)
            assertEquals(1, publisher.cancelledCards.size)
            assertTrue("mwn_stalled" in torrentTags)

            // Torrent briefly flips back to DOWNLOADING (retrying peers) across multiple sweeps
            torrentState = DownloadState.DOWNLOADING
            assertEquals(0, reconciliation.reconcile())
            assertEquals(0, reconciliation.reconcile())
            assertEquals(1, publisher.sentCards.size, "stalled torrent must not resend download cards")
        }
}
