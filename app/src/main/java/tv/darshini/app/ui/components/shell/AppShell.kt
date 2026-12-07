package tv.darshini.app.ui.components.shell

import android.content.Context
import android.content.ContextWrapper
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Dvr
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Border
import tv.darshini.app.R
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import tv.darshini.data.preferences.PreferencesRepository
import kotlinx.coroutines.launch
import tv.darshini.app.ui.interaction.TvClickableSurface

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusTarget
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import tv.darshini.app.ui.design.requestFocusSafely
import tv.darshini.app.ui.design.requestFocusWithRetries
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.SurfaceDefaults
import tv.darshini.app.MainActivity
import tv.darshini.app.navigation.toAppRoute
import tv.darshini.app.navigation.Routes
import tv.darshini.app.ui.components.SearchInput
import tv.darshini.app.ui.design.AppColors
import tv.darshini.app.ui.design.AppMotion
import tv.darshini.app.ui.design.FocusSpec
import tv.darshini.app.ui.interaction.mouseClickable
import tv.darshini.app.ui.interaction.rememberTvInteractionSounds
import tv.darshini.app.ui.interaction.TvIconButton
import tv.darshini.app.ui.design.LocalAppShapes
import tv.darshini.app.ui.design.LocalAppSpacing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import tv.darshini.app.ui.design.LocalAppColors
import tv.darshini.app.ui.design.DarkAppColors
import tv.darshini.app.ui.design.GlassDarkAppColors
import tv.darshini.app.ui.design.GlassLightAppColors
import androidx.compose.ui.draw.drawBehind
import tv.darshini.domain.model.AppTopLevelDestination

val LocalUseSideNavigation = staticCompositionLocalOf { true }

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppShellEntryPoint {
    fun preferencesRepository(): PreferencesRepository
}

@Composable
fun ThemeToggleButton(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val preferencesRepository = remember(context) {
        EntryPointAccessors.fromApplication(context, AppShellEntryPoint::class.java).preferencesRepository()
    }
    val appTheme by preferencesRepository.appTheme.collectAsState(initial = "dark")
    val isSystemDark = isSystemInDarkTheme()

    val scope = rememberCoroutineScope()
    val themeIcon = remember(appTheme) {
        when (appTheme) {
            "light" -> Icons.Default.DarkMode
            "dark" -> Icons.Default.Star
            "glass_dark" -> Icons.Default.LightMode
            "glass_light" -> Icons.Default.LightMode
            else -> Icons.Default.LightMode
        }
    }

    TvIconButton(
        onClick = {
            scope.launch {
                val nextTheme = when (appTheme) {
                    "glass_dark" -> "glass_light"
                    "glass_light" -> "light"
                    "light" -> "dark"
                    "dark" -> "glass_dark"
                    else -> "glass_dark"
                }
                preferencesRepository.setAppTheme(nextTheme)
            }
        },
        modifier = modifier,
        colors = androidx.tv.material3.IconButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = AppColors.SurfaceEmphasis,
            contentColor = AppColors.TextSecondary,
            focusedContentColor = AppColors.TextPrimary
        ),
        border = androidx.tv.material3.IconButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = RoundedCornerShape(14.dp)
            )
        )
    ) {
        Icon(
            imageVector = themeIcon,
            contentDescription = "Toggle theme",
            modifier = Modifier.size(18.dp)
        )
    }
}

enum class AppNavigationChrome {
    Rail,
    TopBar
}

