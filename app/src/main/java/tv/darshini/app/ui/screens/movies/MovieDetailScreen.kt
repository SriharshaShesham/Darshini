package tv.darshini.app.ui.screens.movies

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import tv.darshini.app.R
import tv.darshini.app.device.rememberIsTelevisionDevice
import tv.darshini.app.ui.components.FocusableCard
import tv.darshini.app.ui.components.rememberCrossfadeImageModel
import tv.darshini.app.util.formatPositionMs
import tv.darshini.app.ui.components.shell.ContentMetadataStrip
import tv.darshini.app.ui.components.shell.ExternalRatingsStrip
import tv.darshini.app.ui.components.shell.StatusPill
import tv.darshini.app.ui.design.AppColors
import tv.darshini.app.ui.design.requestFocusSafely
import tv.darshini.app.ui.model.formatVodRatingLabel
import tv.darshini.domain.model.ExternalRatings
import tv.darshini.domain.model.Movie
import tv.darshini.domain.model.VodMovieVariant
import tv.darshini.app.ui.interaction.TvClickableSurface
import tv.darshini.app.ui.interaction.TvButton
import tv.darshini.app.ui.interaction.TvIconButton
import tv.darshini.domain.model.Result
import kotlinx.coroutines.launch

@Composable
fun MovieDetailScreen(
    onPlay: (Movie) -> Unit,
    onBack: () -> Unit,
    viewModel: MovieDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val movie = uiState.movie

    when {
        uiState.isLoading -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.Canvas),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.movie_loading_details), color = AppColors.TextSecondary)
            }
        }

        movie == null -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.Canvas),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = uiState.error ?: stringResource(R.string.movie_not_found),
                    color = AppColors.Live
                )
            }
        }

        else -> {
            MovieDetailContent(
                movie = movie,
                hasResume = uiState.hasResume,
                resumePositionMs = uiState.resumePositionMs,
                externalRatings = uiState.externalRatings,
                isLoadingExternalRatings = uiState.isLoadingExternalRatings,
                relatedContent = uiState.relatedContent,
                onPlay = { onPlay(movie) },
                onCopyUrl = {
                    when (val result = viewModel.resolveCopyStreamUrl()) {
                        is Result.Success -> result.data
                        is Result.Error -> null
                        Result.Loading -> null
                    }
                },
                onDownload = {},
                onToggleFavorite = viewModel::toggleFavorite,
                onSelectVariant = viewModel::selectMovieVariant,
                onRelatedClick = onPlay,
                onBack = onBack,
                viewModel = viewModel
            )
        }
    }
}

