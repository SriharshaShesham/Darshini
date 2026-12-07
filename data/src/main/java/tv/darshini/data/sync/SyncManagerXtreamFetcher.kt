package tv.darshini.data.sync

import android.util.Log
import tv.darshini.data.remote.dto.XtreamCategory
import tv.darshini.data.remote.dto.XtreamLiveStreamRow
import tv.darshini.data.remote.dto.XtreamSeriesItem
import tv.darshini.data.remote.dto.XtreamStream
import tv.darshini.data.remote.xtream.OkHttpXtreamApiService
import tv.darshini.data.remote.xtream.XtreamApiService
import tv.darshini.data.remote.xtream.XtreamProvider
import tv.darshini.data.remote.xtream.XtreamUrlFactory
import tv.darshini.domain.model.Channel
import tv.darshini.domain.model.Movie
import tv.darshini.domain.model.Provider
import tv.darshini.domain.model.Series
import tv.darshini.domain.sync.PlaybackActivitySignal
import kotlin.system.measureTimeMillis

private const val XTREAM_FETCHER_TAG = "SyncManager"

internal class SyncManagerXtreamFetcher(
    private val xtreamCatalogApiService: XtreamApiService,
    private val xtreamCatalogHttpService: OkHttpXtreamApiService,
    private val xtreamSupport: SyncManagerXtreamSupport,
    private val sanitizeThrowableMessage: (Throwable?) -> String
) {
    // Workers only check playback when they start, so a sync already running when playback begins
    // kept firing a catalog request every few hundred ms at the stream's server. Xtream panels cap
    // concurrent connections, and a stream over the cap gets an error body instead of video.
    // Waits before the request timeout starts, so the pause can't be mistaken for a slow request.
    private suspend fun awaitPlaybackIdle(kind: String, category: XtreamCategory) {
        if (!PlaybackActivitySignal.isActive) return
        Log.i(XTREAM_FETCHER_TAG, "Pausing Xtream $kind sync at '${category.categoryName}': playback active")
        PlaybackActivitySignal.awaitIdle()
        Log.i(XTREAM_FETCHER_TAG, "Resuming Xtream $kind sync: playback stopped")
    }

    suspend fun fetchLiveCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory,
        stageBatchSize: Int? = null,
        onMappedBatch: (suspend (List<Channel>) -> Unit)? = null
    ): TimedCategoryOutcome<Channel> {
        awaitPlaybackIdle("live", category)
        val endpoint = XtreamUrlFactory.buildPlayerApiUrl(
            serverUrl = provider.serverUrl,
            username = provider.username,
            password = provider.password,
            action = "get_live_streams",
            extraQueryParams = mapOf("category_id" to category.categoryId)
        )
        var mappedChannels: List<Channel> = emptyList()
        var rawCount = 0
        var categoryFailure: Throwable? = null
        val streamingStageBatchSize = stageBatchSize?.takeIf { it > 0 }

        suspend fun emitMappedChannels(channels: List<Channel>) {
            if (channels.isEmpty()) return
            onMappedBatch?.invoke(channels)
            if (onMappedBatch == null) {
                mappedChannels = mappedChannels + channels
            }
        }

        suspend fun streamThinRowsInBatches(): Pair<Int, List<Channel>> {
            val batchSize = streamingStageBatchSize
            if (batchSize == null || onMappedBatch == null) {
                val rows = ArrayList<XtreamLiveStreamRow>()
                val streamedCount = xtreamCatalogHttpService.streamLiveStreamRows(endpoint) { row -> rows += row }
                return streamedCount to api.mapLiveStreamRowsSequence(rows.asSequence()).toList()
            }

            val rawBatch = ArrayList<XtreamLiveStreamRow>(batchSize)
            var streamedCount = 0

            suspend fun flushRawBatch() {
                if (rawBatch.isEmpty()) return
                emitMappedChannels(api.mapLiveStreamRowsSequence(rawBatch.asSequence()).toList())
                rawBatch.clear()
            }

            xtreamCatalogHttpService.streamLiveStreamRows(endpoint) { row ->
                rawBatch += row
                streamedCount++
                if (rawBatch.size >= batchSize) {
                    flushRawBatch()
                }
            }
            flushRawBatch()
            return streamedCount to emptyList()
        }

        val elapsedMs = measureTimeMillis {
            when (val attempt = xtreamSupport.attemptNonCancellation {
                xtreamSupport.retryXtreamCatalogTransient(provider.id) {
                    xtreamSupport.executeXtreamRequest(provider.id, XtreamAdaptiveSyncPolicy.Stage.CATEGORY) {
                        val thinResult = runCatching {
                            streamThinRowsInBatches()
                        }
                        val thinCount = thinResult.getOrNull()?.first ?: 0
                        val thinChannels = thinResult.getOrNull()?.second.orEmpty()
                        if (thinResult.isSuccess && (thinCount == 0 || thinChannels.isNotEmpty() || onMappedBatch != null)) {
                            rawCount = thinCount
                            mappedChannels = thinChannels
                        } else {
                            thinResult.exceptionOrNull()?.let { error ->
                                Log.w(
                                    XTREAM_FETCHER_TAG,
                                    "Xtream live category '${category.categoryName}' thin decode failed; retrying legacy decode: ${sanitizeThrowableMessage(error)}"
                                )
                            }
                            val legacyStreams = xtreamCatalogApiService.getLiveStreams(endpoint)
                            rawCount = legacyStreams.size
                            emitMappedChannels(api.mapLiveStreamsResponse(legacyStreams))
                        }
                    }
                }
            }) {
                is Attempt.Success -> Unit
                is Attempt.Failure -> categoryFailure = attempt.error
            }
        }
        val outcome = when {
            categoryFailure != null -> {
                Log.w(
                    XTREAM_FETCHER_TAG,
                    "Xtream live category '${category.categoryName}' failed after ${elapsedMs}ms: ${sanitizeThrowableMessage(categoryFailure)}"
                )
                CategoryFetchOutcome.Failure(category.categoryName, categoryFailure!!)
            }
            rawCount == 0 -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream live category '${category.categoryName}' completed in ${elapsedMs}ms with a valid empty result."
                )
                CategoryFetchOutcome.Empty(category.categoryName)
            }
            else -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream live category '${category.categoryName}' completed in ${elapsedMs}ms with $rawCount raw items."
                )
                CategoryFetchOutcome.Success(category.categoryName, mappedChannels, rawCount)
            }
        }
        return TimedCategoryOutcome(category, outcome, elapsedMs)
    }

    suspend fun fetchMovieCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory,
        previewLimit: Int? = null
    ): TimedCategoryOutcome<Movie> {
        awaitPlaybackIdle("movie", category)
        var rawStreams: List<XtreamStream> = emptyList()
        var categoryFailure: Throwable? = null
        val elapsedMs = measureTimeMillis {
            when (val attempt = xtreamSupport.attemptNonCancellation {
                xtreamSupport.withMovieRequestTimeout("movie category '${category.categoryName}'") {
                    xtreamSupport.retryXtreamCatalogTransient(provider.id) {
                        xtreamSupport.executeXtreamRequest(provider.id, XtreamAdaptiveSyncPolicy.Stage.CATEGORY) {
                            xtreamCatalogApiService.getVodStreams(
                                XtreamUrlFactory.buildPlayerApiUrl(
                                    serverUrl = provider.serverUrl,
                                    username = provider.username,
                                    password = provider.password,
                                    action = "get_vod_streams",
                                    extraQueryParams = mapOf("category_id" to category.categoryId)
                                )
                            )
                        }
                    }
                }
            }) {
                is Attempt.Success -> rawStreams = attempt.value
                is Attempt.Failure -> categoryFailure = attempt.error
            }
        }
        val outcome = when {
            categoryFailure != null -> {
                Log.w(
                    XTREAM_FETCHER_TAG,
                    "Xtream movie category '${category.categoryName}' failed after ${elapsedMs}ms: ${sanitizeThrowableMessage(categoryFailure)}"
                )
                CategoryFetchOutcome.Failure(category.categoryName, categoryFailure!!)
            }
            rawStreams.isEmpty() -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream movie category '${category.categoryName}' completed in ${elapsedMs}ms with a valid empty result."
                )
                CategoryFetchOutcome.Empty(category.categoryName)
            }
            else -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream movie category '${category.categoryName}' completed in ${elapsedMs}ms with ${rawStreams.size} raw items."
                )
                CategoryFetchOutcome.Success(category.categoryName, api.mapVodStreamsResponse(rawStreams).let { if (previewLimit != null) it.take(previewLimit) else it }, rawStreams.size)
            }
        }
        return TimedCategoryOutcome(category, outcome, elapsedMs)
    }

    suspend fun fetchSeriesCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory,
        previewLimit: Int? = null
    ): TimedCategoryOutcome<Series> {
        awaitPlaybackIdle("series", category)
        var rawSeries: List<XtreamSeriesItem> = emptyList()
        var categoryFailure: Throwable? = null
        val elapsedMs = measureTimeMillis {
            when (val attempt = xtreamSupport.attemptNonCancellation {
                xtreamSupport.withSeriesRequestTimeout("series category '${category.categoryName}'") {
                    xtreamSupport.retryXtreamCatalogTransient(provider.id) {
                        xtreamSupport.executeXtreamRequest(provider.id, XtreamAdaptiveSyncPolicy.Stage.CATEGORY) {
                            xtreamCatalogApiService.getSeriesList(
                                XtreamUrlFactory.buildPlayerApiUrl(
                                    serverUrl = provider.serverUrl,
                                    username = provider.username,
                                    password = provider.password,
                                    action = "get_series",
                                    extraQueryParams = mapOf("category_id" to category.categoryId)
                                )
                            )
                        }
                    }
                }
            }) {
                is Attempt.Success -> rawSeries = attempt.value
                is Attempt.Failure -> categoryFailure = attempt.error
            }
        }
        val outcome = when {
            categoryFailure != null -> {
                Log.w(
                    XTREAM_FETCHER_TAG,
                    "Xtream series category '${category.categoryName}' failed after ${elapsedMs}ms: ${sanitizeThrowableMessage(categoryFailure)}"
                )
                CategoryFetchOutcome.Failure(category.categoryName, categoryFailure!!)
            }
            rawSeries.isEmpty() -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream series category '${category.categoryName}' completed in ${elapsedMs}ms with a valid empty result."
                )
                CategoryFetchOutcome.Empty(category.categoryName)
            }
            else -> {
                Log.i(
                    XTREAM_FETCHER_TAG,
                    "Xtream series category '${category.categoryName}' completed in ${elapsedMs}ms with ${rawSeries.size} raw items."
                )
                CategoryFetchOutcome.Success(category.categoryName, api.mapSeriesListResponse(rawSeries).let { if (previewLimit != null) it.take(previewLimit) else it }, rawSeries.size)
            }
        }
        return TimedCategoryOutcome(category, outcome, elapsedMs)
    }

}
