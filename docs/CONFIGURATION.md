# Configuration Reference

All settings can be configured via environment variables. For a minimal setup, see the [Quick Start](../README.md#-quick-start).

## Server & Authentication
| Variable | Default | Description |
|---|---|---|
| `SERVER_PORT` | `8080` | HTTP port the server listens on |
| `SERVER_AUTH_TOKEN` | `""` | Secret token (or comma-separated tokens). Supports `SERVER_AUTH_TOKEN_FILE` |
| `SERVER_RATE_LIMIT_PER_MINUTE` | `120` | Inbound rate limit for webhooks (`<= 0` disables limit) |
| `ENABLE_PREVIEW` | `false` | Enables the `/api/v1/templates/preview` sandbox endpoint |

## Notifications & Telegram
| Variable | Default | Description |
|---|---|---|
| `NOTIFICATION_URL` | `""` | Sink URL: `telegram://<bot_token>@<chat_id>?topic=<id>&photos=true`. Supports `NOTIFICATION_URL_FILE`. Individual events can override destination chat/topic in `templates.yaml` ([TEMPLATES.md](TEMPLATES.md#46-per-event-destination-routing-chat_id-topic_id)) |

## Telegram Interactions
Inline-button handling for Telegram cards, off by default. See [Telegram Interactions](TELEGRAM_INTERACTIONS.md) for setup, the deployment rules (polling supports **one replica only**; webhook mode with several replicas needs Valkey / Redis) and troubleshooting. Every variable except the flag is only read, and only validated, when the flag is `true`.

| Variable | Default | Description |
|---|---|---|
| `TELEGRAM_INTERACTIVE_ENABLED` | `false` | Feature flag for inbound button handling. Needs a Telegram `NOTIFICATION_URL` (or `TELEGRAM_BOT_TOKEN` + `TELEGRAM_CHAT_ID`); with another provider it logs a warning and stays off |
| `TELEGRAM_UPDATES_MODE` | `polling` | How clicks reach the service: `polling` (no public ingress needed) or `webhook` |
| `TELEGRAM_ALLOWED_USERS` | — | Required unless `TELEGRAM_ADMIN_USERS` is set. Comma-separated **numeric** Telegram user IDs allowed to press buttons; usernames are rejected at startup |
| `TELEGRAM_ADMIN_USERS` | — | Comma-separated **numeric** Telegram user IDs who receive Seerr requests and issues, and Sonarr / Radarr health cards (issues and "restored"), in a private chat with the bot instead of the channel, and act on them there (**Approve**, **Decline**, **Resolve**, **Acknowledge**, **Snooze**). Each admin must start that chat once. Admins can press every other button too, without being listed in `TELEGRAM_ALLOWED_USERS` |
| `TELEGRAM_WEBHOOK_URL` | — | Webhook mode: required. Public `https://` base URL of this service; `/api/v1/telegram/webhook` is appended |
| `TELEGRAM_WEBHOOK_SECRET` | — | Webhook mode: required. 1–256 characters of `A-Z a-z 0-9 _ -`, checked against Telegram's `X-Telegram-Bot-Api-Secret-Token` header. Supports `TELEGRAM_WEBHOOK_SECRET_FILE` |
| `TELEGRAM_POLL_TIMEOUT_SECONDS` | `25` | Polling mode: long-poll timeout, 1–50 |

With the flag on, cards that need attention carry an **✅ Acknowledge** button; see [Buttons](TELEGRAM_INTERACTIONS.md#buttons). The time in its "Handled by" stamp follows the container's `TZ` (UTC when unset).

### Seerr request buttons
With Telegram interactions on and at least one `TELEGRAM_ADMIN_USERS` entry, pending Seerr (Overseerr / Jellyseerr) requests and new issues go to the admins in private chats, where they approve, decline or resolve them; the channel keeps only informational cards. See [Seerr buttons](TELEGRAM_INTERACTIONS.md#seerr-approve-decline-resolve).

| Variable | Default | Description |
|---|---|---|
| `SEERR_URL` | — | Base URL of Seerr as this service reaches it, e.g. `http://jellyseerr:5055`. Set it together with `SEERR_API_KEY`: one without the other fails startup |
| `SEERR_API_KEY` | — | Seerr API key (*Settings → General → API Key*). Supports `SEERR_API_KEY_FILE` |

## cross-seed
Off by default. With `CROSS_SEED_ENABLED=true`, `POST /api/v1/webhook/cross-seed` accepts [cross-seed](https://www.cross-seed.org) v7 notifications; while it's off, that path answers `404` like any unknown provider.

| Variable | Default | Description |
|---|---|---|
| `CROSS_SEED_ENABLED` | `false` | Accept cross-seed webhooks. Matches that were injected or saved post a silent `cross_seed.match` card, failed injections an audible `cross_seed.failure` card; test notifications are acknowledged with `200` and post nothing |
| `CROSS_SEED_DEBOUNCE_SECONDS` | `30` | Sliding window (in seconds) to group `INJECTED` and `SAVED` cross-seed matches for the same release across trackers (`FAILURE` always sends immediately) |

Point `notificationWebhookUrls` in cross-seed's config at the service, with the token in a header:

```js
notificationWebhookUrls: [
  {
    url: "http://media-webhook-notifier:8080/api/v1/webhook/cross-seed",
    headers: { Authorization: "Bearer <SERVER_AUTH_TOKEN>" },
  },
],
```

Run `cross-seed test-notification` to check the connection. To route the cards to another chat or topic, or turn one of them off, see [TEMPLATES.md](TEMPLATES.md#46-per-event-destination-routing-chat_id-topic_id).

## Download Client & Live Tracking
Pick the client with `DOWNLOAD_CLIENT_TYPE` or the scheme of `DOWNLOAD_CLIENT_URL`. With neither set, qBittorrent is used, so existing `QBITTORRENT_*` setups keep working unchanged.

| Variable | Default | Description |
|---|---|---|
| `DOWNLOAD_CLIENT_TYPE` | `qbittorrent` | Active client: `qbittorrent` or `transmission` (`sabnzbd` is recognised but not supported yet and stops startup) |
| `DOWNLOAD_CLIENT_URL` | `""` | Single connection URL whose scheme selects the client: `qbittorrent://user:pass@host:8080`, `transmission://user:pass@host:9091`. Append `s` for HTTPS (`qbittorrents://`, `transmissions://`). Plain `http(s)://` URLs take the type from `DOWNLOAD_CLIENT_TYPE`. Credentials must be percent-encoded and override the client-specific variables below. Supports `DOWNLOAD_CLIENT_URL_FILE` |
| `DOWNLOAD_CLIENT_POLL_INTERVAL_SECONDS` | `5` | Tracking update polling interval (in seconds) |
| `DOWNLOAD_CLIENT_MAX_POLLING_MINUTES` | `30` | Max duration to track a single download |
| `DOWNLOAD_CLIENT_STALLED_TIMEOUT_MINUTES` | `15` | Timeout before alerting a download is stalled |
| `DOWNLOAD_CLIENT_STALLED_COOLDOWN_MINUTES` | `1440` | Cooldown (in minutes) to suppress duplicate download cards after a download stalls or hits max polling; also tags the torrent with `<tagPrefix>stalled` until completion (`<= 0` disables) |
| `DOWNLOAD_CLIENT_MISSING_GRACE_ATTEMPTS` | `6` | Consecutive polls a download may be missing from the client before tracking stops |
| `DOWNLOAD_CLIENT_DEBOUNCE_SECONDS` | `5` | Sliding window to batch rapid multi-episode grabs, imports, and upgrades |
| `DOWNLOAD_CLIENT_WEBUI_PUBLIC_URL` | `""` | Public URL of the client's web UI for "Open WebUI" buttons |
| `DOWNLOAD_CLIENT_RECONCILIATION_ENABLED` | `true` | Resume tracking of tagged downloads after a restart |
| `DOWNLOAD_CLIENT_RECONCILIATION_INTERVAL_MINUTES` | `5` | How often to scan the client for tagged downloads to resume |
| `DOWNLOAD_CLIENT_TAG_PREFIX` | `mwn_` | Prefix for tracking tags (qBittorrent tags / Transmission labels), e.g. `mwn_tg_` or `mwn_discord_` to isolate channels |

Every `DOWNLOAD_CLIENT_*` tracking variable above still accepts its previous `QBITTORRENT_*` name (e.g. `QBITTORRENT_POLL_INTERVAL_SECONDS`) as a fallback.

### qBittorrent

| Variable | Default | Description |
|---|---|---|
| `QBITTORRENT_URL` | `http://localhost:8080` | Internal network URL to the qBittorrent WebUI |
| `QBITTORRENT_USERNAME` | `""` | qBittorrent WebUI username |
| `QBITTORRENT_PASSWORD` | `""` | qBittorrent WebUI password. Supports `QBITTORRENT_PASSWORD_FILE` |

### Transmission

Labels require Transmission 3.00+.

| Variable | Default | Description |
|---|---|---|
| `TRANSMISSION_URL` | `http://localhost:9091` | Base URL, Transmission's `/transmission` or `/transmission/web` path, or the full RPC endpoint ending in `/rpc` (e.g. behind a reverse proxy) |
| `TRANSMISSION_USERNAME` | `""` | RPC username when `rpc-authentication-required` is enabled |
| `TRANSMISSION_PASSWORD` | `""` | RPC password. Supports `TRANSMISSION_PASSWORD_FILE` |

## State Store (Optional Valkey / Redis)
Persistent state storage across restarts and rollouts, enabling multi-instance topologies (e.g., Telegram and Discord notifier instances sharing the same qBittorrent, Starr apps, and Plex/Jellyfin server). Single-instance in-memory remains the zero-dependency default.

| Variable | Default | Description |
|---|---|---|
| `STATE_STORE_TYPE` | `memory` | State store backend: `memory` or `valkey` (also accepts `redis`). Auto-detected if URL is set. |
| `VALKEY_URL` | `""` | Connection URL: `valkey://[user:pass@]host:port[/db]` (or `redis://`). Supports `VALKEY_URL_FILE`, `REDIS_URL` |
| `STATE_KEY_PREFIX` | `mwn:` | Namespace prefix for keys (e.g. `mwn:tg:`, `mwn:discord:` to isolate multiple notification channels) |
| `STATE_TIMEOUT_MILLIS` | `2000` | Connection and socket timeout in milliseconds |
| `STATE_MAX_POOL_SIZE` | `16` | Maximum connection pool size |

### Rollouts and multi-replica HA
With `STATE_STORE_TYPE=valkey` (or `redis`), you can run **2 or more permanent replicas** behind a single Service (recommended: **2 replicas**; use `TELEGRAM_UPDATES_MODE=webhook` if `TELEGRAM_INTERACTIVE_ENABLED=true`):

- **Pod heartbeats & fast crash takeover:** each replica refreshes a short-lived `pod:alive:<id>` key every 3s (9s TTL) and removes it on graceful shutdown. When a replica stops or crashes, a peer detects the dead owner and takes over live download cards and `MediaServerStatusMonitor` polling within ~3–12 seconds instead of waiting for long lease TTLs.
- **Fencing:** replicas re-verify lease ownership after download-client or media-server I/O before sending card edits, and persist `MediaServerStatusState` / shared tracker updates via atomic compare-and-set so a paused pod cannot send duplicate recovery cards or overwrite newer state.
- **Cross-pod event deduplication:** Servarr `Grab` and `Import` webhook retries carrying a `downloadId` are deduplicated in Valkey (`EventDeduplicator`) before entering the debouncer or tracker, complementing `MediaAvailableDeduplicator` for Plex / Jellyfin.
- **Distributed season-pack debouncing:** rapid multi-episode bursts (`servarr.grab`, `servarr.import`, `media_server.available`) share their 5s sliding-window buffers in Valkey so episodes split across replicas still merge into one card and flush exactly once.
- **Shared tracker view & rate limiting:** `SharedTrackerRegistry` aggregates active trackers across all pods (`/metrics` reports `clusterActiveTrackersCount` and `media_webhook_cluster_active_tracking_jobs`). `InboundRateLimiter` remains per-replica (`N × SERVER_RATE_LIMIT_PER_MINUTE` total cluster capacity).
- **Finished while nobody watched:** a download that completes during a handoff or downtime gets its completion card, and its tags removed, on takeover or the next reconciliation sweep.

With the default `memory` store, instances can't see each other: during a rollout overlap both may update the same card for a moment, and permanent multi-replica deployments are not supported. After a single-pod restart the same card still continues, because shutdown keeps the download's resume tags.

## Media Server (Plex & Jellyfin)
| Variable | Default | Description |
|---|---|---|
| `MEDIA_SERVER_TYPE` | `plex` | Active media server (`plex` or `jellyfin`) |
| `MEDIA_SERVER_URL` | `""` | Internal network URL of the media server |
| `MEDIA_SERVER_PUBLIC_URL` | `""` | Public URL used for "Watch on Plex/Jellyfin" action buttons |
| `MEDIA_SERVER_NAME` | `Plex` / `Jellyfin` | Name shown on the status message (`{media_server_name}`), e.g. `Kerrlab Plex` |

### Server status message
A single pinned message shows whether the media server is up, and is edited in place instead of posting separate "down" and "back up" messages. Short restarts within the grace period don't change it; a real outage turns it 🔴 with the time it started, and recovery turns it back 🟢 with how long the outage lasted. Edits are silent.

| Variable | Default | Description |
|---|---|---|
| `MEDIA_SERVER_STATUS_MONITOR_ENABLED` | `false` | Polls `MEDIA_SERVER_URL` and keeps the status message up to date. Stays off without `MEDIA_SERVER_URL` |
| `MEDIA_SERVER_STATUS_POLL_INTERVAL_SECONDS` | `30` | Seconds between health checks (Plex `GET /identity`, Jellyfin `GET /System/Info/Public`, 5 s timeout) |
| `MEDIA_SERVER_STATUS_GRACE_SECONDS` | `90` | How long checks must keep failing before the status turns offline (alias `MEDIA_SERVER_HEALTH_GRACE_SECONDS`) |
| `MEDIA_SERVER_STATUS_REFRESH_SECONDS` | `300` | How often an unchanged message is refreshed (last check time, running downtime) |
| `MEDIA_SERVER_STATUS_RECOVERY_SECONDS` | `3600` | How long after recovery (`DOWN` → `UP`) the `"Back up at … (downtime: …)"` line is shown before editing back to the steady-state online card (`0` hides it at once) |
| `MEDIA_SERVER_STATUS_PIN_ENABLED` | `true` | Pins the message (silently). Needs the bot's **Pin Messages** right; without it a warning is logged once and the message is still kept up to date |

- **Restarts and rollouts:** the message id and status are kept in the state store, so with `STATE_STORE_TYPE=valkey` a restarted instance keeps editing the same message. With the `memory` store, every restart sends (and pins) a new one.
- **Replicas:** only one instance polls at a time, through a lock in the state store.
- **Recovery notifications:** edits never trigger Telegram alerts, so when `DOWN` recovers to `UP` (unless `status_online.silent: true` in `templates.yaml`), the old pinned message is deleted and a fresh audible card is sent and re-pinned. After `MEDIA_SERVER_STATUS_RECOVERY_SECONDS`, an in-place edit strips the `"Back up at"` / `"downtime"` line back to the steady-state card.
- **Deleted message:** if someone deletes the message, the next update sends and pins a new one. The same happens when the configured chat or forum topic changes.
- **Network:** the notifier must reach `MEDIA_SERVER_URL` (e.g. allow egress to `plex:32400` in a network policy).
- Customize the message with the `media_server.status_online` and `media_server.status_offline` templates ([TEMPLATES.md](TEMPLATES.md#7-media-server-status-message)).

## Card Templates
| Variable | Default | Description |
|---|---|---|
| `TEMPLATES_FILE` | `""` | Path to custom `templates.yaml` file on disk. Supports `TEMPLATES_FILE_PATH` |
| `TEMPLATES_YAML` | `""` | Raw inline YAML template configuration string |