@Composable
fun AppScreenScaffold(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    navigationChrome: AppNavigationChrome = AppNavigationChrome.Rail,
    topBarVisible: Boolean = true,
    compactHeader: Boolean = false,
    showScreenHeader: Boolean = true,
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    searchPlaceholder: String? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    topBarActions: (@Composable RowScope.() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(),
    content: @Composable ColumnScope.() -> Unit
) {
    val spacing = LocalAppSpacing.current
    val resolvedChrome = if (LocalUseSideNavigation.current) AppNavigationChrome.Rail else AppNavigationChrome.TopBar

    val currentPalette = LocalAppColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val isGlassDark = currentPalette == GlassDarkAppColors
                val isGlassLight = currentPalette == GlassLightAppColors
                if (isGlassDark) {
                    // Base dark gradient
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF030812), Color(0xFF091224)),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height)
                        )
                    )
                    // Violet glow blob top-left
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x3B6D28D9), Color.Transparent),
                            center = Offset(size.width * 0.2f, size.height * 0.2f),
                            radius = size.width * 0.6f
                        ),
                        center = Offset(size.width * 0.2f, size.height * 0.2f),
                        radius = size.width * 0.6f
                    )
                    // Teal glow blob bottom-right
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x2B0D9488), Color.Transparent),
                            center = Offset(size.width * 0.8f, size.height * 0.8f),
                            radius = size.width * 0.6f
                        ),
                        center = Offset(size.width * 0.8f, size.height * 0.8f),
                        radius = size.width * 0.6f
                    )
                } else if (isGlassLight) {
                    // Base light gradient
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFFF8FAFC), Color(0xFFF1F5F9)),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height)
                        )
                    )
                    // Pink pastel glow top-left
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x40FBCFE8), Color.Transparent),
                            center = Offset(size.width * 0.2f, size.height * 0.2f),
                            radius = size.width * 0.7f
                        ),
                        center = Offset(size.width * 0.2f, size.height * 0.2f),
                        radius = size.width * 0.7f
                    )
                    // Sky blue pastel glow bottom-right
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x40BAE6FD), Color.Transparent),
                            center = Offset(size.width * 0.8f, size.height * 0.8f),
                            radius = size.width * 0.7f
                        ),
                        center = Offset(size.width * 0.8f, size.height * 0.8f),
                        radius = size.width * 0.7f
                    )
                } else {
                    // Standard theme
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                currentPalette.canvas,
                                currentPalette.canvasElevated,
                                currentPalette.surface
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height)
                        )
                    )
                }
            }
    ) {
        if (resolvedChrome == AppNavigationChrome.Rail) {
            var railExpanded by rememberSaveable { mutableStateOf(false) }
            val railWidth by animateDpAsState(
                targetValue = if (railExpanded) 240.dp else 72.dp,
                label = "railWidth"
            )
            val contentPaneFocusRequester = remember { FocusRequester() }
            var fallbackFocusBounce by remember { mutableIntStateOf(0) }
            // Plain holder, not state: read from the effect, never drives composition.
            val sinkHasFocus = remember { booleanArrayOf(false) }
            LaunchedEffect(fallbackFocusBounce) {
                if (fallbackFocusBounce > 0) {
                    android.util.Log.d("FocusDebug", "Sink caught fallback focus; bouncing into content")
                    // Retry ladder, not a single shot: the bounce runs right after composition, so
                    // the content pane often has no laid-out focusable yet (list reload, category
                    // switch). A failed single shot left focus parked on this invisible sink, one
                    // D-pad press away from the rail — which is what looked like "focus jumped to
                    // the sidebar".
                    // Only while focus is still parked here: if the screen restored focus itself in the
                    // meantime (e.g. Back to the chip that was last used), leave it where it is.
                    contentPaneFocusRequester.requestFocusWithRetries(
                        tag = "FocusDebug",
                        target = "Content pane",
                        stillWanted = { sinkHasFocus[0] }
                    )
                }
            }
            Row(modifier = Modifier.fillMaxSize()) {
                // Whenever the focused node is disposed (list reload, category switch, row
                // recomposition), Compose grants default focus to the FIRST focusable in the tree,
                // bypassing focusProperties.onEnter. That first focusable used to be the rail
                // hamburger — the reason focus kept jumping there. This invisible sink claims the
                // default grant instead and bounces focus into the content pane, whose
                // focusRestorer returns it to the last-focused item.
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .onFocusChanged {
                            sinkHasFocus[0] = it.isFocused
                            if (it.isFocused) fallbackFocusBounce++
                        }
                        .focusTarget()
                )
                DestinationRail(
                    currentRoute = currentRoute,
                    onNavigate = onNavigate,
                    isExpanded = railExpanded,
                    onToggleExpanded = { railExpanded = !railExpanded },
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(railWidth)
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = spacing.lg,
                            end = spacing.screenGutter,
                            top = spacing.safeTop,
                            bottom = spacing.safeBottom
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = spacing.lg),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.headlineMedium,
                                color = AppColors.TextPrimary
                            )
                            if (subtitle != null) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AppColors.TextSecondary
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.md)
                        ) {
                            if (searchQuery != null && onSearchQueryChange != null) {
                                SearchInput(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    placeholder = searchPlaceholder ?: stringResource(R.string.search_title),
                                    triggerOnSubmitOnly = true,
                                    lockLeftNavigation = true,
                                    modifier = Modifier.width(280.dp)
                                )
                            }
                            ThemeToggleButton()
                            if (topBarActions != null) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    topBarActions()
                                }
                            }
                        }
                    }
                    // The focus group + restorer wraps ONLY the content, not the top-bar search.
                    // So when focus re-enters from the rail or the fallback sink, it restores the
                    // last-focused content item — never the search field (which caused the bounce).
                    Column(
                        modifier = Modifier
                            .focusRequester(contentPaneFocusRequester)
                            .focusRestorer()
                            .focusGroup()
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (header != null) {
                            header()
                            Spacer(modifier = Modifier.height(spacing.md))
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(contentPadding)
                        ) {
                            content()
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = 14.dp,
                        vertical = 10.dp
                    )
            ) {
                if (topBarVisible) {
                    TopNavigationBar(
                        currentRoute = currentRoute,
                        onNavigate = onNavigate,
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        searchPlaceholder = searchPlaceholder,
                        actions = topBarActions,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
                if (showScreenHeader) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppScreenHeader(
                            title = title,
                            subtitle = subtitle,
                            modifier = Modifier.weight(1f),
                            compact = true
                        )
                    }
                    if (header != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        header()
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                } else if (header != null) {
                    header()
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding)
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * Wraps a full-screen detail screen (movie/series) with the collapsed navigation rail so detail
 * pages stay consistent with the rest of the app. Mirrors the rail chrome from [AppScreenScaffold]
 * (focus sink + rail + content focus group) but without the screen header — the detail screen
 * manages its own hero/content. On non-side-nav layouts (phones) the content renders unchanged.
 */
@Composable
fun DetailScreenRailScaffold(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (!LocalUseSideNavigation.current) {
        content()
        return
    }
    var railExpanded by rememberSaveable { mutableStateOf(false) }
    val railWidth by animateDpAsState(
        targetValue = if (railExpanded) 240.dp else 72.dp,
        label = "detailRailWidth"
    )
    val contentPaneFocusRequester = remember { FocusRequester() }
    var fallbackFocusBounce by remember { mutableIntStateOf(0) }
    val sinkHasFocus = remember { booleanArrayOf(false) }
    LaunchedEffect(fallbackFocusBounce) {
        if (fallbackFocusBounce > 0) {
            contentPaneFocusRequester.requestFocusWithRetries(
                tag = "FocusDebug",
                target = "Detail content pane",
                stillWanted = { sinkHasFocus[0] }
            )
        }
    }
    Row(modifier = modifier.fillMaxSize()) {
        // Claims the default focus grant so it never lands on the rail hamburger (see AppScreenScaffold).
        Box(
            modifier = Modifier
                .size(1.dp)
                .onFocusChanged {
                    sinkHasFocus[0] = it.isFocused
                    if (it.isFocused) fallbackFocusBounce++
                }
                .focusTarget()
        )
        DestinationRail(
            currentRoute = currentRoute,
            onNavigate = onNavigate,
            isExpanded = railExpanded,
            onToggleExpanded = { railExpanded = !railExpanded },
            modifier = Modifier
                .fillMaxHeight()
                .width(railWidth)
        )
        Box(
            modifier = Modifier
                .focusRequester(contentPaneFocusRequester)
                .focusRestorer()
                .focusGroup()
                .weight(1f)
                .fillMaxSize()
        ) {
            content()
        }
    }
}

@Composable
fun AppScreenHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    compact: Boolean = false
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!eyebrow.isNullOrBlank()) {
            Text(
                text = eyebrow,
                style = MaterialTheme.typography.labelMedium,
                color = AppColors.Brand
            )
        }
        Text(
            text = title,
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.displaySmall,
            color = AppColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TopNavigationBar(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    searchPlaceholder: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val items = rememberDestinationItems()
    val scrollState = rememberScrollState()

    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    
    Surface(
        modifier = modifier
            .focusProperties {
                // Compose 1.8 onEnter returns Unit: redirect by requesting focus, not by returning a requester.
                onEnter = {
                    val activeItem = findActiveDestinationItem(items, currentRoute)
                    focusRequesters[activeItem?.route]?.requestFocus()
                }
            }
            .focusGroup(),
        shape = RoundedCornerShape(18.dp),
        colors = SurfaceDefaults.colors(containerColor = AppColors.Surface.copy(alpha = 0.9f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleSmall,
                color = AppColors.TextPrimary,
                modifier = Modifier.wrapContentWidth(Alignment.Start)
            )
            Spacer(modifier = Modifier.width(32.dp)) // Increased spacing to prevent overlap
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(scrollState)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items.forEach { item ->
                    val requester = focusRequesters.getOrPut(item.route) { FocusRequester() }
                    TopNavigationButton(
                        label = stringResource(item.labelRes),
                        icon = item.icon,
                        selected = currentRoute.startsWith(item.route),
                        focusRequester = requester,
                        onClick = {
                            if (!currentRoute.startsWith(item.route)) {
                                onNavigate(item.route)
                            }
                        }
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (searchQuery != null && onSearchQueryChange != null) {
                    SearchInput(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = searchPlaceholder ?: stringResource(R.string.search_title),
                        triggerOnSubmitOnly = true,
                        modifier = Modifier.width(200.dp)
                    )
                }
                ThemeToggleButton()
            }
            if (actions != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    actions()
                }
            }
        }
    }
}

@Composable
fun AppTopBarCloseAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.settings_close_app)
) {
    TvIconButton(
        onClick = onClick,
        modifier = modifier,
        colors = androidx.tv.material3.IconButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = AppColors.SurfaceEmphasis,
            contentColor = AppColors.TextSecondary,
            focusedContentColor = AppColors.TextPrimary
        ),
        border = androidx.tv.material3.IconButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = RoundedCornerShape(14.dp)
            )
        )
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun TopNavigationButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val sounds = rememberTvInteractionSounds()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FocusSpec.FocusedScale else 1f,
        animationSpec = AppMotion.FocusSpec,
        label = "topNavScale"
    )

    Surface(
        onClick = {
            sounds.playSelect()
            onClick()
        },
        modifier = modifier
            .focusRequester(focusRequester)
            .mouseClickable(
                focusRequester = focusRequester,
                onClick = {
                    sounds.playSelect()
                    onClick()
                }
            )
            .zIndex(if (isFocused) 1f else 0f) // Keep focused button on top
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged {
                if (it.isFocused && !isFocused) {
                    sounds.playNavigate()
                }
                isFocused = it.isFocused
            },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.BrandMuted else Color.Transparent,
            focusedContainerColor = AppColors.SurfaceEmphasis
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = RoundedCornerShape(14.dp)
            )
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) AppColors.Brand else AppColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) AppColors.TextPrimary else AppColors.TextSecondary
            )
        }
    }
}

