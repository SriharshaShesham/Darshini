package tv.darshini.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.darshini.app.R
import tv.darshini.app.ui.components.shell.AppSectionHeader
import tv.darshini.app.ui.theme.FocusBorder
import tv.darshini.app.ui.theme.OnSurface
import tv.darshini.app.ui.theme.Primary
import tv.darshini.app.ui.theme.SurfaceElevated
import tv.darshini.app.ui.theme.SurfaceHighlight
import tv.darshini.app.ui.interaction.mouseClickable
import tv.darshini.app.ui.interaction.TvClickableSurface

// ── Netflix-style horizontal category row ─────────────────────────

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun <T : Any> CategoryRow(
    title: String,
    items: List<T>,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
    onSync: (() -> Unit)? = null,
    keySelector: ((T) -> Any)? = null,
    contentTypeSelector: ((T) -> Any?)? = null,
    itemContent: @Composable (T) -> Unit
) {
    val resolvedContentTypeSelector: (T) -> Any? = contentTypeSelector ?: { null }

    Column(
        modifier = modifier
            .fillMaxWidth()
    ) {
        // "See all" and "Sync" sit right after the title. UP from any card in the shelf goes to them; moving DOWN
        // from the shelf above skips them and lands on the cards.
        val hasActions = items.isNotEmpty() && (onSeeAll != null || onSync != null)
        val actionsFocus = remember { ShelfHeaderActionsFocus() }
        ShelfHeader(
            title = title,
            onSeeAll = onSeeAll.takeIf { items.isNotEmpty() },
            onSync = onSync.takeIf { items.isNotEmpty() },
            focus = actionsFocus,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 2.dp)
        )

        // Persist horizontal scroll per row (keyed by title) so returning from a detail
        // screen re-composes the opened tile and its FocusRequester can re-attach.
        val rowState = rememberSaveable(title, saver = LazyListState.Saver) { LazyListState() }
        val focusMemory = LocalShelfFocusMemory.current
        if (focusMemory != null && focusMemory.restorePending && focusMemory.row == title) {
            // Back from a detail page: make sure the card the person opened is composed so it can take focus.
            LaunchedEffect(title, items.size) {
                val target = items.indices.firstOrNull { shelfItemKey(keySelector, items[it], it) == focusMemory.item }
                if (target != null && rowState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                    rowState.scrollToItem(target)
                }
            }
        }
        LazyRow(
            state = rowState,
            modifier = Modifier
                .endOfShelfStop()
                .shelfHeaderActionsRow(actionsFocus.takeIf { hasActions })
                .focusRequester(actionsFocus.row)
                .focusRestorer(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(
                items = items,
                key = keySelector?.let { selector -> { _, item -> selector(item) } },  // null = index-based keys
                contentType = { _, item -> resolvedContentTypeSelector(item) }
            ) { index, item ->
                Box(
                    modifier = Modifier
                        .shelfFocusMemory(row = title, item = shelfItemKey(keySelector, item, index))
                        .shelfHeaderActionsEntry(actionsFocus.takeIf { hasActions })
                ) {
                    itemContent(item)
                }
            }
        }
    }
}


/**
 * Focus wiring for a shelf's header actions ("See all", "Sync"): they are focusable only while focus is in the
 * shelf's cards or on the actions themselves, so DOWN from the shelf above skips them. UP from any card goes to
 * them, and DOWN from them returns to the card last focused in the shelf.
 */
@Stable
class ShelfHeaderActionsFocus {
    val firstAction = FocusRequester()
    val secondAction = FocusRequester()
    val row = FocusRequester()
    var rowFocused by mutableStateOf(false)
    var actionsFocused by mutableStateOf(false)
    val reachable: Boolean get() = rowFocused || actionsFocused
}

/** Put on the shelf's LazyRow, before its focusRequester; [focus] null leaves it unchanged. */
fun Modifier.shelfHeaderActionsRow(focus: ShelfHeaderActionsFocus?): Modifier =
    if (focus == null) this else this.onFocusChanged { focus.rowFocused = it.hasFocus }

/** Put on each card in the shelf so UP goes to the header actions; [focus] null leaves the card unchanged. */
fun Modifier.shelfHeaderActionsEntry(focus: ShelfHeaderActionsFocus?): Modifier =
    if (focus == null) this else this.focusProperties { up = focus.firstAction }

/** A shelf title followed by its "See all" / "Sync" pills. */
@Composable
fun ShelfHeader(
    title: String,
    onSeeAll: (() -> Unit)?,
    onSync: (() -> Unit)?,
    focus: ShelfHeaderActionsFocus,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppSectionHeader(title = title, modifier = Modifier.weight(1f, fill = false))
        val actions = listOfNotNull(
            onSeeAll?.let { stringResource(R.string.category_see_all) to it },
            onSync?.let { stringResource(R.string.category_sync) to it }
        )
        if (actions.isNotEmpty()) {
            Row(
                modifier = Modifier.onFocusChanged { focus.actionsFocused = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                actions.forEachIndexed { index, (label, onClick) ->
                    ShelfHeaderActionPill(
                        label = label,
                        onClick = onClick,
                        focusRequester = if (index == 0) focus.firstAction else focus.secondAction,
                        focus = focus,
                        isLast = index == actions.lastIndex
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfHeaderActionPill(
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
    focus: ShelfHeaderActionsFocus,
    isLast: Boolean
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusProperties {
                canFocus = focus.reachable
                down = focus.row
                if (isLast) right = FocusRequester.Cancel
            }
            .mouseClickable(focusRequester = focusRequester, onClick = onClick),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SurfaceElevated,
            focusedContainerColor = SurfaceHighlight,
            contentColor = Primary,
            focusedContentColor = OnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, FocusBorder),
                shape = RoundedCornerShape(999.dp)
            )
        ),
        cornerRadius = 999.dp
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

private fun <T : Any> shelfItemKey(keySelector: ((T) -> Any)?, item: T, index: Int): String =
    keySelector?.invoke(item)?.toString() ?: "#$index"
