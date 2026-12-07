package tv.darshini.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tv.darshini.app.R
import tv.darshini.app.tv.LauncherRecommendationsManager
import tv.darshini.app.tv.WatchNextManager
import tv.darshini.app.ui.components.dialogs.PremiumDialog
import tv.darshini.app.ui.components.dialogs.PremiumDialogFooterButton
import tv.darshini.app.ui.interaction.TvClickableSurface
import tv.darshini.app.ui.model.applyProviderCategoryDisplayPreferences
import tv.darshini.app.ui.theme.OnBackground
import tv.darshini.app.ui.theme.OnSurface
import tv.darshini.app.ui.theme.Primary
import tv.darshini.app.ui.theme.SettingsCardBackground
import tv.darshini.data.preferences.LauncherRecommendationRow
import tv.darshini.data.preferences.LauncherRecommendationSettings
import tv.darshini.data.preferences.PreferencesRepository
import tv.darshini.domain.model.Category
import tv.darshini.domain.model.ContentType
import tv.darshini.domain.repository.MovieRepository
import tv.darshini.domain.repository.ProviderRepository
import tv.darshini.domain.repository.SeriesRepository
import javax.inject.Inject

data class LauncherRecommendationsUiState(
    val providerId: Long? = null,
    val settings: LauncherRecommendationSettings = LauncherRecommendationSettings(),
    val movieCategories: List<Category> = emptyList(),
    val seriesCategories: List<Category> = emptyList()
)

/** Controls what Darshini publishes to the Android TV home screen (any launcher that reads TV listings). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LauncherRecommendationsSettingsViewModel @Inject constructor(
    providerRepository: ProviderRepository,
    movieRepository: MovieRepository,
    seriesRepository: SeriesRepository,
    private val preferencesRepository: PreferencesRepository,
    private val launcherRecommendationsManager: LauncherRecommendationsManager,
    private val watchNextManager: WatchNextManager
) : ViewModel() {

    val state: StateFlow<LauncherRecommendationsUiState> = providerRepository.getActiveProvider()
        .flatMapLatest { provider ->
            if (provider == null) {
                flowOf(LauncherRecommendationsUiState())
            } else {
                // Same list, order and counts the Movies and Series screens show: hidden categories stay hidden.
                val movieCategories = visibleCategories(
                    categories = movieRepository.getCategories(provider.id),
                    counts = movieRepository.getCategoryItemCounts(provider.id),
                    providerId = provider.id,
                    type = ContentType.MOVIE
                )
                val seriesCategories = visibleCategories(
                    categories = seriesRepository.getCategories(provider.id),
                    counts = seriesRepository.getCategoryItemCounts(provider.id),
                    providerId = provider.id,
                    type = ContentType.SERIES
                )
                combine(
                    preferencesRepository.launcherRecommendationSettings(provider.id),
                    movieCategories,
                    seriesCategories
                ) { settings, movies, series ->
                    LauncherRecommendationsUiState(
                        providerId = provider.id,
                        settings = settings,
                        movieCategories = movies,
                        seriesCategories = series
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LauncherRecommendationsUiState())

    private fun visibleCategories(
        categories: Flow<List<Category>>,
        counts: Flow<Map<Long, Int>>,
        providerId: Long,
        type: ContentType
    ): Flow<List<Category>> = combine(
        categories,
        counts,
        preferencesRepository.getHiddenCategoryIds(providerId, type),
        preferencesRepository.getCategorySortMode(providerId, type),
        preferencesRepository.getCategoryLanguagePriority(providerId, type)
    ) { all, itemCounts, hidden, sortMode, priority ->
        applyProviderCategoryDisplayPreferences(
            categories = all
                .filterNot { it.isVirtual || it.isAdult }
                .map { category -> itemCounts[category.id]?.let { category.copy(count = it) } ?: category },
            hiddenCategoryIds = hidden,
            sortMode = sortMode,
            priorityKeywords = priority
        )
    }

    private var publishJob: Job? = null

    fun setRowEnabled(row: LauncherRecommendationRow, enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setLauncherRowEnabled(row, enabled)
            schedulePublish()
        }
    }

    fun setCategories(type: ContentType, categoryIds: Set<Long>) {
        val providerId = state.value.providerId ?: return
        viewModelScope.launch {
            preferencesRepository.setLauncherCategoryIds(providerId, type, categoryIds)
            schedulePublish()
        }
    }

    /**
     * Publish shortly after the last change (ticking several categories publishes once), bypassing the
     * 15-minute throttle so the launcher updates right away. Runs in the app scope of the managers, so
     * leaving Settings does not cancel it.
     */
    private fun schedulePublish() {
        publishJob?.cancel()
        publishJob = viewModelScope.launch {
            delay(PUBLISH_DEBOUNCE_MS)
            launcherRecommendationsManager.requestRefresh()
            watchNextManager.requestRefresh()
        }
    }

    private companion object {
        const val PUBLISH_DEBOUNCE_MS = 800L
    }
}