@Composable
fun AppHeroHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        colors = SurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            AppColors.Canvas,
                            AppColors.SurfaceAccent,
                            AppColors.SurfaceEmphasis
                        )
                    )
                )
                .padding(32.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AppScreenHeader(
                    title = title,
                    subtitle = subtitle,
                    eyebrow = eyebrow
                )
                if (actions != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
                if (footer != null) {
                    footer()
                }
            }
        }
    }
}

@Composable
fun AppSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    actionContentColor: Color = AppColors.TextTertiary
) {
    val shapes = LocalAppShapes.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = if (onActionClick != null && !actionLabel.isNullOrBlank()) Modifier.weight(1f) else Modifier,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                modifier = Modifier.semantics { heading() }
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary
                )
            }
        }

        if (onActionClick != null && !actionLabel.isNullOrBlank()) {
            val actionFocusRequester = remember { FocusRequester() }
            Surface(
                onClick = onActionClick,
                modifier = Modifier
                    .focusRequester(actionFocusRequester)
                    .mouseClickable(
                        focusRequester = actionFocusRequester,
                        onClick = onActionClick
                    ),
                shape = ClickableSurfaceDefaults.shape(shapes.pill),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = AppColors.Brand.copy(alpha = 0.12f),
                    focusedContainerColor = AppColors.Brand.copy(alpha = 0.22f),
                    contentColor = actionContentColor
                )
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = AppColors.SurfaceEmphasis,
    contentColor: Color = AppColors.TextPrimary,
    cornerRadius: Dp = 999.dp,
    horizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 4.dp
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor
        )
    }
}

