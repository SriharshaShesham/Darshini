package tv.darshini.app.tv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.tv.TvContract
import android.net.Uri
import android.provider.BaseColumns
import android.util.Log
import tv.darshini.app.R
import tv.darshini.app.device.isTelevisionDevice
import tv.darshini.app.navigation.ExternalDestination
import tv.darshini.domain.model.ActiveLiveSource
import tv.darshini.domain.model.ContentType
import tv.darshini.domain.model.PlaybackHistory
import tv.darshini.domain.model.Provider
import tv.darshini.domain.repository.CombinedM3uRepository
import tv.darshini.domain.repository.MovieRepository
import tv.darshini.domain.repository.PlaybackHistoryRepository
import tv.darshini.domain.repository.ProviderRepository
import tv.darshini.domain.repository.SeriesRepository
import tv.darshini.data.preferences.PreferencesRepository
import tv.darshini.domain.model.Movie
import tv.darshini.domain.model.Series
import tv.darshini.domain.usecase.GetRecommendations
import tv.darshini.domain.usecase.GetContinueWatching
import tv.darshini.domain.usecase.ContinueWatchingResult
import tv.darshini.domain.usecase.RecommendationsResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LauncherRecommendationsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val preferencesRepository: PreferencesRepository,
    private val episodeLabels: LauncherEpisodeLabels
) {
    private val getRecommendations = GetRecommendations(movieRepository)
    private val getContinueWatching = GetContinueWatching(playbackHistoryRepository)
    private val refreshMutex = Mutex()
    @Volatile
    private var lastRefreshAtMs: Long = 0L

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Republish now, in the background (outlives the screen that asked, e.g. Settings). */
    fun requestRefresh() {
        backgroundScope.launch { refreshRecommendations(force = true) }
    }

    suspend fun refreshRecommendations(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!context.isTelevisionDevice()) return@withContext

        refreshMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && lastRefreshAtMs > 0L && now - lastRefreshAtMs < MIN_REFRESH_INTERVAL_MS) {
                return@withLock
            }

            val provider = resolveActiveProvider()
            if (provider == null) {
                deleteAllManagedChannels()
                lastRefreshAtMs = now
                return@withLock
            }

            runCatching {
                val specs = buildChannelSpecs(provider)
                val existingChannels = loadExistingChannels()
                val activeKeys = specs.mapTo(mutableSetOf()) { it.key }

                existingChannels
                    .filterKeys { it !in activeKeys }
                    .values
                    .forEach(::deleteChannel)

                // Launchers list an app's rows in row-id order, and many show only the first few items of
                // the first rows. A row deleted while empty and re-created later gets a newer id and drops
                // behind the others, so keep ids increasing in spec order (Continue watching, Movies,
                // Series) by re-creating any row that would sit out of order.
                var previousChannelId = Long.MIN_VALUE
                specs.forEach { spec ->
                    if (spec.isDegraded) {
                        // Transient failure — preserve existing channel and programs unchanged.
                        existingChannels[spec.key]?.let { previousChannelId = maxOf(previousChannelId, it) }
                        return@forEach
                    }
                    if (spec.programs.isEmpty()) {
                        existingChannels[spec.key]?.let(::deleteChannel)
                        return@forEach
                    }

                    val existingId = existingChannels[spec.key]?.takeIf { id ->
                        (id > previousChannelId).also { inOrder -> if (!inOrder) deleteChannel(id) }
                    }
                    val channelId = existingId ?: insertChannel(spec) ?: return@forEach
                    previousChannelId = channelId
                    updateChannel(channelId, spec)
                    syncPrograms(channelId, spec)
                    requestChannelBrowsable(channelId)
                }
                lastRefreshAtMs = now
            }.onFailure { throwable ->
                Log.w(TAG, "Launcher recommendation sync failed", throwable)
            }
        }
    }

    /**
     * Resolves the provider that should drive launcher recommendation channels.
     * In single-provider mode, returns the active provider directly.
     * In combined-live mode, prefers the globally active provider only when it is a
     * member of the active combined profile; otherwise falls back to the first enabled member.
     */
    private suspend fun resolveActiveProvider(): Provider? {
        val activeSource = combinedM3uRepository.getActiveLiveSource().first()
        return when (activeSource) {
            is ActiveLiveSource.CombinedM3uSource -> {
                val memberIds = combinedM3uRepository.getProfile(activeSource.profileId)
                    ?.members.orEmpty()
                    .filter { it.enabled }
                    .map { it.providerId }
                val activeProvider = providerRepository.getActiveProvider().first()
                activeProvider?.takeIf { it.id in memberIds }
                    ?: memberIds.firstOrNull()?.let { providerRepository.getProvider(it) }
            }
            is ActiveLiveSource.ProviderSource -> {
                providerRepository.getActiveProvider().first()
                    ?.takeIf { it.id == activeSource.providerId }
                    ?: providerRepository.getProvider(activeSource.providerId)
            }
            null -> providerRepository.getActiveProvider().first()
        }
    }

    private suspend fun buildChannelSpecs(provider: Provider): List<RecommendationChannelSpec> {
        val settings = preferencesRepository.launcherRecommendationSettings(provider.id).first()
        val continueWatching = if (!settings.showContinueWatching) emptyList() else when (
            val result = getContinueWatching(provider.id, limit = 12, requireResumePosition = true).first()
        ) {
            is ContinueWatchingResult.Items -> result.items
            ContinueWatchingResult.Degraded -> emptyList()
        }.map { history ->
                RecommendationProgramSpec(
                    key = "cw:${history.contentType.name}:${history.contentId}",
                    title = history.title,
                    description = context.getString(R.string.saved_preset_watch_next),
                    posterArtUri = artworkUri(history.posterUrl),
                    intentUri = LauncherIntents.resumeIntent(
                        context = context,
                        contentType = history.contentType,
                        contentId = history.contentId,
                        providerId = history.providerId
                    ).toUri(Intent.URI_INTENT_SCHEME),
                    weight = history.lastWatchedAt.toInt().coerceAtLeast(0),
                    durationMillis = history.totalDurationMs,
                    playbackPositionMillis = history.resumePositionMs,
                    contentType = history.contentType,
                    episodeLabel = episodeLabels.labelFor(history)
                )
            }

        val recommendationsResult = when {
            !settings.showMovies -> RecommendationsResult.Success(emptyList())
            settings.movieCategoryIds.isNotEmpty() -> RecommendationsResult.Success(
                interleave(settings.movieCategoryIds) { categoryId ->
                    movieRepository.getMoviesByCategoryPreview(provider.id, categoryId, CHANNEL_SIZE)
                }.distinctBy(Movie::id).take(CHANNEL_SIZE)
            )
            else -> getRecommendations(provider.id, limit = CHANNEL_SIZE).first()
        }
        val recommendedMovies: List<RecommendationProgramSpec>?
        val recommendationsDegraded: Boolean
        when (recommendationsResult) {
            is RecommendationsResult.Success -> {
                recommendedMovies = recommendationsResult.movies.mapIndexed { index, movie ->
                    RecommendationProgramSpec(
                        key = "movie:${movie.id}",
                        title = movie.name,
                        description = movie.plot ?: movie.genre ?: provider.name,
                        posterArtUri = artworkUri(movie.posterUrl ?: movie.backdropUrl),
                        intentUri = LauncherIntents.movieIntent(context, movie.id).toUri(Intent.URI_INTENT_SCHEME),
                        weight = (TOP_MOVIE_WEIGHT_BASE - index).coerceAtLeast(0),
                        durationMillis = movie.durationSeconds.toLong() * 1000L,
                        playbackPositionMillis = movie.watchProgress,
                        contentType = ContentType.MOVIE
                    )
                }
                recommendationsDegraded = false
            }
            RecommendationsResult.Degraded -> {
                recommendedMovies = emptyList()
                recommendationsDegraded = true
            }
        }

        val seriesSource: List<Series> = when {
            !settings.showSeries -> emptyList()
            settings.seriesCategoryIds.isNotEmpty() ->
                interleave(settings.seriesCategoryIds) { categoryId ->
                    seriesRepository.getSeriesByCategoryPreview(provider.id, categoryId, CHANNEL_SIZE)
                }.distinctBy(Series::id).take(CHANNEL_SIZE)
            else -> seriesRepository.getFreshPreview(provider.id, limit = CHANNEL_SIZE).first()
        }
        val freshSeries = seriesSource
            .mapIndexed { index, series ->
                RecommendationProgramSpec(
                    key = "series:${series.id}",
                    title = series.name,
                    description = series.plot ?: series.genre ?: provider.name,
                    posterArtUri = artworkUri(series.posterUrl ?: series.backdropUrl),
                    intentUri = LauncherIntents.destinationIntent(
                        context,
                        ExternalDestination.SeriesDetail(series.id)
                    ).toUri(Intent.URI_INTENT_SCHEME),
                    weight = (FRESH_SERIES_WEIGHT_BASE - index).coerceAtLeast(0),
                    durationMillis = 0L,
                    playbackPositionMillis = 0L,
                    contentType = ContentType.SERIES
                )
            }

        // Recommendations first: launchers feature an app's first rows (often only their first dozen items),
        // and Continue watching already has its own place on the home screen through Watch Next.
        return listOf(
            RecommendationChannelSpec(
                key = CHANNEL_TOP_MOVIES,
                title = context.getString(R.string.tv_channel_recommended_movies_title),
                description = context.getString(R.string.tv_channel_recommended_movies_description, provider.name),
                programs = recommendedMovies,
                isDegraded = recommendationsDegraded
            ),
            RecommendationChannelSpec(
                key = CHANNEL_FRESH_SERIES,
                title = context.getString(R.string.tv_channel_fresh_series_title),
                description = context.getString(R.string.tv_channel_fresh_series_description, provider.name),
                programs = freshSeries
            ),
            RecommendationChannelSpec(
                key = CHANNEL_CONTINUE_WATCHING,
                title = context.getString(R.string.tv_channel_continue_watching_title),
                description = context.getString(R.string.tv_channel_continue_watching_description),
                programs = continueWatching
            )
        )
    }

    /** Round-robin across the chosen categories so one big category does not crowd out the rest. */
    private suspend fun <T> interleave(categoryIds: Set<Long>, load: (Long) -> Flow<List<T>>): List<T> {
        // A category that was never opened has no titles stored yet: asking for it queues a background
        // sync and returns empty at first. Wait (briefly) for that sync instead of publishing nothing.
        val perCategory = coroutineScope {
            categoryIds.map { id ->
                async {
                    runCatching {
                        withTimeoutOrNull(CATEGORY_SYNC_WAIT_MS) { load(id).first { it.isNotEmpty() } }
                    }.getOrNull().orEmpty()
                }
            }.awaitAll()
        }
        val out = ArrayList<T>()
        var index = 0
        while (perCategory.any { index < it.size }) {
            perCategory.forEach { list -> list.getOrNull(index)?.let(out::add) }
            index++
        }
        return out
    }

    private fun loadExistingChannels(): Map<String, Long> {
        val projection = arrayOf(
            BaseColumns._ID,
            CHANNEL_COLUMN_TYPE,
            CHANNEL_COLUMN_INTERNAL_PROVIDER_ID
        )
        return context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val typeIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_TYPE)
            val keyIndex = cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INTERNAL_PROVIDER_ID)
            buildMap {
                while (cursor.moveToNext()) {
                    val type = cursor.getString(typeIndex)
                    val key = cursor.getString(keyIndex)
                    if (type == TvContract.Channels.TYPE_PREVIEW && key in MANAGED_CHANNEL_KEYS) {
                        put(key, cursor.getLong(idIndex))
                    }
                }
            }
        }.orEmpty()
    }

    private fun insertChannel(spec: RecommendationChannelSpec): Long? {
        val uri = context.contentResolver.insert(TvContract.Channels.CONTENT_URI, buildChannelValues(spec)) ?: return null
        val channelId = ContentUris.parseId(uri)
        updateChannelLogo(channelId)
        return channelId
    }

    private fun updateChannel(channelId: Long, spec: RecommendationChannelSpec) {
        context.contentResolver.update(
            ContentUris.withAppendedId(TvContract.Channels.CONTENT_URI, channelId),
            buildChannelValues(spec),
            null,
            null
        )
    }

    private fun syncPrograms(channelId: Long, spec: RecommendationChannelSpec) {
        val existingPrograms = loadExistingPrograms(channelId)
        val activeKeys = spec.programs.mapTo(mutableSetOf()) { it.key }

        existingPrograms
            .filterKeys { it !in activeKeys }
            .values
            .forEach { programId ->
                context.contentResolver.delete(
                    ContentUris.withAppendedId(TvContract.PreviewPrograms.CONTENT_URI, programId),
                    null,
                    null
                )
            }

        spec.programs.forEach { program ->
            val values = buildProgramValues(channelId, program)
            val existingId = existingPrograms[program.key]
            if (existingId == null) {
                context.contentResolver.insert(TvContract.PreviewPrograms.CONTENT_URI, values)
            } else {
                context.contentResolver.update(
                    ContentUris.withAppendedId(TvContract.PreviewPrograms.CONTENT_URI, existingId),
                    values,
                    null,
                    null
                )
            }
        }
    }

    private fun loadExistingPrograms(channelId: Long): Map<String, Long> {
        val projection = arrayOf(BaseColumns._ID, PREVIEW_COLUMN_INTERNAL_PROVIDER_ID)
        return context.contentResolver.query(
            TvContract.buildPreviewProgramsUriForChannel(channelId),
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val keyIndex = cursor.getColumnIndexOrThrow(PREVIEW_COLUMN_INTERNAL_PROVIDER_ID)
            buildMap {
                while (cursor.moveToNext()) {
                    put(cursor.getString(keyIndex), cursor.getLong(idIndex))
                }
            }
        }.orEmpty()
    }

    private fun buildChannelValues(spec: RecommendationChannelSpec): ContentValues = ContentValues().apply {
        put(CHANNEL_COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
        put(CHANNEL_COLUMN_DISPLAY_NAME, spec.title)
        put(CHANNEL_COLUMN_DESCRIPTION, spec.description)
        put(CHANNEL_COLUMN_INTERNAL_PROVIDER_ID, spec.key)
        put(CHANNEL_COLUMN_APP_LINK_INTENT_URI, buildBrowseIntent().toUri(Intent.URI_INTENT_SCHEME))
    }

    private fun buildProgramValues(channelId: Long, spec: RecommendationProgramSpec): ContentValues = ContentValues().apply {
        put(PREVIEW_COLUMN_CHANNEL_ID, channelId)
        put(PREVIEW_COLUMN_TYPE, previewProgramType(spec.contentType))
        put(PREVIEW_COLUMN_TITLE, spec.title)
        put(PREVIEW_COLUMN_DESCRIPTION, spec.description)
        put(PREVIEW_COLUMN_POSTER_ART_URI, spec.posterArtUri.toString())
        put(PREVIEW_COLUMN_INTENT_URI, spec.intentUri)
        put(PREVIEW_COLUMN_WEIGHT, spec.weight)
        put(PREVIEW_COLUMN_INTERNAL_PROVIDER_ID, spec.key)
        put(PREVIEW_COLUMN_LAST_PLAYBACK_POSITION_MILLIS, spec.playbackPositionMillis)
        put(PREVIEW_COLUMN_DURATION_MILLIS, spec.durationMillis)
        spec.episodeLabel?.putInto(this)
    }

    private fun previewProgramType(contentType: ContentType): Int = when (contentType) {
        ContentType.MOVIE -> TvContract.PreviewPrograms.TYPE_MOVIE
        ContentType.SERIES,
        ContentType.SERIES_EPISODE -> TvContract.PreviewPrograms.TYPE_TV_EPISODE
        ContentType.LIVE -> TvContract.PreviewPrograms.TYPE_CLIP
    }

    private fun buildBrowseIntent(): Intent =
        LauncherIntents.destinationIntent(context, ExternalDestination.Home)

    private fun requestChannelBrowsable(channelId: Long) {
        runCatching {
            TvContract.requestChannelBrowsable(context, channelId)
        }.onFailure { throwable ->
            Log.w(TAG, "Unable to request browsable state for channel $channelId", throwable)
        }
    }

    private fun updateChannelLogo(channelId: Long) {
        runCatching {
            context.contentResolver.openOutputStream(TvContract.buildChannelLogoUri(channelId), "w")
                ?.use(::writeDefaultLogo)
        }.onFailure { throwable ->
            Log.w(TAG, "Unable to write channel logo for $channelId", throwable)
        }
    }

    private fun writeDefaultLogo(stream: OutputStream) {
        val bitmap = BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher_vault)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
    }

    private fun deleteAllManagedChannels() {
        loadExistingChannels().values.forEach(::deleteChannel)
    }

    private fun deleteChannel(channelId: Long) {
        context.contentResolver.delete(
            ContentUris.withAppendedId(TvContract.Channels.CONTENT_URI, channelId),
            null,
            null
        )
    }

    private fun artworkUri(url: String?): Uri {
        val remoteArtwork = url?.takeIf { it.isNotBlank() }
        if (remoteArtwork != null) {
            return Uri.parse(remoteArtwork)
        }
        return Uri.parse("android.resource://${context.packageName}/${R.mipmap.ic_launcher_vault}")
    }

    private data class RecommendationChannelSpec(
        val key: String,
        val title: String,
        val description: String,
        val programs: List<RecommendationProgramSpec>,
        val isDegraded: Boolean = false
    )

    private data class RecommendationProgramSpec(
        val key: String,
        val title: String,
        val description: String,
        val posterArtUri: Uri,
        val intentUri: String,
        val weight: Int,
        val durationMillis: Long,
        val playbackPositionMillis: Long,
        val contentType: ContentType,
        /** Episodes in Continue watching: series name, season, episode and episode title. */
        val episodeLabel: LauncherEpisodeLabel? = null
    )

    private companion object {
        const val TAG = "LauncherRecommendations"
        const val MIN_REFRESH_INTERVAL_MS = 15 * 60 * 1000L
        const val CHANNEL_SIZE = 12
        const val CATEGORY_SYNC_WAIT_MS = 20_000L
        const val CHANNEL_CONTINUE_WATCHING = "streamvault_continue_watching"
        const val CHANNEL_TOP_MOVIES = "streamvault_top_movies"
        const val CHANNEL_FRESH_SERIES = "streamvault_fresh_series"
        val MANAGED_CHANNEL_KEYS = setOf(
            CHANNEL_CONTINUE_WATCHING,
            CHANNEL_TOP_MOVIES,
            CHANNEL_FRESH_SERIES
        )
        const val TOP_MOVIE_WEIGHT_BASE = 10_000
        const val FRESH_SERIES_WEIGHT_BASE = 9_000
        const val CHANNEL_COLUMN_TYPE = "type"
        const val CHANNEL_COLUMN_DISPLAY_NAME = "display_name"
        const val CHANNEL_COLUMN_DESCRIPTION = "description"
        const val CHANNEL_COLUMN_INTERNAL_PROVIDER_ID = "internal_provider_id"
        const val CHANNEL_COLUMN_APP_LINK_INTENT_URI = "app_link_intent_uri"
        const val PREVIEW_COLUMN_CHANNEL_ID = "channel_id"
        const val PREVIEW_COLUMN_TYPE = "type"
        const val PREVIEW_COLUMN_TITLE = "title"
        const val PREVIEW_COLUMN_DESCRIPTION = "description"
        const val PREVIEW_COLUMN_POSTER_ART_URI = "poster_art_uri"
        const val PREVIEW_COLUMN_INTENT_URI = "intent_uri"
        const val PREVIEW_COLUMN_WEIGHT = "weight"
        const val PREVIEW_COLUMN_INTERNAL_PROVIDER_ID = "internal_provider_id"
        const val PREVIEW_COLUMN_LAST_PLAYBACK_POSITION_MILLIS = "last_playback_position_millis"
        const val PREVIEW_COLUMN_DURATION_MILLIS = "duration_millis"
    }
}