@Composable
internal fun LauncherRecommendationsSettingsCard(
    viewModel: LauncherRecommendationsSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pickerType by remember { mutableStateOf<ContentType?>(null) }
    val settings = state.settings

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.settings_launcher_recs_title),
            style = MaterialTheme.typography.titleMedium,
            color = Primary,
            modifier = Modifier.padding(top = 12.dp, start = 4.dp)
        )
        Text(
            text = stringResource(R.string.settings_launcher_recs_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = OnBackground.copy(alpha = 0.6f),
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
        )
        LauncherSwitchRow(
            label = stringResource(R.string.settings_launcher_recs_continue),
            checked = settings.showContinueWatching,
            onToggle = { viewModel.setRowEnabled(LauncherRecommendationRow.CONTINUE_WATCHING, it) }
        )
        LauncherSwitchRow(
            label = stringResource(R.string.settings_launcher_recs_movies),
            checked = settings.showMovies,
            onToggle = { viewModel.setRowEnabled(LauncherRecommendationRow.MOVIES, it) }
        )
        if (settings.showMovies) {
            ClickableSettingsRow(
                label = stringResource(R.string.settings_launcher_recs_movie_categories),
                value = categorySummary(settings.movieCategoryIds, state.movieCategories),
                onClick = { pickerType = ContentType.MOVIE },
                enabled = state.providerId != null,
                indent = 16.dp
            )
        }
        LauncherSwitchRow(
            label = stringResource(R.string.settings_launcher_recs_series),
            checked = settings.showSeries,
            onToggle = { viewModel.setRowEnabled(LauncherRecommendationRow.SERIES, it) }
        )
        if (settings.showSeries) {
            ClickableSettingsRow(
                label = stringResource(R.string.settings_launcher_recs_series_categories),
                value = categorySummary(settings.seriesCategoryIds, state.seriesCategories),
                onClick = { pickerType = ContentType.SERIES },
                enabled = state.providerId != null,
                indent = 16.dp
            )
        }
    }

    when (pickerType) {
        ContentType.MOVIE -> LauncherCategoryPickerDialog(
            title = stringResource(R.string.settings_launcher_recs_movie_categories),
            categories = state.movieCategories,
            initialSelection = settings.movieCategoryIds,
            onDismiss = { pickerType = null },
            onChange = { ids -> viewModel.setCategories(ContentType.MOVIE, ids) }
        )
        ContentType.SERIES -> LauncherCategoryPickerDialog(
            title = stringResource(R.string.settings_launcher_recs_series_categories),
            categories = state.seriesCategories,
            initialSelection = settings.seriesCategoryIds,
            onDismiss = { pickerType = null },
            onChange = { ids -> viewModel.setCategories(ContentType.SERIES, ids) }
        )
        else -> Unit
    }
}

@Composable
private fun categorySummary(selected: Set<Long>, categories: List<Category>): String {
    val names = categories.filter { it.id in selected }.map { it.name }
    return when {
        names.isEmpty() -> stringResource(R.string.settings_launcher_recs_automatic)
        names.size == 1 -> names.first()
        else -> stringResource(R.string.settings_launcher_recs_selected_count, names.size)
    }
}

@Composable
private fun LauncherSwitchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    TvClickableSurface(
        onClick = { onToggle(!checked) },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SettingsCardBackground,
            focusedContainerColor = Primary.copy(alpha = 0.15f)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = OnSurface, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun LauncherCategoryPickerDialog(
    title: String,
    categories: List<Category>,
    initialSelection: Set<Long>,
    onDismiss: () -> Unit,
    onChange: (Set<Long>) -> Unit
) {
    // Each tick is saved at once, so a long list never has to be scrolled to the end to reach a Save button.
    // Only what is listed counts: a category picked earlier and hidden since is dropped on the next change.
    var selection by remember { mutableStateOf<Set<Long>>(initialSelection.filterTo(mutableSetOf()) { id -> categories.any { it.id == id } }) }
    fun update(newSelection: Set<Long>) {
        selection = newSelection
        onChange(newSelection)
    }
    PremiumDialog(
        title = title,
        subtitle = stringResource(R.string.settings_launcher_recs_picker_subtitle),
        onDismissRequest = onDismiss,
        widthFraction = 0.5f,
        bodyHeightFraction = 0.6f,
        content = {
            categories.forEach { category ->
                val checked = category.id in selection
                TvClickableSurface(
                    onClick = { update(if (checked) selection - category.id else selection + category.id) },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = SettingsCardBackground,
                        focusedContainerColor = Primary.copy(alpha = 0.2f)
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = Primary)
                        )
                        Text(
                            text = category.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurface,
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                        if (category.count > 0) {
                            Text(
                                text = category.count.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = OnBackground.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_launcher_recs_clear),
                onClick = { update(emptySet()) }
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_launcher_recs_done),
                onClick = onDismiss,
                emphasized = true
            )
        }
    )
}