@Composable
fun AppMessageState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    shape: RoundedCornerShape? = null,
    containerBrush: Brush? = null,
    borderColor: Color? = null,
    titleStyle: TextStyle = MaterialTheme.typography.titleLarge,
    subtitleStyle: TextStyle = MaterialTheme.typography.bodySmall,
    titleColor: Color = AppColors.TextPrimary,
    subtitleColor: Color = AppColors.TextSecondary,
    titleTextAlign: TextAlign = TextAlign.Start,
    subtitleTextAlign: TextAlign = TextAlign.Start
) {
    val resolvedShape = shape ?: LocalAppShapes.current.large
    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = resolvedShape,
        border = Border(
            border = BorderStroke(
                width = if (borderColor != null) 1.dp else 0.dp,
                color = borderColor ?: Color.Transparent
            ),
            shape = resolvedShape
        ),
        colors = SurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated)
    ) {
        Column(
            modifier = Modifier
                .then(if (containerBrush != null) Modifier.background(containerBrush) else Modifier)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = titleStyle,
                color = titleColor,
                textAlign = titleTextAlign,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = subtitle,
                style = subtitleStyle,
                color = subtitleColor,
                textAlign = subtitleTextAlign,
                modifier = Modifier.fillMaxWidth()
            )
            if (action != null) {
                Spacer(modifier = Modifier.height(8.dp))
                action()
            }
        }
    }
}