@Composable
private fun MovieDetailContent(
    movie: Movie,
    hasResume: Boolean,
    resumePositionMs: Long,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    relatedContent: List<Movie>,
    onPlay: () -> Unit,
    onCopyUrl: suspend () -> String?,
    onDownload: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectVariant: (Long) -> Unit,
    onRelatedClick: (Movie) -> Unit,
    onBack: () -> Unit,
    viewModel: MovieDetailViewModel
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val playButtonFocusRequester = remember { FocusRequester() }
    val onDownload: () -> Unit = { viewModel.downloadMovie(context) }

    val detailListState = rememberLazyListState()
    LaunchedEffect(movie.id) {
        playButtonFocusRequester.requestFocusSafely(
            tag = "MovieDetailScreen",
            target = "Play button"
        )
        // Focusing Play scrolls it into view, which cut off the title and poster above it. Put the page back
        // at its top (or, if the hero is taller than the screen, at the hero's top) once Play has focus.
        withFrameNanos { }
        detailListState.scrollToItem(0)
        withFrameNanos { }
        val info = detailListState.layoutInfo
        val hero = info.visibleItemsInfo.firstOrNull { it.index == 1 }
        if (hero == null || hero.offset + hero.size > info.viewportEndOffset) {
            detailListState.scrollToItem(1)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Canvas)
    ) {
        val compactLayout = !isTelevisionDevice && maxWidth < 900.dp
        val heroHeight = when {
            maxWidth < 700.dp -> 240.dp
            !isTelevisionDevice && maxWidth < 900.dp -> 300.dp
            else -> 440.dp
        }
        val contentPadding = if (compactLayout) {
            PaddingValues(horizontal = 16.dp, vertical = 20.dp)
        } else {
            PaddingValues(horizontal = 56.dp, vertical = 36.dp)
        }
        val posterWidth = if (compactLayout) 148.dp else 240.dp

        AsyncImage(
            model = rememberCrossfadeImageModel(movie.backdropUrl ?: movie.posterUrl),
            contentDescription = movie.name,
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .align(Alignment.TopCenter),
            contentScale = ContentScale.Crop
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, AppColors.HeroTop, AppColors.HeroBottom)
                    )
                )
        )

        LazyColumn(
            state = detailListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            item {
                TvButton(
                    onClick = onBack,
                    colors = ButtonDefaults.colors(
                        containerColor = AppColors.Surface.copy(alpha = 0.72f),
                        contentColor = AppColors.TextPrimary
                    ),
                    border = ButtonDefaults.border(
                        border = Border(border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.Outline))
                    )
                ) {
                    Text(stringResource(R.string.movie_detail_back))
                }
            }

            item {
                if (compactLayout) {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        MoviePoster(movie = movie, posterWidth = posterWidth)
                        MovieDetailHeroText(
                            movie = movie,
                            hasResume = hasResume,
                            resumePositionMs = resumePositionMs,
                            externalRatings = externalRatings,
                            isLoadingExternalRatings = isLoadingExternalRatings,
                            onPlay = onPlay,
                            onCopyUrl = {
                                coroutineScope.launch {
                                    copyStreamUrlToClipboard(context, onCopyUrl())
                                }
                            },
                            onDownload = onDownload,
                            onToggleFavorite = onToggleFavorite,
                            onSelectVariant = onSelectVariant,
                            playButtonFocusRequester = playButtonFocusRequester,
                            onPlayTrailer = {
                                resolveTrailerUrl(movie.youtubeTrailer)?.let { trailerUrl ->
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl)))
                                    }
                                }
                            },
                            onRemoveFromHistory = viewModel::removeFromWatchHistory
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        MoviePoster(movie = movie, posterWidth = posterWidth)
                        MovieDetailHeroText(
                            movie = movie,
                            hasResume = hasResume,
                            resumePositionMs = resumePositionMs,
                            externalRatings = externalRatings,
                            isLoadingExternalRatings = isLoadingExternalRatings,
                            onPlay = onPlay,
                            onCopyUrl = {
                                coroutineScope.launch {
                                    copyStreamUrlToClipboard(context, onCopyUrl())
                                }
                            },
                            onDownload = onDownload,
                            onToggleFavorite = onToggleFavorite,
                            onSelectVariant = onSelectVariant,
                            playButtonFocusRequester = playButtonFocusRequester,
                            onPlayTrailer = {
                                resolveTrailerUrl(movie.youtubeTrailer)?.let { trailerUrl ->
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl)))
                                    }
                                }
                            },
                            onRemoveFromHistory = viewModel::removeFromWatchHistory,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (relatedContent.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.movie_detail_related),
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.TextPrimary
                    )
                }
                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(relatedContent, key = { it.id }) { related ->
                            Column(
                                modifier = Modifier.width(120.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                FocusableCard(
                                    onClick = { onRelatedClick(related) },
                                    width = 120.dp,
                                    height = 180.dp,
                                    semanticsDescription = related.name
                                ) {
                                    AsyncImage(
                                        model = rememberCrossfadeImageModel(related.posterUrl ?: related.backdropUrl),
                                        contentDescription = related.name,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(12.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                Text(
                                    text = related.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AppColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoviePoster(
    movie: Movie,
    posterWidth: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .width(posterWidth)
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(24.dp))
            .background(AppColors.SurfaceElevated)
    ) {
        AsyncImage(
            model = rememberCrossfadeImageModel(movie.posterUrl ?: movie.backdropUrl),
            contentDescription = movie.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
private fun MovieDetailHeroText(
    movie: Movie,
    hasResume: Boolean,
    resumePositionMs: Long,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    onPlay: () -> Unit,
    onCopyUrl: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectVariant: (Long) -> Unit,
    playButtonFocusRequester: FocusRequester,
    onPlayTrailer: () -> Unit,
    onRemoveFromHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasTrailer = !movie.youtubeTrailer.isNullOrBlank()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(label = stringResource(R.string.nav_movies), containerColor = AppColors.BrandMuted)
            movie.rating.takeIf { it > 0f }?.let {
                StatusPill(
                    label = formatVodRatingLabel(it),
                    containerColor = AppColors.Warning,
                    contentColor = Color.Black
                )
            }
            movie.year?.takeIf { it.isNotBlank() }?.let {
                StatusPill(label = it, containerColor = AppColors.SurfaceEmphasis)
            }
        }

        Text(
            text = movie.name,
            style = MaterialTheme.typography.displayMedium,
            color = AppColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        ContentMetadataStrip(
            values = listOf(
                movie.releaseDate.orEmpty(),
                movie.duration.orEmpty(),
                movie.genre.orEmpty()
            )
        )

        ExternalRatingsStrip(
            ratings = externalRatings,
            isLoading = isLoadingExternalRatings
        )

        MovieFactGrid(movie = movie)

        MovieVersionSelector(
            variants = movie.variants,
            selectedVariantId = movie.selectedVariantId ?: movie.id,
            onSelectVariant = onSelectVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton(
                onClick = onPlay,
                modifier = Modifier.focusRequester(playButtonFocusRequester),
                colors = ButtonDefaults.colors(
                    containerColor = AppColors.Brand,
                    contentColor = Color.White,
                    focusedContainerColor = AppColors.Focus,
                    focusedContentColor = AppColors.Canvas
                )
            ) {
                Text(
                    text = if (hasResume) {
                        stringResource(R.string.movie_detail_continue)
                    } else {
                        stringResource(R.string.movie_detail_play)
                    }
                )
            }
            if (hasResume) {
                TvButton(
                    onClick = onRemoveFromHistory,
                    colors = ButtonDefaults.colors(
                        containerColor = AppColors.SurfaceEmphasis,
                        contentColor = AppColors.TextPrimary,
                        focusedContainerColor = AppColors.Focus,
                        focusedContentColor = AppColors.Canvas
                    )
                ) {
                    Text(text = stringResource(R.string.content_detail_unwatch))
                }
            }
            TvButton(
                onClick = onCopyUrl,
                colors = ButtonDefaults.colors(
                    containerColor = AppColors.SurfaceEmphasis,
                    contentColor = AppColors.TextPrimary,
                    focusedContainerColor = AppColors.Focus,
                    focusedContentColor = AppColors.Canvas
                )
            ) {
                Text(stringResource(R.string.stream_url_copy))
            }
            TvButton(
                onClick = onDownload,
                colors = ButtonDefaults.colors(
                    containerColor = AppColors.SurfaceEmphasis,
                    contentColor = AppColors.TextPrimary,
                    focusedContainerColor = AppColors.Focus,
                    focusedContentColor = AppColors.Canvas
                )
            ) {
                Text(stringResource(R.string.download_button_label))
            }
            if (hasTrailer) {
                TvButton(
                    onClick = onPlayTrailer,
                    colors = ButtonDefaults.colors(
                        containerColor = AppColors.SurfaceEmphasis,
                        contentColor = AppColors.TextPrimary,
                        focusedContainerColor = AppColors.Focus,
                        focusedContentColor = AppColors.Canvas
                    )
                ) {
                    Text(stringResource(R.string.movie_detail_trailer))
                }
            }
            TvIconButton(
                onClick = onToggleFavorite,
                colors = ButtonDefaults.colors(
                    containerColor = if (movie.isFavorite) AppColors.Brand else AppColors.SurfaceEmphasis,
                    contentColor = if (movie.isFavorite) Color.White else AppColors.TextSecondary,
                    focusedContainerColor = AppColors.Focus,
                    focusedContentColor = AppColors.Canvas
                )
            ) {
                Icon(
                    imageVector = if (movie.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(
                        if (movie.isFavorite) R.string.favorites_remove else R.string.favorites_add
                    )
                )
            }
        }

        Text(
            text = movie.plot?.ifBlank { stringResource(R.string.movie_plot_fallback) }
                ?: stringResource(R.string.movie_plot_fallback),
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextPrimary,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MovieVersionSelector(
    variants: List<VodMovieVariant>,
    selectedVariantId: Long,
    onSelectVariant: (Long) -> Unit
) {
    if (variants.size <= 1) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.movie_detail_versions),
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(variants, key = { it.rawMovieId }) { variant ->
                val selected = variant.rawMovieId == selectedVariantId
                TvButton(
                    onClick = { onSelectVariant(variant.rawMovieId) },
                    colors = ButtonDefaults.colors(
                        containerColor = if (selected) AppColors.Brand else AppColors.SurfaceEmphasis,
                        contentColor = if (selected) Color.White else AppColors.TextPrimary,
                        focusedContainerColor = AppColors.Focus,
                        focusedContentColor = AppColors.Canvas
                    )
                ) {
                    Text(
                        text = variant.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun copyStreamUrlToClipboard(context: android.content.Context, url: String?) {
    if (url.isNullOrBlank()) {
        Toast.makeText(context, context.getString(R.string.stream_url_copy_failed), Toast.LENGTH_SHORT).show()
        return
    }
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.stream_url_clip_label), url))
    Toast.makeText(context, context.getString(R.string.stream_url_copied), Toast.LENGTH_SHORT).show()
}

private fun resolveTrailerUrl(rawTrailer: String?): String? {
    val trailer = rawTrailer?.trim().orEmpty()
    if (trailer.isBlank()) return null
    return when {
        trailer.startsWith("http://", ignoreCase = true) || trailer.startsWith("https://", ignoreCase = true) -> trailer
        trailer.startsWith("youtu.be/", ignoreCase = true) -> "https://$trailer"
        trailer.startsWith("www.youtube.com/", ignoreCase = true) || trailer.startsWith("youtube.com/", ignoreCase = true) -> "https://$trailer"
        else -> "https://www.youtube.com/watch?v=$trailer"
    }
}

@Composable
private fun MovieFactGrid(movie: Movie) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MovieFactRow(label = stringResource(R.string.movie_detail_director), value = movie.director)
        MovieFactRow(label = stringResource(R.string.movie_detail_release_date), value = movie.releaseDate)
        MovieFactRow(label = stringResource(R.string.movie_detail_duration), value = movie.duration)
        MovieFactRow(label = stringResource(R.string.movie_detail_genre), value = movie.genre)
        MovieFactRow(label = stringResource(R.string.movie_detail_cast), value = movie.cast)
    }
}

@Composable
private fun MovieFactRow(
    label: String,
    value: String?
) {
    val resolvedValue = value?.takeIf { it.isNotBlank() } ?: stringResource(R.string.movie_detail_unknown)
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary,
            modifier = Modifier.width(180.dp)
        )
        Text(
            text = resolvedValue,
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
