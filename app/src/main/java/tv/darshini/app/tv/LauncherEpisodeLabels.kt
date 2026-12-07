package tv.darshini.app.tv

import android.content.ContentValues
import tv.darshini.domain.model.ContentType
import tv.darshini.domain.model.PlaybackHistory
import tv.darshini.domain.repository.SeriesRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How an episode reads on the TV home screen: the series name as the title, with season, episode and
 * the episode's own title in the standard TvContract columns, which launchers show as a second line
 * ("S1 · E3 · Episode title"). History stores only the episode's title, often just "Series - S01E03".
 */
data class LauncherEpisodeLabel(
    val seriesName: String,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    /** The episode's own name, or null when its title only repeats the series name and numbers. */
    val episodeTitle: String?
) {
    /** Writes title, season, episode and episode title (the same column names in both TvContract tables). */
    fun putInto(values: ContentValues) {
        values.put(COLUMN_TITLE, seriesName)
        seasonNumber?.let { values.put(COLUMN_SEASON_DISPLAY_NUMBER, it.toString()) }
        episodeNumber?.let { values.put(COLUMN_EPISODE_DISPLAY_NUMBER, it.toString()) }
        episodeTitle?.let { values.put(COLUMN_EPISODE_TITLE, it) }
    }

    private companion object {
        const val COLUMN_TITLE = "title"
        const val COLUMN_SEASON_DISPLAY_NUMBER = "season_display_number"
        const val COLUMN_EPISODE_DISPLAY_NUMBER = "episode_display_number"
        const val COLUMN_EPISODE_TITLE = "episode_title"
    }
}

@Singleton
class LauncherEpisodeLabels @Inject constructor(
    private val seriesRepository: SeriesRepository
) {

    /** The label for an episode in history; null for anything that is not an episode. */
    suspend fun labelFor(history: PlaybackHistory): LauncherEpisodeLabel? {
        if (history.contentType != ContentType.SERIES_EPISODE) return null
        val title = history.title.trim()
        val numbers = SEASON_EPISODE.find(title)
        val season = history.seasonNumber ?: numbers?.groupValues?.get(1)?.toIntOrNull()
        val episode = history.episodeNumber ?: numbers?.groupValues?.get(2)?.toIntOrNull()
        val seriesName = history.seriesId
            ?.let { id -> runCatching { seriesRepository.getSeriesById(id) }.getOrNull()?.name }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            // Not in the catalog (e.g. removed): the part of the title before "S01E03".
            ?: numbers?.let { match -> title.substring(0, match.range.first).trim(*SEPARATORS).takeIf { it.isNotEmpty() } }
            ?: return null
        return LauncherEpisodeLabel(
            seriesName = seriesName,
            seasonNumber = season,
            episodeNumber = episode,
            episodeTitle = episodeTitleFrom(title, seriesName)
        )
    }

    private fun episodeTitleFrom(title: String, seriesName: String): String? {
        var rest = title
        if (rest.startsWith(seriesName, ignoreCase = true)) rest = rest.substring(seriesName.length)
        rest = SEASON_EPISODE.replace(rest, " ")
            .replace(EPISODE_WORD, " ")
            .trim(*SEPARATORS)
            .replace(Regex("\\s{2,}"), " ")
        return rest.takeIf { it.isNotBlank() && !it.equals(seriesName, ignoreCase = true) && it.any(Char::isLetter) }
    }

    private companion object {
        val SEASON_EPISODE = Regex("(?i)\\bS(\\d{1,3})\\s*[ .x-]?\\s*E(\\d{1,4})\\b")
        val EPISODE_WORD = Regex("(?i)\\b(episode|ep)\\.?\\s*\\d+\\b")
        val SEPARATORS = charArrayOf(' ', '-', '–', '—', ':', '|', '·', '.', ',', '_')
    }
}