@Composable
fun LoadMoreCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shapes = LocalAppShapes.current
    val focusRequester = remember { FocusRequester() }
    Surface(
        onClick = onClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .mouseClickable(
                focusRequester = focusRequester,
                onClick = onClick
            ),
        shape = ClickableSurfaceDefaults.shape(shapes.medium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.SurfaceElevated,
            focusedContainerColor = AppColors.SurfaceEmphasis
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = shapes.medium
            )
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = label,
                tint = AppColors.Brand,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary
            )
        }
    }
}

@Composable
fun ContentMetadataStrip(
    values: List<String>,
    modifier: Modifier = Modifier
) {
    val filteredValues = values.filter { it.isNotBlank() }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        filteredValues.forEachIndexed { index, value ->
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = AppColors.TextSecondary
            )
            if (index < filteredValues.lastIndex) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppColors.TextTertiary)
                )
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun DestinationRail(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val items = rememberDestinationItems()
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val focusManager = LocalFocusManager.current

    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        AppColors.SurfaceElevated,
                        AppColors.Surface
                    )
                )
            )
            .padding(start = 0.dp, top = spacing.safeTop, bottom = spacing.safeBottom)
            .focusProperties {
                // Enter on the screen you are on, not whichever icon happens to be nearest.
                // Compose 1.8 onEnter returns Unit: redirect by requesting focus, not by returning a requester.
                onEnter = {
                    val activeItem = findActiveDestinationItem(items, currentRoute)
                    focusRequesters[activeItem?.route]?.requestFocus()
                }
                // Nothing lies left of the rail. Without this, LEFT reached the invisible fallback focus sink,
                // which bounced focus back into the content onto a card in another row.
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Left) cancelFocusChange()
                }
            }
            .focusGroup()
    ) {
        val scrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TvClickableSurface(
                onClick = onToggleExpanded,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        if (it.isFocused) android.util.Log.d("FocusDebug", "HAMBURGER gained focus")
                    },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    focusedContainerColor = AppColors.SurfaceEmphasis
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(
                        border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                        shape = RoundedCornerShape(12.dp)
                    )
                ),
                cornerRadius = 12.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Spacer(modifier = Modifier.width(if (isExpanded) 12.dp else 8.dp))
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = if (isExpanded) "Collapse sidebar" else "Expand sidebar",
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                    if (isExpanded) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleMedium,
                                color = AppColors.TextPrimary
                            )
                            Text(
                                text = stringResource(R.string.label_tv),
                                style = MaterialTheme.typography.labelSmall,
                                color = AppColors.TextTertiary
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            items.forEach { item ->
                val requester = focusRequesters.getOrPut(item.route) { FocusRequester() }
                RailButton(
                    label = stringResource(item.labelRes),
                    icon = item.icon,
                    selected = currentRoute.startsWith(item.route),
                    isExpanded = isExpanded,
                    modifier = Modifier.focusRequester(requester),
                    onClick = {
                        if (currentRoute.startsWith(item.route)) {
                            // Already here: nothing will recompose, so move into the content now.
                            focusManager.moveFocus(FocusDirection.Right)
                        } else {
                            // Navigating: the destination has not composed yet, so moving right in
                            // this frame targeted the outgoing tree, failed, and left focus on the
                            // rail. The new screen's own initial-focus effect takes it from here.
                            onNavigate(item.route)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun RailButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    isExpanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val tooltipGapPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FocusSpec.FocusedScale else 1f,
        animationSpec = AppMotion.FocusSpec,
        label = "railButtonScale"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .hoverable(interactionSource)
            .mouseClickable(
                focusRequester = focusRequester,
                onClick = onClick
            )
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.BrandMuted else Color.Transparent,
            focusedContainerColor = AppColors.SurfaceEmphasis
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = RoundedCornerShape(12.dp)
            )
        ),
        cornerRadius = 12.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (selected) AppColors.Brand else Color.Transparent)
            )
            Spacer(modifier = Modifier.width(if (isExpanded) 12.dp else 8.dp))
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) AppColors.Brand else AppColors.TextSecondary,
                modifier = Modifier.size(24.dp)
            )
            if (isExpanded) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) AppColors.TextPrimary else AppColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
        if (!isExpanded && (isFocused || isHovered)) {
            Popup(popupPositionProvider = remember(tooltipGapPx) { RailTooltipPosition(tooltipGapPx) }) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    colors = SurfaceDefaults.colors(containerColor = AppColors.SurfaceEmphasis)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = AppColors.TextPrimary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/** Places the collapsed-rail tooltip just to the right of the rail button, vertically centred. */
private class RailTooltipPosition(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset = IntOffset(
        x = anchorBounds.right + gapPx,
        y = anchorBounds.top + (anchorBounds.height - popupContentSize.height) / 2
    )
}

private data class DestinationItem(
    val route: String,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector
)

private fun findActiveDestinationItem(
    items: List<DestinationItem>,
    currentRoute: String
): DestinationItem? =
    items
        .filter { currentRoute.startsWith(it.route) }
        .maxByOrNull { it.route.length }
        ?: items.firstOrNull { it.route == currentRoute }

private fun buildDestinationItems(): List<DestinationItem> =
    AppTopLevelDestination.defaultOrder.map { it.toDestinationItem() }

@Composable
private fun rememberDestinationItems(): List<DestinationItem> {
    val context = LocalContext.current
    val mainActivity = remember(context) { context.findMainActivity() }
    val configuredDestinations = mainActivity?.preferencesRepository?.appTopLevelDestinations
        ?.collectAsStateWithLifecycle(initialValue = AppTopLevelDestination.defaultOrder)
        ?.value
        ?: AppTopLevelDestination.defaultOrder
    return remember(configuredDestinations) {
        configuredDestinations
            .filter { it != AppTopLevelDestination.PLUGINS }
            .map { it.toDestinationItem() }
    }
}

private fun AppTopLevelDestination.toDestinationItem(): DestinationItem = when (this) {
    AppTopLevelDestination.HOME -> DestinationItem(Routes.HOME, R.string.nav_home, Icons.Default.Home)
    AppTopLevelDestination.LIVE_TV -> DestinationItem(Routes.LIVE_TV, R.string.nav_live_tv, Icons.Default.Tv)
    AppTopLevelDestination.MOVIES -> DestinationItem(Routes.MOVIES, R.string.nav_movies, Icons.Default.Movie)
    AppTopLevelDestination.SERIES -> DestinationItem(Routes.SERIES, R.string.nav_series, Icons.Default.Dvr)
    AppTopLevelDestination.DOWNLOADS -> DestinationItem(Routes.DOWNLOADS, R.string.nav_downloads, Icons.Default.Download)
    AppTopLevelDestination.GUIDE -> DestinationItem(Routes.EPG, R.string.nav_epg, Icons.Default.Info)
    AppTopLevelDestination.SEARCH -> DestinationItem(Routes.SEARCH, R.string.search_title, Icons.Default.Search)
    AppTopLevelDestination.PLUGINS -> DestinationItem(Routes.PLUGINS, R.string.nav_plugins, PluginBlocksIcon)
    AppTopLevelDestination.SETTINGS -> DestinationItem(Routes.SETTINGS, R.string.nav_settings, Icons.Default.Settings)
}

private fun Context.findMainActivity(): MainActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is MainActivity) return current
        current = current.baseContext
    }
    return null
}

