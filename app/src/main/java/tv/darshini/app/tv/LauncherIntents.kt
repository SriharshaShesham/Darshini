package tv.darshini.app.tv

import android.content.Context
import android.content.Intent
import tv.darshini.app.MainActivity
import tv.darshini.app.navigation.ExternalDestination
import tv.darshini.app.navigation.PlayerNavigationRequest
import tv.darshini.app.navigation.toPlayerNavigationRequest
import tv.darshini.domain.model.ContentType
import tv.darshini.domain.repository.ChannelRepository
import tv.darshini.domain.repository.MovieRepository
import tv.darshini.domain.repository.PlaybackHistoryRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Intents Darshini publishes to the Android TV home screen (Watch Next and preview channels).
 *
 * Launchers store these as `intent:` URIs made by [Intent.toUri], which keeps only primitive and String
 * extras. A Serializable player request is silently dropped, so the card would open Home instead of the
 * video. These intents therefore carry only ids; [resolve] rebuilds the player request from the database
 * when the card is opened. Stream URLs (which carry account credentials) never leave the app this way.
 */
@Singleton
class LauncherIntents @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val movieRepository: MovieRepository,
    private val channelRepository: ChannelRepository
) {

    sealed interface Target {
        /** A title in the person's history: resume it. */
        data class Resume(val contentType: ContentType, val contentId: Long, val providerId: Long) : Target

        /** A recommended movie: play it from the start (or its saved position). */
        data class Movie(val movieId: Long) : Target

        /** A live channel (e.g. from the system TV app's channel list). */
        data class Live(val channelId: Long) : Target
    }

    suspend fun resolve(target: Target): PlayerNavigationRequest? = when (target) {
        is Target.Resume -> playbackHistoryRepository
            .getPlaybackHistory(target.contentId, target.contentType, target.providerId)
            ?.toPlayerNavigationRequest()
        is Target.Movie -> movieRepository.getMovie(target.movieId)?.let { movie ->
            PlayerNavigationRequest(
                streamUrl = movie.streamUrl,
                title = movie.name,
                internalId = movie.id,
                categoryId = movie.categoryId,
                providerId = movie.providerId,
                contentType = ContentType.MOVIE.name,
                artworkUrl = movie.posterUrl ?: movie.backdropUrl
            )
        }
        is Target.Live -> channelRepository.getChannel(target.channelId)?.let { channel ->
            PlayerNavigationRequest(
                streamUrl = channel.streamUrl,
                title = channel.name,
                channelId = channel.epgChannelId,
                internalId = channel.id,
                categoryId = channel.categoryId,
                providerId = channel.providerId,
                contentType = ContentType.LIVE.name
            )
        }
    }

    companion object {
        const val EXTRA_LAUNCH_KIND = "tv.darshini.app.extra.LAUNCH_KIND"
        const val EXTRA_LAUNCH_CONTENT_TYPE = "tv.darshini.app.extra.LAUNCH_CONTENT_TYPE"
        const val EXTRA_LAUNCH_CONTENT_ID = "tv.darshini.app.extra.LAUNCH_CONTENT_ID"
        const val EXTRA_LAUNCH_PROVIDER_ID = "tv.darshini.app.extra.LAUNCH_PROVIDER_ID"
        private const val KIND_RESUME = "resume"
        private const val KIND_MOVIE = "movie"
        private const val KIND_LIVE = "live"

        fun resumeIntent(context: Context, contentType: ContentType, contentId: Long, providerId: Long): Intent =
            baseIntent(context)
                .putExtra(EXTRA_LAUNCH_KIND, KIND_RESUME)
                .putExtra(EXTRA_LAUNCH_CONTENT_TYPE, contentType.name)
                .putExtra(EXTRA_LAUNCH_CONTENT_ID, contentId)
                .putExtra(EXTRA_LAUNCH_PROVIDER_ID, providerId)

        fun movieIntent(context: Context, movieId: Long): Intent =
            baseIntent(context)
                .putExtra(EXTRA_LAUNCH_KIND, KIND_MOVIE)
                .putExtra(EXTRA_LAUNCH_CONTENT_ID, movieId)

        fun liveIntent(context: Context, channelId: Long): Intent =
            baseIntent(context)
                .putExtra(EXTRA_LAUNCH_KIND, KIND_LIVE)
                .putExtra(EXTRA_LAUNCH_CONTENT_ID, channelId)

        /** Opens a screen inside the app; routes are plain strings, so they survive [Intent.toUri]. */
        fun destinationIntent(context: Context, destination: ExternalDestination): Intent =
            baseIntent(context).putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, destination.toRoute())

        fun Intent.launcherTarget(): Target? {
            val id = getLongExtra(EXTRA_LAUNCH_CONTENT_ID, -1L).takeIf { it > 0L } ?: return null
            return when (getStringExtra(EXTRA_LAUNCH_KIND)) {
                KIND_RESUME -> {
                    val type = getStringExtra(EXTRA_LAUNCH_CONTENT_TYPE)
                        ?.let { name -> ContentType.entries.firstOrNull { it.name == name } }
                        ?: return null
                    val providerId = getLongExtra(EXTRA_LAUNCH_PROVIDER_ID, -1L).takeIf { it > 0L } ?: return null
                    Target.Resume(type, id, providerId)
                }
                KIND_MOVIE -> Target.Movie(id)
                KIND_LIVE -> Target.Live(id)
                else -> null
            }
        }

        private fun baseIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
