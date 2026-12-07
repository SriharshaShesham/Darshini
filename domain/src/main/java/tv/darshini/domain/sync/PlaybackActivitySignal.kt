package tv.darshini.domain.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * Process-global flag: true while a stream is actively loaded in the player.
 *
 * Background catalog sync workers (Xtream/Stalker index, EPG) defer while this is set so they
 * don't steal bandwidth and connections from playback — the sync and the video stream usually
 * hit the same origin server, and a mid-playback catalog sweep starves the player's buffer.
 * A sync already running when playback starts pauses between catalog requests via [awaitIdle].
 *
 * Set by the player engine on prepare/stop/release; read by the workers alongside the low-memory
 * guard. All workers run in the app process, so an in-memory flow is enough.
 */
object PlaybackActivitySignal {
    private val active = MutableStateFlow(false)

    var isActive: Boolean
        get() = active.value
        set(value) {
            active.value = value
        }

    /** Suspends while a stream is loaded; returns immediately when nothing is playing. */
    suspend fun awaitIdle() {
        active.first { !it }
    }
}