private val PluginBlocksIcon: ImageVector
    get() {
        if (_pluginBlocksIcon != null) return _pluginBlocksIcon!!
        _pluginBlocksIcon = ImageVector.Builder(
            name = "PluginBlocks",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 4f)
                horizontalLineTo(10f)
                verticalLineTo(11f)
                horizontalLineTo(3f)
                close()
                moveTo(14f, 4f)
                horizontalLineTo(21f)
                verticalLineTo(11f)
                horizontalLineTo(14f)
                close()
                moveTo(8.5f, 13f)
                horizontalLineTo(15.5f)
                verticalLineTo(20f)
                horizontalLineTo(8.5f)
                close()
            }
        }.build()
        return _pluginBlocksIcon!!
    }

private var _pluginBlocksIcon: ImageVector? = null

fun Modifier.verticalScrollbar(
    state: ScrollState,
    width: Dp = 6.dp,
    color: Color = Color.White.copy(alpha = 0.7f)
): Modifier = drawWithContent {
    drawContent()
    val viewPortHeight = size.height
    val maxValue = state.maxValue.coerceAtLeast(1)
    val totalContentHeight = maxValue + viewPortHeight
    val scrollbarHeight = (viewPortHeight / totalContentHeight) * viewPortHeight
    val scrollbarTop = (state.value.toFloat() / totalContentHeight) * viewPortHeight
    
    // Draw track
    drawRoundRect(
        color = Color.White.copy(alpha = 0.1f),
        topLeft = Offset(size.width - width.toPx() - 4.dp.toPx(), 0f),
        size = Size(width.toPx(), viewPortHeight),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(width.toPx() / 2)
    )
    
    // Draw thumb
    drawRoundRect(
        color = color,
        topLeft = Offset(size.width - width.toPx() - 4.dp.toPx(), scrollbarTop),
        size = Size(width.toPx(), scrollbarHeight),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(width.toPx() / 2)
    )
}
