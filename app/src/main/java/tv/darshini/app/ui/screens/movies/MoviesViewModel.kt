package tv.darshini.app.ui.screens.movies

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import tv.darshini.app.ui.screens.vod.VodCategoryMemory
import androidx.lifecycle.viewModelScope
import tv.darshini.data.preferences.PreferencesRepository
import tv.darshini.app.ui.model.VodViewMode
import tv.darshini.app.ui.model.applyProviderCategoryDisplayPreferences
import tv.darshini.domain.manager.ParentalControlManager
import tv.darshini.domain.model.Category
import tv.darshini.domain.model.CategorySortMode
import tv.darshini.domain.model.ContentType
import tv.darshini.domain.model.LibraryFilterBy
import tv.darshini.domain.model.LibraryFilterType
import tv.darshini.domain.model.LibraryBrowseQuery
import tv.darshini.domain.model.LibrarySortBy
import tv.darshini.domain.model.Movie
import tv.darshini.domain.model.PlaybackHistory
import tv.darshini.domain.model.ProviderType
import tv.darshini.domain.model.Result
import tv.darshini.domain.repository.FavoriteRepository
import tv.darshini.domain.repository.MovieRepository
import tv.darshini.domain.repository.PlaybackHistoryRepository
import tv.darshini.domain.repository.ProviderRepository
import tv.darshini.domain.usecase.ContinueWatchingResult
import tv.darshini.domain.usecase.ContinueWatchingScope
import tv.darshini.domain.usecase.GetContinueWatching
import tv.darshini.domain.usecase.GetCustomCategories
import tv.darshini.app.ui.screens.vod.createVodGroup
import tv.darshini.app.ui.screens.vod.incrementVodSelectedCategoryLoadLimit
import tv.darshini.app.ui.screens.vod.buildVodPreviewCatalog
import tv.darshini.app.ui.screens.vod.buildVodSearchCatalog
import tv.darshini.app.ui.screens.vod.loadVodReorderItems
import tv.darshini.app.ui.screens.vod.matchesVodGroupMembership
import tv.darshini.app.ui.screens.vod.moveVodItemDown
import tv.darshini.app.ui.screens.vod.moveVodItemUp
import tv.darshini.app.ui.screens.vod.selectVodCategory
import tv.darshini.app.ui.screens.vod.saveVodReorder
import tv.darshini.app.ui.screens.vod.setVodLibraryFilterType
import tv.darshini.app.ui.screens.vod.setVodLibrarySortBy
import tv.darshini.app.ui.screens.vod.setVodSearchQuery
import tv.darshini.app.ui.screens.vod.setVodFavorite
import tv.darshini.app.ui.screens.vod.updateVodGroupMembership
import tv.darshini.app.ui.screens.vod.VodBrowseDefaults
import tv.darshini.app.util.isPlaybackComplete
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MovieLibraryLens {
    FAVORITES,
    CONTINUE,
    TOP_RATED,
    FRESH
}

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MoviesViewModel @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val movieRepository: MovieRepository,
    private val preferencesRepository: PreferencesRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val getContinueWatching: GetContinueWatching,
    private val getCustomCategories: GetCustomCategories,
    private val parentalControlManager: ParentalControlManager,
    private val savedStateHandle: SavedStateHandle,
    private val categoryMemory: VodCategoryMemory
) : ViewModel() {
    // Category to reopen once the catalog has loaded: the one open before the app restarted (saved state)
    // or before this screen was rebuilt (category memory).
    private var pendingRestoredCategory: String? =
        savedStateHandle.get<String>(SELECTED_CATEGORY_KEY) ?: categoryMemory.get(VodCategoryMemory.MOVIES)
    private val restoredFocusedId: Long? =
        savedStateHandle.get<Long>(FOCUSED_TITLE_KEY) ?: categoryMemory.getFocused(VodCategoryMemory.MOVIES)

    private companion object {
        const val SELECTED_CATEGORY_KEY = "selected_category"
        const val FOCUSED_TITLE_KEY = "focused_title"
        const val UNCATEGORIZED = "Uncategorized"
        const val MIN_SEARCH_QUERY_LENGTH = 2
        const val FAVORITE_ID_FETCH_BUFFER = 80
        const val INITIAL_PREVIEW_BATCH_SIZE = 6
    }

    private val _uiState = MutableStateFlow(MoviesUiState())
    val uiState: StateFlow<MoviesUiState> = _uiState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    private val searchQueryForBrowse = _searchQuery
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce { query ->
            if (query.isBlank() || query.length < MIN_SEARCH_QUERY_LENGTH) 0L else 300L
        }
    private val _selectedCategoryLoadLimit = MutableStateFlow(VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE)
    private val _selectedLibraryFilterType = MutableStateFlow(LibraryFilterType.ALL)
    private val _selectedLibrarySortBy = MutableStateFlow(LibrarySortBy.LIBRARY)
    private val _previewBatchSize = MutableStateFlow(INITIAL_PREVIEW_BATCH_SIZE)
    private var activeProviderId: Long? = null
    // Reset preview pagination only on the first genuine screen entry. Returning from a child
    // screen (e.g. MovieDetail) re-composes MoviesScreen and re-runs the entry hook; trimming the
    // paged-in rows there would discard the user's scroll position and focus target.
    private var hasInitializedPreviewRows = false

    private data class PreviewLoadResult(
        val snapshot: MovieCatalogSnapshot,
        val isLoadingPreviewRows: Boolean,
        val hasMorePreviewRows: Boolean
    )

    init {
        viewModelScope.launch {
            providerRepository.getProviders().collectLatest { providers ->
                _uiState.update {
                    it.copy(
                        hasProviders = providers.isNotEmpty(),
                        isLoading = if (providers.isEmpty()) false else it.isLoading
                    )
                }
            }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider().collectLatest { provider ->
                activeProviderId = provider?.id
                _uiState.update {
                    it.copy(
                        hasActiveProvider = provider != null,
                        isLoading = if (provider == null) false else it.isLoading,
                        isLoadingSelectedCategory = if (provider == null) false else it.isLoadingSelectedCategory,
                        isLoadingPreviewRows = if (provider == null) false else it.isLoadingPreviewRows
                    )
                }
            }
        }

        viewModelScope.launch {
            try {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .flatMapLatest { provider ->
                    activeProviderId = provider.id
                    combine(
                        favoriteRepository.getAllFavorites(provider.id, ContentType.MOVIE),
                        getCustomCategories(provider.id, ContentType.MOVIE),
                        movieRepository.getCategories(provider.id).distinctUntilChanged(),
                        movieRepository.getCategoryItemCounts(provider.id).distinctUntilChanged(),
                        movieRepository.getLibraryCount(provider.id).distinctUntilChanged(),
                        preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.MOVIE),
                        preferencesRepository.getCategorySortMode(provider.id, ContentType.MOVIE),
                        preferencesRepository.getCategoryLanguagePriority(provider.id, ContentType.MOVIE)
                    ) { values ->
                        val allFavorites = values[0] as List<tv.darshini.domain.model.Favorite>
                        val customCategories = values[1] as List<Category>
                        val providerCategories = values[2] as List<Category>
                        val providerCategoryCounts = values[3] as Map<Long, Int>
                        val libraryCount = values[4] as Int
                        val hiddenCategoryIds = values[5] as Set<Long>
                        val sortMode = values[6] as CategorySortMode
                        val priorityKeywords = values[7] as List<String>
                        val visibleProviderCategories = applyProviderCategoryDisplayPreferences(
                            categories = providerCategories,
                            hiddenCategoryIds = hiddenCategoryIds,
                            sortMode = sortMode,
                            priorityKeywords = priorityKeywords
                        ).let { categories ->
                            if (provider.type == ProviderType.STALKER_PORTAL) {
                                categories.filterNot(::isLikelyProviderWideStalkerCategory)
                            } else {
                                categories
                            }
                        }
                        MovieCatalogDependencies(
                            allFavorites = allFavorites,
                            customCategories = customCategories,
                            providerCategories = visibleProviderCategories,
                            providerCategoryCounts = providerCategoryCounts,
                            libraryCount = libraryCount,
                            hiddenCategoryIds = hiddenCategoryIds,
                            categorySortMode = sortMode
                        )
                    }.combine(searchQueryForBrowse) { dependencies, query ->
                        MovieCatalogParams(
                            providerId = provider.id,
                            allFavorites = dependencies.allFavorites,
                            customCategories = dependencies.customCategories,
                            providerCategories = dependencies.providerCategories,
                            providerCategoryCounts = dependencies.providerCategoryCounts,
                            libraryCount = dependencies.libraryCount,
                            hiddenCategoryIds = dependencies.hiddenCategoryIds,
                            categorySortMode = dependencies.categorySortMode,
                            query = query
                        )
                    }
                    .distinctUntilChangedBy { params ->
                        params.copy(
                            providerCategoryCounts = emptyMap(),
                            libraryCount = 0
                        )
                    }
                }
                .flatMapLatest { params ->
                    _previewBatchSize.flatMapLatest { batchSize ->
                        if (params.query.isBlank()) {
                            val categoryIds = params.providerCategories.take(batchSize).map { it.id }
                            if (categoryIds.isEmpty()) {
                                flow {
                                    emit(PreviewLoadResult(buildPreviewCatalog(params, emptyMap()), false, false))
                                }
                            } else {
                                movieRepository.getCategoryPreviewRows(
                                    providerId = params.providerId,
                                    categoryIds = categoryIds,
                                    limitPerCategory = VodBrowseDefaults.PREVIEW_ROW_LIMIT
                                ).map { providerPreviews ->
                                    val isLoading = categoryIds.all { id -> providerPreviews[id].isNullOrEmpty() }
                                    val hasMore = params.providerCategories.size > batchSize
                                    PreviewLoadResult(buildPreviewCatalog(params, providerPreviews), isLoading, hasMore)
                                }
                            }
                        } else if (params.query.length < MIN_SEARCH_QUERY_LENGTH) {
                            flow {
                                emit(PreviewLoadResult(
                                    buildSearchCatalog(
                                        movies = emptyList(),
                                        allFavorites = params.allFavorites,
                                        customCategories = params.customCategories,
                                        providerCategories = params.providerCategories,
                                        hiddenCategoryIds = params.hiddenCategoryIds
                                    ).copy(libraryCount = 0),
                                    false, false
                                ))
                            }
                        } else {
                            movieRepository.searchMovies(params.providerId, params.query)
                                .map { searchResults ->
                                    PreviewLoadResult(
                                        buildSearchCatalog(
                                            movies = searchResults,
                                            allFavorites = params.allFavorites,
                                            customCategories = params.customCategories,
                                            providerCategories = params.providerCategories,
                                            hiddenCategoryIds = params.hiddenCategoryIds
                                        ).copy(libraryCount = searchResults.size),
                                        false, false
                                    )
                                }
                                .onStart {
                                    emit(PreviewLoadResult(
                                        snapshot = MovieCatalogSnapshot(emptyMap(), emptyList(), emptyMap(), 0, emptyList()),
                                        isLoadingPreviewRows = true,
                                        hasMorePreviewRows = false
                                    ))
                                }
                        }
                    }
                }
                .collect { result ->
                    val snapshot = result.snapshot
                    val isReordering = _uiState.value.isReorderMode
                    val currentSelected = _uiState.value.selectedCategory
                    val preserveSelectedCategory = currentSelected != null && _searchQuery.value.isNotBlank()
                    val resolvedSelected = currentSelected?.takeIf { selected ->
                        val customCategoryNames = _uiState.value.categories.mapTo(linkedSetOf()) { it.name }
                        val providerCategoryNames = snapshot.providerCategories.mapTo(linkedSetOf()) { it.name }
                        preserveSelectedCategory ||
                            selected == _uiState.value.fullLibraryCategoryName ||
                            selected in snapshot.categoryNames ||
                            selected in providerCategoryNames ||
                            selected in customCategoryNames
                    }
                    _uiState.update {
                        it.copy(
                            moviesByCategory = snapshot.grouped,
                            categoryNames = snapshot.categoryNames,
                            categoryCounts = snapshot.categoryCounts,
                            libraryCount = snapshot.libraryCount,
                            providerCategories = snapshot.providerCategories,
                            selectedCategory = resolvedSelected,
                            selectedCategoryItems = if (resolvedSelected == null) emptyList() else it.selectedCategoryItems,
                            selectedCategoryLoadedCount = if (resolvedSelected == null) 0 else it.selectedCategoryLoadedCount,
                            selectedCategoryTotalCount = if (resolvedSelected == null) 0 else it.selectedCategoryTotalCount,
                            canLoadMoreSelectedCategory = if (resolvedSelected == null) false else it.canLoadMoreSelectedCategory,
                            filteredMovies = if (isReordering) it.filteredMovies else emptyList(),
                            isLoading = false,
                            isLoadingPreviewRows = result.isLoadingPreviewRows,
                            hasMorePreviewRows = result.hasMorePreviewRows,
                            errorMessage = null
                        )
                    }
                    pendingRestoredCategory?.let { pending ->
                        if (!result.isLoadingPreviewRows) {
                            pendingRestoredCategory = null
                            if (_uiState.value.selectedCategory == null) {
                                restoredFocusedId?.let { id -> _uiState.update { it.copy(lastFocusedMovieId = id) } }
                                selectCategory(pending)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load movies") }
            }
        }

        viewModelScope.launch {
            preferencesRepository.vodViewMode.collectLatest { mode ->
                _uiState.update { it.copy(vodViewMode = VodViewMode.fromStorage(mode)) }
            }
        }

        viewModelScope.launch {
            preferencesRepository.vodInfiniteScroll.collectLatest { enabled ->
                _uiState.update { it.copy(vodInfiniteScroll = enabled) }
            }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .flatMapLatest { provider ->
                    combine(
                        favoriteRepository.getAllFavorites(provider.id, ContentType.MOVIE),
                        getCustomCategories(provider.id, ContentType.MOVIE),
                        movieRepository.getCategories(provider.id),
                        preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.MOVIE),
                        preferencesRepository.getCategorySortMode(provider.id, ContentType.MOVIE),
                        preferencesRepository.getCategoryLanguagePriority(provider.id, ContentType.MOVIE)
                    ) { values ->
                        val allFavorites = values[0] as List<tv.darshini.domain.model.Favorite>
                        val customCategories = values[1] as List<Category>
                        val providerCategories = values[2] as List<Category>
                        val hiddenCategoryIds = values[3] as Set<Long>
                        val sortMode = values[4] as CategorySortMode
                        val priorityKeywords = values[5] as List<String>
                        MovieCategorySelectionDependencies(
                            allFavorites = allFavorites,
                            customCategories = customCategories,
                            providerCategories = applyProviderCategoryDisplayPreferences(
                                categories = providerCategories,
                                hiddenCategoryIds = hiddenCategoryIds,
                                sortMode = sortMode,
                                priorityKeywords = priorityKeywords
                            ),
                            hiddenCategoryIds = hiddenCategoryIds
                        )
                    }.combine(
                        combine(
                            _uiState.map { it.selectedCategory }.distinctUntilChanged(),
                            _selectedCategoryLoadLimit,
                            searchQueryForBrowse,
                            _selectedLibraryFilterType,
                            _selectedLibrarySortBy
                        ) { selectedCategory, loadLimit, query, filterType, sortBy ->
                            SelectedMovieBrowseSelection(
                                selectedCategory = selectedCategory,
                                loadLimit = loadLimit,
                                query = query,
                                filterType = filterType,
                                sortBy = sortBy
                            )
                        }
                    ) { dependencies, selection ->
                        SelectedMovieCategoryRequest(
                            providerId = provider.id,
                            selectedCategory = selection.selectedCategory,
                            loadLimit = selection.loadLimit,
                            query = selection.query,
                            filterType = selection.filterType,
                            sortBy = selection.sortBy,
                            allFavorites = dependencies.allFavorites,
                            customCategories = dependencies.customCategories,
                            providerCategories = dependencies.providerCategories,
                            hiddenCategoryIds = dependencies.hiddenCategoryIds
                        )
                    }
                }
                .flatMapLatest { request ->
                    flow {
                        emit(loadSelectedCategoryItems(request))
                    }
                }
                .collect { snapshot ->
                    _uiState.update {
                        it.copy(
                            selectedCategoryItems = snapshot.items,
                            selectedCategoryLoadedCount = snapshot.loadedCount,
                            selectedCategoryTotalCount = snapshot.totalCount,
                            canLoadMoreSelectedCategory = snapshot.canLoadMore,
                            canSyncSelectedCategoryFromServer = snapshot.canSyncFromServer,
                            isLoadingSelectedCategory = false
                        )
                    }
                }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .collectLatest { provider ->
                    launch {
                        getContinueWatching(
                            providerId = provider.id,
                            limit = 20,
                            scope = ContinueWatchingScope.MOVIES
                        )
                            .collect { result ->
                                _uiState.update {
                                    it.copy(
                                        continueWatching = when (result) {
                                            is ContinueWatchingResult.Items -> result.items
                                            ContinueWatchingResult.Degraded -> emptyList()
                                        }
                                    )
                                }
                            }
                    }
                }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .flatMapLatest { provider ->
                    combine(
                        favoriteRepository.getAllFavorites(provider.id, ContentType.MOVIE),
                        playbackHistoryRepository.getRecentlyWatchedByProvider(provider.id, limit = 24),
                        movieRepository.getTopRatedPreview(provider.id, VodBrowseDefaults.PREVIEW_ROW_LIMIT),
                        movieRepository.getFreshPreview(provider.id, VodBrowseDefaults.PREVIEW_ROW_LIMIT)
                    ) { allFavorites, history, topRated, fresh ->
                        MovieLibraryLensDependencies(
                            providerId = provider.id,
                            allFavorites = allFavorites,
                            history = history,
                            topRated = topRated,
                            fresh = fresh
                        )
                    }
                }
                .collectLatest { dependencies ->
                    val globalFavoriteIds = dependencies.allFavorites
                        .asSequence()
                        .filter { it.groupId == null }
                        .map { it.contentId }
                        .toSet()
                    val favoriteIds = dependencies.allFavorites
                        .asSequence()
                        .filter { it.groupId == null }
                        .sortedBy { it.position }
                        .map { it.contentId }
                        .take(VodBrowseDefaults.PREVIEW_ROW_LIMIT)
                        .toList()
                    val continueIds = dependencies.history
                        .asSequence()
                        .filter { it.contentType == ContentType.MOVIE }
                        .sortedByDescending { it.lastWatchedAt }
                        .distinctBy { it.contentId }
                        .map { it.contentId }
                        .take(VodBrowseDefaults.PREVIEW_ROW_LIMIT)
                        .toList()

                    val favoritePreview = if (favoriteIds.isEmpty()) {
                        emptyList()
                    } else {
                        movieRepository.getMoviesByIds(favoriteIds).first().orderByIds(favoriteIds)
                    }.markMovieFavorites(globalFavoriteIds)
                    val continuePreview = if (continueIds.isEmpty()) {
                        emptyList()
                    } else {
                        movieRepository.getMoviesByIds(continueIds).first().orderByIds(continueIds)
                    }.markMovieFavorites(globalFavoriteIds)

                    _uiState.update {
                        it.copy(
                            libraryLensRows = mapOf(
                                MovieLibraryLens.FAVORITES to favoritePreview,
                                MovieLibraryLens.CONTINUE to continuePreview,
                                MovieLibraryLens.TOP_RATED to dependencies.topRated.markMovieFavorites(globalFavoriteIds),
                                MovieLibraryLens.FRESH to dependencies.fresh.markMovieFavorites(globalFavoriteIds)
                            ).filterValues { rows -> rows.isNotEmpty() }
                        )
                    }
                }
        }

        viewModelScope.launch {
            preferencesRepository.parentalControlLevel.collect { level ->
                _uiState.update { it.copy(parentalControlLevel = level) }
            }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .flatMapLatest { provider ->
                    parentalControlManager.unlockedCategoriesForProvider(provider.id)
                }
                .collectLatest { unlockedIds ->
                    _uiState.update { it.copy(unlockedCategoryIds = unlockedIds) }
                }
        }

        viewModelScope.launch {
            providerRepository.getActiveProvider()
                .filterNotNull()
                .flatMapLatest { provider -> getCustomCategories(provider.id, ContentType.MOVIE) }
                .collect { categories ->
                    _uiState.update { it.copy(categories = categories) }
                }
        }
    }

    fun selectCategory(categoryName: String?) {
        val closingCategory = _uiState.value.selectedCategory.takeIf { categoryName == null }
        _uiState.update { it.copy(returnFocusCategory = closingCategory) }
        savedStateHandle[SELECTED_CATEGORY_KEY] = categoryName
        categoryMemory.set(VodCategoryMemory.MOVIES, categoryName)
        // Load enough preview rows to include this category's shelf while the category is open, so that backing out
        // can open the page already at that shelf.
        val returnIndex = (categoryName ?: closingCategory)?.let { name ->
            _uiState.value.providerCategories.indexOfFirst { it.name == name }
        } ?: -1
        _previewBatchSize.value = if (returnIndex >= INITIAL_PREVIEW_BATCH_SIZE) {
            (returnIndex / INITIAL_PREVIEW_BATCH_SIZE + 1) * INITIAL_PREVIEW_BATCH_SIZE
        } else {
            INITIAL_PREVIEW_BATCH_SIZE
        }
        activeProviderId?.let { providerId ->
            parentalControlManager.retainUnlockedCategory(
                providerId = providerId,
                categoryId = resolveProviderCategoryId(categoryName)
            )
        }
        selectVodCategory(
            categoryName = categoryName,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            selectedLibraryFilterType = _selectedLibraryFilterType,
            selectedLibrarySortBy = _selectedLibrarySortBy,
            uiState = _uiState
        ) { selectedCategory, filterType, sortBy, isLoadingSelectedCategory ->
            copy(
                selectedCategory = selectedCategory,
                selectedLibraryFilterType = filterType,
                selectedLibrarySortBy = sortBy,
                selectedCategoryItems = emptyList(),
                selectedCategoryLoadedCount = 0,
                selectedCategoryTotalCount = 0,
                canLoadMoreSelectedCategory = false,
                isLoadingSelectedCategory = isLoadingSelectedCategory
            )
        }
    }

    fun syncCategory(category: Category) {
        val providerId = activeProviderId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPreviewRows = true) }
            if (providerRepository.isProviderSyncBusy(providerId)) {
                _uiState.update { it.copy(userMessage = "Waiting for background sync to finish…") }
            }
            val result = providerRepository.syncSingleCategory(
                providerId = providerId,
                contentType = ContentType.MOVIE,
                categoryId = category.id
            )
            _uiState.update { it.copy(isLoadingPreviewRows = false) }
            if (result is tv.darshini.domain.model.Result.Error) {
                _uiState.update { it.copy(userMessage = result.message) }
            } else {
                _uiState.update { it.copy(userMessage = "Category synced successfully") }
            }
        }
    }

    fun syncSelectedCategory() {
        val selectedName = _uiState.value.selectedCategory ?: return
        val category = _uiState.value.providerCategories.firstOrNull { it.name == selectedName } ?: return
        syncCategory(category)
    }

    fun selectFullLibraryBrowse() {
        selectCategory(VodBrowseDefaults.FULL_LIBRARY_CATEGORY)
    }

    fun loadMoreSelectedCategory() {
        incrementVodSelectedCategoryLoadLimit(
            canLoadMore = _uiState.value.canLoadMoreSelectedCategory,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit
        )
    }

    fun loadMorePreviewRows() {
        if (_uiState.value.hasMorePreviewRows && !_uiState.value.isLoadingPreviewRows) {
            _previewBatchSize.update { it + INITIAL_PREVIEW_BATCH_SIZE }
        }
    }

    fun setSearchQuery(query: String) {
        _previewBatchSize.value = INITIAL_PREVIEW_BATCH_SIZE
        setVodSearchQuery(query, _searchQuery, _uiState) { updatedQuery ->
            copy(searchQuery = updatedQuery)
        }
    }

    fun rememberFocusedMovie(movieId: Long) {
        _uiState.update { it.copy(lastFocusedMovieId = movieId, returnFocusCategory = null) }
        savedStateHandle[FOCUSED_TITLE_KEY] = movieId
        categoryMemory.setFocused(VodCategoryMemory.MOVIES, movieId)
    }

    fun removeFromContinueWatching(history: PlaybackHistory) {
        viewModelScope.launch {
            playbackHistoryRepository.removeFromHistory(history.contentId, history.contentType, history.providerId)
        }
    }

    fun resetPreviewRowsForScreenEntry() {
        if (hasInitializedPreviewRows) return
        hasInitializedPreviewRows = true
        _previewBatchSize.value = INITIAL_PREVIEW_BATCH_SIZE
        _uiState.update { state ->
            if (state.selectedCategory != null || state.searchQuery.isNotBlank()) {
                state
            } else {
                val providerNames = state.providerCategories.mapTo(linkedSetOf()) { it.name }
                val initialProviderNames = state.providerCategories
                    .take(INITIAL_PREVIEW_BATCH_SIZE)
                    .mapTo(linkedSetOf()) { it.name }
                fun keepRow(name: String): Boolean = name !in providerNames || name in initialProviderNames
                state.copy(
                    moviesByCategory = state.moviesByCategory.filterKeys(::keepRow),
                    categoryNames = state.categoryNames.filter(::keepRow),
                    categoryCounts = state.categoryCounts.filterKeys(::keepRow),
                    hasMorePreviewRows = state.providerCategories.size > INITIAL_PREVIEW_BATCH_SIZE
                )
            }
        }
    }

    fun setSelectedLibraryFilterType(filterType: LibraryFilterType) {
        setVodLibraryFilterType(
            filterType = filterType,
            selectedLibraryFilterType = _selectedLibraryFilterType,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            uiState = _uiState,
            hasSelectedCategory = { it.selectedCategory != null }
        ) { updatedFilterType, isLoadingSelectedCategory ->
            copy(
                selectedLibraryFilterType = updatedFilterType,
                selectedCategoryItems = emptyList(),
                selectedCategoryLoadedCount = 0,
                selectedCategoryTotalCount = 0,
                canLoadMoreSelectedCategory = false,
                isLoadingSelectedCategory = isLoadingSelectedCategory
            )
        }
    }

    fun setSelectedLibrarySortBy(sortBy: LibrarySortBy) {
        setVodLibrarySortBy(
            sortBy = sortBy,
            selectedLibrarySortBy = _selectedLibrarySortBy,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            uiState = _uiState,
            hasSelectedCategory = { it.selectedCategory != null }
        ) { updatedSortBy, isLoadingSelectedCategory ->
            copy(
                selectedLibrarySortBy = updatedSortBy,
                selectedCategoryItems = emptyList(),
                selectedCategoryLoadedCount = 0,
                selectedCategoryTotalCount = 0,
                canLoadMoreSelectedCategory = false,
                isLoadingSelectedCategory = isLoadingSelectedCategory
            )
        }
    }

    suspend fun verifyPin(pin: String): Boolean {
        return preferencesRepository.verifyParentalPin(pin)
    }

    fun unlockCategory(category: Category) {
        viewModelScope.launch {
            val activeProviderId = providerRepository.getActiveProvider().first()?.id ?: return@launch
            parentalControlManager.unlockCategory(activeProviderId, kotlin.math.abs(category.id))
            if (_uiState.value.selectedCategory != category.name) {
                selectCategory(category.name)
            }
        }
    }

    fun onShowDialog(movie: Movie) {
        viewModelScope.launch {
            val rawMovieIds = movie.rawMovieIdsForActions()
            val memberships = rawMovieIds
                .flatMap { rawMovieId -> favoriteRepository.getGroupMemberships(movie.providerId, rawMovieId, ContentType.MOVIE) }
                .map { groupId -> -kotlin.math.abs(groupId) }
                .distinct()
            val isFavorite = rawMovieIds.any { rawMovieId ->
                favoriteRepository.isFavorite(movie.providerId, rawMovieId, ContentType.MOVIE)
            }
            _uiState.update {
                it.copy(
                    showDialog = true,
                    selectedMovieForDialog = movie.copy(isFavorite = isFavorite),
                    dialogGroupMemberships = memberships
                )
            }
        }
    }

    fun onDismissDialog() {
        _uiState.update { it.copy(showDialog = false, selectedMovieForDialog = null) }
    }

    fun addFavorite(movie: Movie) {
        viewModelScope.launch {
            setVodFavorite(movie.providerId, movie.selectedRawMovieId(), ContentType.MOVIE, true, favoriteRepository)
            _uiState.update { it.copy(selectedMovieForDialog = movie.copy(isFavorite = true), userMessage = "Added ${movie.name} to Favorites") }
        }
    }

    fun removeFavorite(movie: Movie) {
        viewModelScope.launch {
            movie.rawMovieIdsForActions().forEach { rawMovieId ->
                setVodFavorite(movie.providerId, rawMovieId, ContentType.MOVIE, false, favoriteRepository)
            }
            _uiState.update { it.copy(selectedMovieForDialog = movie.copy(isFavorite = false), userMessage = "Removed ${movie.name} from Favorites") }
        }
    }

    fun addToGroup(movie: Movie, group: Category) {
        viewModelScope.launch {
            val memberships = updateVodGroupMembership(
                providerId = movie.providerId,
                itemId = movie.selectedRawMovieId(),
                groupId = group.id,
                contentType = ContentType.MOVIE,
                shouldBeMember = true,
                favoriteRepository = favoriteRepository
            )
            _uiState.update { it.copy(dialogGroupMemberships = memberships) }
        }
    }

    fun removeFromGroup(movie: Movie, group: Category) {
        viewModelScope.launch {
            movie.rawMovieIdsForActions().forEach { rawMovieId ->
                updateVodGroupMembership(
                    providerId = movie.providerId,
                    itemId = rawMovieId,
                    groupId = group.id,
                    contentType = ContentType.MOVIE,
                    shouldBeMember = false,
                    favoriteRepository = favoriteRepository
                )
            }
            val memberships = movie.rawMovieIdsForActions()
                .flatMap { rawMovieId -> favoriteRepository.getGroupMemberships(movie.providerId, rawMovieId, ContentType.MOVIE) }
                .map { groupId -> -kotlin.math.abs(groupId) }
                .distinct()
            _uiState.update { it.copy(dialogGroupMemberships = memberships) }
        }
    }

    fun createCustomGroup(name: String) {
        val normalizedName = name.trim()
        val validationError = validateGroupName(normalizedName)
        if (validationError != null) {
            _uiState.update { it.copy(userMessage = validationError) }
            return
        }

        viewModelScope.launch {
            val providerId = activeProviderId ?: return@launch
            when (val result = createVodGroup(providerId, normalizedName, ContentType.MOVIE, favoriteRepository)) {
                is Result.Success -> {
                    val selectedMovie = _uiState.value.selectedMovieForDialog
                    val memberships = if (selectedMovie != null) {
                        updateVodGroupMembership(
                            providerId = selectedMovie.providerId,
                            itemId = selectedMovie.selectedRawMovieId(),
                            groupId = result.data.id,
                            contentType = ContentType.MOVIE,
                            shouldBeMember = true,
                            favoriteRepository = favoriteRepository
                        )
                    } else {
                        _uiState.value.dialogGroupMemberships
                    }
                    _uiState.update {
                        it.copy(
                            dialogGroupMemberships = memberships,
                            userMessage = if (selectedMovie != null) {
                                "Created group $normalizedName and added ${selectedMovie.name}"
                            } else {
                                "Created group $normalizedName"
                            }
                        )
                    }
                }
                is Result.Error -> {
                    _uiState.update { it.copy(userMessage = result.message) }
                }
                Result.Loading -> Unit
            }
        }
    }

    fun showCategoryOptions(categoryName: String) {
        val matchedCategory = _uiState.value.categories.find { it.name == categoryName }
            ?: _uiState.value.providerCategories.find { it.name == categoryName }
            ?: if (categoryName == VodBrowseDefaults.FAVORITES_CATEGORY) {
                Category(
                    id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
                    name = VodBrowseDefaults.FAVORITES_CATEGORY,
                    type = ContentType.MOVIE,
                    isVirtual = true
                )
            } else {
                null
            }

        if (matchedCategory != null) {
            _uiState.update { it.copy(selectedCategoryForOptions = matchedCategory) }
        }
    }

    fun dismissCategoryOptions() {
        _uiState.update { it.copy(selectedCategoryForOptions = null) }
    }

    private fun resolveProviderCategoryId(categoryName: String?): Long? =
        _uiState.value.providerCategories
            .firstOrNull { it.name == categoryName && !it.isVirtual && it.id > 0L }
            ?.id

    fun hideCategory(category: Category) {
        if (category.isVirtual) return
        viewModelScope.launch {
            val providerId = providerRepository.getActiveProvider().first()?.id ?: return@launch
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = ContentType.MOVIE,
                categoryId = category.id,
                hidden = true
            )
            if (_uiState.value.selectedCategory == category.name) {
                selectCategory(null)
            } else {
                dismissCategoryOptions()
            }
            _uiState.update { it.copy(userMessage = "Hidden category ${category.name}") }
        }
    }

    fun requestRenameGroup(category: Category) {
        if (!category.isVirtual || category.id == VodBrowseDefaults.FAVORITES_SENTINEL_ID) return
        _uiState.update {
            it.copy(
                selectedCategoryForOptions = null,
                showRenameGroupDialog = true,
                groupToRename = category,
                renameGroupError = null
            )
        }
    }

    fun cancelRenameGroup() {
        _uiState.update {
            it.copy(
                showRenameGroupDialog = false,
                groupToRename = null,
                renameGroupError = null
            )
        }
    }

    fun confirmRenameGroup(name: String) {
        val category = _uiState.value.groupToRename ?: return
        val normalizedName = name.trim()
        val validationError = validateGroupName(normalizedName, currentGroupId = category.id)
        if (validationError != null) {
            _uiState.update { it.copy(renameGroupError = validationError) }
            return
        }

        viewModelScope.launch {
            favoriteRepository.renameGroup(-category.id, normalizedName)
            _uiState.update {
                it.copy(
                    showRenameGroupDialog = false,
                    groupToRename = null,
                    renameGroupError = null,
                    userMessage = "Renamed group to $normalizedName"
                )
            }
        }
    }

    fun requestDeleteGroup(category: Category) {
        if (!category.isVirtual || category.id == VodBrowseDefaults.FAVORITES_SENTINEL_ID) return
        _uiState.update {
            it.copy(
                selectedCategoryForOptions = null,
                showDeleteGroupDialog = true,
                groupToDelete = category
            )
        }
    }

    fun cancelDeleteGroup() {
        _uiState.update { it.copy(showDeleteGroupDialog = false, groupToDelete = null) }
    }

    fun confirmDeleteGroup() {
        val category = _uiState.value.groupToDelete ?: return
        viewModelScope.launch {
            favoriteRepository.deleteGroup(-category.id)
            _uiState.update {
                it.copy(
                    showDeleteGroupDialog = false,
                    groupToDelete = null,
                    userMessage = "Deleted group ${category.name}"
                )
            }
        }
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun enterCategoryReorderMode(category: Category) {
        dismissCategoryOptions()
        viewModelScope.launch {
            val moviesInView = loadReorderMovies(category)
            _uiState.update {
                it.copy(
                    isReorderMode = true,
                    reorderCategory = category,
                    filteredMovies = moviesInView
                )
            }
        }
    }

    fun exitCategoryReorderMode() {
        _uiState.update {
            it.copy(
                isReorderMode = false,
                reorderCategory = null,
                filteredMovies = emptyList()
            )
        }
    }

    fun moveItemUp(movie: Movie) {
        val reordered = moveVodItemUp(_uiState.value.filteredMovies, movie)
        if (reordered !== _uiState.value.filteredMovies) {
            _uiState.update { it.copy(filteredMovies = reordered) }
        }
    }

    fun moveItemDown(movie: Movie) {
        val reordered = moveVodItemDown(_uiState.value.filteredMovies, movie)
        if (reordered !== _uiState.value.filteredMovies) {
            _uiState.update { it.copy(filteredMovies = reordered) }
        }
    }

    fun saveReorder() {
        val state = _uiState.value
        val category = state.reorderCategory ?: return
        val currentList = state.filteredMovies

        exitCategoryReorderMode()

        viewModelScope.launch {
            try {
                saveVodReorder(
                    providerId = activeProviderId ?: return@launch,
                    category = category,
                    currentItems = currentList,
                    contentType = ContentType.MOVIE,
                    favoriteRepository = favoriteRepository,
                    itemId = Movie::id
                )
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun loadReorderMovies(category: Category): List<Movie> {
        return loadVodReorderItems(
            providerId = activeProviderId ?: return emptyList(),
            category = category,
            contentType = ContentType.MOVIE,
            favoriteRepository = favoriteRepository,
            loadByIds = { ids -> movieRepository.getMoviesByIds(ids).first() },
            itemId = Movie::id
        )
    }

    private suspend fun buildPreviewCatalog(
        params: MovieCatalogParams,
        providerPreviews: Map<Long?, List<Movie>>
    ): MovieCatalogSnapshot {
        val snapshot = buildVodPreviewCatalog(
            allFavorites = params.allFavorites,
            customCategories = params.customCategories,
            providerCategories = params.providerCategories,
            providerCategoryCounts = params.providerCategoryCounts,
            libraryCount = params.libraryCount,
            hiddenProviderCategoryIds = params.hiddenCategoryIds,
            loadItemsByIds = { ids -> movieRepository.getMoviesByIds(ids).first() },
            providerPreviews = providerPreviews,
            itemIds = { movie -> movie.rawMovieIdsForActions() },
            itemCategoryId = Movie::categoryId,
            copyWithFavorite = { movie, isFavorite -> movie.copy(isFavorite = isFavorite) }
        )
        return MovieCatalogSnapshot(
            grouped = snapshot.grouped,
            categoryNames = snapshot.categoryNames,
            categoryCounts = snapshot.categoryCounts,
            libraryCount = snapshot.libraryCount,
            providerCategories = params.providerCategories
        )
    }

    private fun buildSearchCatalog(
        movies: List<Movie>,
        allFavorites: List<tv.darshini.domain.model.Favorite>,
        customCategories: List<Category>,
        providerCategories: List<Category>,
        hiddenCategoryIds: Set<Long>
    ): MovieCatalogSnapshot {
        val snapshot = buildVodSearchCatalog(
            items = movies,
            allFavorites = allFavorites,
            customCategories = customCategories,
            providerCategories = providerCategories,
            hiddenProviderCategoryIds = hiddenCategoryIds,
            itemIds = { movie -> movie.rawMovieIdsForActions() },
            itemCategoryId = Movie::categoryId,
            itemCategoryName = Movie::categoryName,
            copyWithFavorite = { movie, isFavorite -> movie.copy(isFavorite = isFavorite) },
            uncategorizedName = UNCATEGORIZED
        )
        return MovieCatalogSnapshot(
            grouped = snapshot.grouped,
            categoryNames = snapshot.categoryNames,
            categoryCounts = snapshot.categoryCounts,
            libraryCount = snapshot.libraryCount,
            providerCategories = providerCategories
        )
    }

    private fun isLikelyProviderWideStalkerCategory(category: Category): Boolean {
        val name = category.name.trim().lowercase()
        return name == "*" ||
            name == "all" ||
            name == "all movies" ||
            name == "all vod" ||
            name == "all videos" ||
            name == "all categories"
    }

    private suspend fun loadSelectedCategoryItems(
        request: SelectedMovieCategoryRequest
    ): SelectedMovieCategorySnapshot {
        if (request.selectedCategory.isNullOrBlank()) {
            return SelectedMovieCategorySnapshot()
        }
        val effectiveQuery = request.query.takeIf { it.trim().length >= MIN_SEARCH_QUERY_LENGTH }.orEmpty()

        val globalFavoriteIds = request.allFavorites
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()

        val (selectedItems, totalCount, hasMoreRemote) = when (request.selectedCategory) {
            VodBrowseDefaults.FULL_LIBRARY_CATEGORY -> {
                val result = movieRepository
                    .browseMovies(
                        LibraryBrowseQuery(
                            providerId = request.providerId,
                            sortBy = request.sortBy,
                            filterBy = LibraryFilterBy(type = request.filterType),
                            searchQuery = effectiveQuery,
                            limit = request.loadLimit,
                            offset = 0
                        )
                    )
                    .first()
                Triple(
                    result.items.filterNot { movie -> movie.categoryId in request.hiddenCategoryIds },
                    result.totalCount,
                    result.hasMoreRemote
                )
            }
            VodBrowseDefaults.FAVORITES_CATEGORY -> {
                val ids = request.allFavorites
                    .asSequence()
                    .filter { it.groupId == null }
                    .sortedBy { it.position }
                    .map { it.contentId }
                    .toList()
                val fetchIds = if (effectiveQuery.isBlank() && request.filterType == LibraryFilterType.ALL && request.sortBy == LibrarySortBy.LIBRARY) {
                    ids.take(request.loadLimit + FAVORITE_ID_FETCH_BUFFER)
                } else {
                    ids
                }
                val items = if (ids.isEmpty()) {
                    emptyList()
                } else {
                    movieRepository.getMoviesByIds(fetchIds).first()
                        .filterNot { movie -> movie.categoryId in request.hiddenCategoryIds }
                        .orderByIds(fetchIds)
                }
                val filteredItems = applyLocalBrowseToMovies(
                    items,
                    request.filterType,
                    request.sortBy,
                    effectiveQuery
                )
                Triple(
                    filteredItems.take(request.loadLimit),
                    if (fetchIds.size == ids.size) filteredItems.size else ids.size,
                    false
                )
            }
            else -> {
                val customCategory = request.customCategories.firstOrNull { it.name == request.selectedCategory }
                if (customCategory != null) {
                    val ids = request.allFavorites
                        .asSequence()
                        .filter { matchesVodGroupMembership(it.groupId, customCategory.id) }
                        .sortedBy { it.position }
                        .map { it.contentId }
                        .toList()
                    val fetchIds = if (effectiveQuery.isBlank() && request.filterType == LibraryFilterType.ALL && request.sortBy == LibrarySortBy.LIBRARY) {
                        ids.take(request.loadLimit + FAVORITE_ID_FETCH_BUFFER)
                    } else {
                        ids
                    }
                    val items = if (ids.isEmpty()) {
                        emptyList()
                    } else {
                        movieRepository.getMoviesByIds(fetchIds).first()
                            .filterNot { movie -> movie.categoryId in request.hiddenCategoryIds }
                            .orderByIds(fetchIds)
                    }
                    val filteredItems = applyLocalBrowseToMovies(
                        items,
                        request.filterType,
                        request.sortBy,
                        effectiveQuery
                    )
                    Triple(
                        filteredItems.take(request.loadLimit),
                        if (fetchIds.size == ids.size) filteredItems.size else ids.size,
                        false
                    )
                } else {
                    val providerCategory = request.providerCategories.firstOrNull { it.name == request.selectedCategory }
                    if (providerCategory != null) {
                        val result = movieRepository
                            .browseMovies(
                                LibraryBrowseQuery(
                                    providerId = request.providerId,
                                    categoryId = providerCategory.id,
                                    sortBy = request.sortBy,
                                    filterBy = LibraryFilterBy(type = request.filterType),
                                    searchQuery = effectiveQuery,
                                    limit = request.loadLimit,
                                    offset = 0
                                )
                            )
                            .first()
                        Triple(result.items, result.totalCount, result.hasMoreRemote)
                    } else {
                        Triple(emptyList<Movie>(), 0, false)
                    }
                }
            }
        }

        val enrichedItems = selectedItems.markMovieFavorites(globalFavoriteIds)
        return SelectedMovieCategorySnapshot(
            items = enrichedItems,
            loadedCount = enrichedItems.size,
            totalCount = totalCount,
            canLoadMore = totalCount > enrichedItems.size,
            canSyncFromServer = hasMoreRemote
        )
    }

    private fun validateGroupName(name: String, currentGroupId: Long? = null): String? {
        if (name.isBlank()) return "Enter a group name"
        if (name.equals("favorites", ignoreCase = true)) return "Favorites is reserved"

        val duplicate = _uiState.value.categories.any { category ->
            category.id != currentGroupId && category.name.equals(name, ignoreCase = true)
        }
        return if (duplicate) "A movie group with that name already exists" else null
    }

    private fun List<Movie>.orderByIds(ids: List<Long>): List<Movie> {
        val movieMap = associateBy { it.id }
        return ids.mapNotNull { movieMap[it] }
    }

    private fun List<Movie>.markMovieFavorites(globalFavoriteIds: Set<Long>): List<Movie> = map { movie ->
        movie.copy(isFavorite = movie.rawMovieIdsForActions().any { rawMovieId -> rawMovieId in globalFavoriteIds })
    }

    private fun Movie.selectedRawMovieId(): Long = selectedVariantId ?: id

    private fun Movie.rawMovieIdsForActions(): List<Long> =
        variants.map { it.rawMovieId }.ifEmpty { listOf(selectedRawMovieId()) }

    private fun applyLocalBrowseToMovies(
        items: List<Movie>,
        filterType: LibraryFilterType,
        sortBy: LibrarySortBy,
        query: String
    ): List<Movie> {
        val normalizedQuery = query.trim().lowercase()
        val searched = if (normalizedQuery.isBlank()) {
            items
        } else {
            items.filter { movie ->
                movie.name.contains(normalizedQuery, ignoreCase = true) ||
                    (movie.plot?.contains(normalizedQuery, ignoreCase = true) == true) ||
                    (movie.genre?.contains(normalizedQuery, ignoreCase = true) == true)
            }
        }
        val filtered = when (filterType) {
            LibraryFilterType.ALL -> searched
            LibraryFilterType.FAVORITES -> searched.filter { it.isFavorite }
            LibraryFilterType.IN_PROGRESS -> searched.filter { movie ->
                movie.watchProgress > 0L && !isPlaybackComplete(
                    movie.watchProgress,
                    movie.durationSeconds.takeIf { it > 0 }?.times(1000L) ?: 0L
                )
            }
            LibraryFilterType.UNWATCHED -> searched.filter { it.watchProgress <= 0L }
            LibraryFilterType.RECENTLY_UPDATED -> searched.filter { movieAddedScore(it) > 0L }
            LibraryFilterType.TOP_RATED -> searched.filter { it.rating > 0f }
        }
        return when (sortBy) {
            LibrarySortBy.LIBRARY -> filtered
            LibrarySortBy.TITLE -> filtered.sortedBy { it.name.lowercase() }
            LibrarySortBy.RELEASE -> filtered.sortedByDescending(::movieReleaseScore)
            LibrarySortBy.UPDATED -> filtered.sortedByDescending(::movieAddedScore)
            LibrarySortBy.RATING -> filtered.sortedByDescending { it.rating }
            LibrarySortBy.WATCH_COUNT -> filtered.sortedByDescending { it.lastWatchedAt }
        }
    }

    private fun movieReleaseScore(movie: Movie): Long =
        movie.releaseDate?.filter { it.isDigit() }?.take(8)?.toLongOrNull()
            ?: movie.year?.toLongOrNull()
            ?: movie.addedAt.takeIf { it > 0L }
            ?: 0L

    private fun movieAddedScore(movie: Movie): Long = movie.addedAt.takeIf { it > 0L } ?: 0L
}

private data class MovieCatalogParams(
    val providerId: Long,
    val allFavorites: List<tv.darshini.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val providerCategoryCounts: Map<Long, Int>,
    val libraryCount: Int,
    val hiddenCategoryIds: Set<Long>,
    val categorySortMode: CategorySortMode,
    val query: String
)

private data class MovieCatalogDependencies(
    val allFavorites: List<tv.darshini.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val providerCategoryCounts: Map<Long, Int>,
    val libraryCount: Int,
    val hiddenCategoryIds: Set<Long>,
    val categorySortMode: CategorySortMode
)

private data class MovieCatalogSnapshot(
    val grouped: Map<String, List<Movie>>,
    val categoryNames: List<String>,
    val categoryCounts: Map<String, Int>,
    val libraryCount: Int,
    val providerCategories: List<Category>
)

private data class MovieLibraryLensDependencies(
    val providerId: Long,
    val allFavorites: List<tv.darshini.domain.model.Favorite>,
    val history: List<PlaybackHistory>,
    val topRated: List<Movie>,
    val fresh: List<Movie>
)

private data class MovieCategorySelectionDependencies(
    val allFavorites: List<tv.darshini.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val hiddenCategoryIds: Set<Long>
)

private data class SelectedMovieCategoryRequest(
    val providerId: Long,
    val selectedCategory: String?,
    val loadLimit: Int,
    val query: String,
    val filterType: LibraryFilterType,
    val sortBy: LibrarySortBy,
    val allFavorites: List<tv.darshini.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val hiddenCategoryIds: Set<Long>
)

private data class SelectedMovieBrowseSelection(
    val selectedCategory: String?,
    val loadLimit: Int,
    val query: String,
    val filterType: LibraryFilterType,
    val sortBy: LibrarySortBy
)

private data class SelectedMovieCategorySnapshot(
    val items: List<Movie> = emptyList(),
    val loadedCount: Int = 0,
    val totalCount: Int = 0,
    val canLoadMore: Boolean = false,
    val canSyncFromServer: Boolean = false
)

data class MoviesUiState(
    val moviesByCategory: Map<String, List<Movie>> = emptyMap(),
    val categoryNames: List<String> = emptyList(),
    val categoryCounts: Map<String, Int> = emptyMap(),
    val libraryCount: Int = 0,
    val favoriteCategoryName: String = "\u2605 Favorites",
    val fullLibraryCategoryName: String = "__full_library__",
    val libraryLensRows: Map<MovieLibraryLens, List<Movie>> = emptyMap(),
    val selectedCategory: String? = null,
    val lastFocusedMovieId: Long? = null,
    /** Category the user just backed out of; its shelf gets focus on the way back. */
    val returnFocusCategory: String? = null,
    val selectedCategoryItems: List<Movie> = emptyList(),
    val selectedCategoryLoadedCount: Int = 0,
    val selectedCategoryTotalCount: Int = 0,
    val canLoadMoreSelectedCategory: Boolean = false,
    val canSyncSelectedCategoryFromServer: Boolean = false,
    val isLoadingSelectedCategory: Boolean = false,
    val searchQuery: String = "",
    val selectedLibraryFilterType: LibraryFilterType = LibraryFilterType.ALL,
    val selectedLibrarySortBy: LibrarySortBy = LibrarySortBy.LIBRARY,
    val vodViewMode: VodViewMode = VodViewMode.MODERN,
    val vodInfiniteScroll: Boolean = true,
    val continueWatching: List<PlaybackHistory> = emptyList(),
    val hasProviders: Boolean = false,
    val hasActiveProvider: Boolean = false,
    val isLoading: Boolean = true,
    val isLoadingPreviewRows: Boolean = false,
    val hasMorePreviewRows: Boolean = false,
    val parentalControlLevel: Int = 0,
    val unlockedCategoryIds: Set<Long> = emptySet(),
    val showDialog: Boolean = false,
    val selectedMovieForDialog: Movie? = null,
    val categories: List<Category> = emptyList(),
    val providerCategories: List<Category> = emptyList(),
    val dialogGroupMemberships: List<Long> = emptyList(),
    val userMessage: String? = null,
    val selectedCategoryForOptions: Category? = null,
    val showRenameGroupDialog: Boolean = false,
    val groupToRename: Category? = null,
    val renameGroupError: String? = null,
    val showDeleteGroupDialog: Boolean = false,
    val groupToDelete: Category? = null,
    val isReorderMode: Boolean = false,
    val reorderCategory: Category? = null,
    val filteredMovies: List<Movie> = emptyList(),
    val errorMessage: String? = null
)
