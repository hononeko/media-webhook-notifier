package app.hononeko.notifier.domain.model

/** What a request to track a download led to. */
enum class TrackingStart {
    STARTED,

    /** This instance already runs a tracking loop for the download. */
    ALREADY_TRACKED,

    /** Another instance holds the download's tracking lease, so no card was sent and no loop started. */
    TRACKED_ELSEWHERE,

    /** The download already stalled recently and is suppressed so retries don't resend its card. */
    STALLED_SUPPRESSED,

    /** The grab template is disabled (`enabled: false`), so downloads aren't tracked at all. */
    DISABLED
}
