package app.hononeko.notifier.config

import app.hononeko.notifier.domain.model.TemplateConfig

data class AppConfig(
    val server: ServerConfig = ServerConfig(),
    val mediaServer: MediaServerConfig = MediaServerConfig(),
    val downloadClient: DownloadClientConfig = DownloadClientConfig(),
    val qbittorrent: QBittorrentConfig = QBittorrentConfig(),
    val transmission: TransmissionConfig = TransmissionConfig(),
    val notifications: NotificationConfig = NotificationConfig(),
    val state: StateConfig = StateConfig(),
    val templates: TemplateConfig = TemplateConfig(),
    val features: FeatureFlags = FeatureFlags(),
    val telegramInteraction: TelegramInteractionConfig = TelegramInteractionConfig(),
    val seerr: SeerrConfig = SeerrConfig(),
    val crossSeed: CrossSeedConfig = CrossSeedConfig()
)

/** cross-seed debounce settings (`CROSS_SEED_*`). */
data class CrossSeedConfig(
    val debounceSeconds: Long = DEFAULT_DEBOUNCE_SECONDS
) {
    companion object {
        const val DEFAULT_DEBOUNCE_SECONDS = 30L
    }
}

/** Boot-time feature flags. Each one switches a whole feature on or off; nothing is toggled at runtime. */
data class FeatureFlags(
    val telegramInteractive: Boolean = false,
    /** `CROSS_SEED_ENABLED`: accept cross-seed webhooks at `/api/v1/webhook/cross-seed` (404 while off). */
    val crossSeed: Boolean = false
)

enum class TelegramUpdatesMode(
    val key: String
) {
    POLLING("polling"),
    WEBHOOK("webhook");

    companion object {
        fun fromKey(raw: String): TelegramUpdatesMode? = entries.firstOrNull { it.key == raw.trim().lowercase() }
    }
}

/** Inbound Telegram button handling; only read when [FeatureFlags.telegramInteractive] is on. */
data class TelegramInteractionConfig(
    val mode: TelegramUpdatesMode = TelegramUpdatesMode.POLLING,
    val allowedUserIds: Set<Long> = emptySet(),
    val adminUserIds: Set<Long> = emptySet(),
    val webhookUrl: String = "",
    val webhookSecret: String = "",
    val pollTimeoutSeconds: Int = 25
) {
    /** Everyone who may press buttons: admins are allowed implicitly, without being listed twice. */
    val authorizedUserIds: Set<Long>
        get() = allowedUserIds + adminUserIds

    /** The URL registered with Telegram: [webhookUrl] with the webhook path appended exactly once. */
    val webhookEndpoint: String
        get() = webhookUrl.trimEnd('/').removeSuffix(WEBHOOK_PATH).trimEnd('/') + WEBHOOK_PATH

    companion object {
        const val WEBHOOK_PATH = "/api/v1/telegram/webhook"
    }
}

/** The Seerr (Overseerr / Jellyseerr) API used by the admin-only request buttons. Empty when not configured. */
data class SeerrConfig(
    val url: String = "",
    val apiKey: String = ""
) {
    val isConfigured: Boolean get() = url.isNotBlank() && apiKey.isNotBlank()

    override fun toString(): String = "SeerrConfig(url=$url, apiKey=${if (apiKey.isBlank()) "" else "***"})"
}

data class ServerConfig(
    val port: Int = 8080,
    val authToken: String = "",
    val rateLimitPerMinute: Int = 120,
    val enablePreview: Boolean = false,
    val eventRailWorkers: Int = 4
)

data class MediaServerConfig(
    val type: String = "plex",
    val url: String = "",
    val publicUrl: String = "",
    val maxAvailableAgeSeconds: Long = 86_400L,
    /** Shown on the status card; defaults to the server type's name. */
    val name: String = "",
    val status: MediaServerStatusSettings = MediaServerStatusSettings()
) {
    /** The display name of the server type: Plex or Jellyfin. */
    val typeName: String
        get() = if (type.trim().equals("jellyfin", ignoreCase = true)) "Jellyfin" else "Plex"

    val displayName: String get() = name.ifBlank { typeName }
}

/** The pinned media server status message (`MEDIA_SERVER_STATUS_*`); durations in seconds. */
data class MediaServerStatusSettings(
    val enabled: Boolean = false,
    val pollIntervalSeconds: Long = 30,
    val graceSeconds: Long = 90,
    val refreshSeconds: Long = 300,
    val recoverySeconds: Long = 3600,
    val pinEnabled: Boolean = true
)

enum class DownloadClientType(
    val key: String
) {
    QBITTORRENT("qbittorrent"),
    TRANSMISSION("transmission"),
    SABNZBD("sabnzbd");

    companion object {
        fun fromKey(raw: String): DownloadClientType? = entries.firstOrNull { it.key == raw.trim().lowercase() }

        val supportedKeys: List<String> get() = entries.map { it.key }
    }
}

/** Which download client is active plus the client-agnostic live tracking settings. */
data class DownloadClientConfig(
    val type: DownloadClientType = DownloadClientType.QBITTORRENT,
    val pollIntervalSeconds: Long = 5,
    val maxPollingMinutes: Long = 30,
    val stalledTimeoutMinutes: Long = 15,
    val stalledCooldownMinutes: Long = 1440,
    val missingGraceAttempts: Int = 6,
    val debounceSeconds: Long = 5,
    val webuiPublicUrl: String = "",
    val reconciliationEnabled: Boolean = true,
    val reconciliationIntervalMinutes: Long = 5,
    val tagPrefix: String = "mwn_"
)

data class QBittorrentConfig(
    val url: String = "http://localhost:8080",
    val username: String = "",
    val password: String = ""
)

data class TransmissionConfig(
    val url: String = "http://localhost:9091",
    val username: String = "",
    val password: String = ""
)

data class StateConfig(
    val type: String = "memory",
    val url: String = "",
    val keyPrefix: String = "mwn:",
    val timeoutMillis: Long = 2000L,
    val maxPoolSize: Int = 16
)

data class NotificationConfig(
    val url: String = "",
    val provider: String = "telegram",
    val botToken: String = "",
    val chatId: String = "",
    val topicId: Long? = null,
    val sendPhotos: Boolean = true,
    val rateLimitPerMinute: Int = 30,
    val timeoutSeconds: Long = 5
)
