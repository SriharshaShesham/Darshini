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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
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
        // Only the cards are focusable in a shelf. "See all" and "Sync" used to sit as small buttons between
        // the title and the cards, so UP/DOWN landed on them or on cards depending on which was nearer;
        // they are now tiles at the end of the row, so vertical moves always go card row to card row.
        AppSectionHeader(
            title = title,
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
            modifier = Modifier.endOfShelfStop().focusRestorer(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(
                items = items,
                key = keySelector?.let { selector -> { _, item -> selector(item) } },  // null = index-based keys
                contentType = { _, item -> resolvedContentTypeSelector(item) }
            ) { index, item ->
                Box(modifier = Modifier.shelfFocusMemory(row = title, item = shelfItemKey(keySelector, item, index))) {
                    itemContent(item)
                }
            }
            if (onSeeAll != null && items.isNotEmpty()) {
                item(key = "__category_row_see_all__", contentType = "category_row_action") {
                    CategoryRowActionTile(label = stringResource(R.string.category_see_all), onClick = onSeeAll)
                }
            }
            if (onSync != null && items.isNotEmpty()) {
                item(key = "__category_row_sync__", contentType = "category_row_action") {
                    CategoryRowActionTile(label = stringResource(R.string.category_sync), onClick = onSync)
                }
            }
        }
    }
}


/** A trailing "See all"-style tile, so a shelf's actions sit in the row instead of between rows. */
@Composable
fun CategoryRowActionTile(label: String, onClick: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .width(132.dp)
            .height(96.dp)
            .focusRequester(focusRequester)
            .mouseClickable(focusRequester = focusRequester, onClick = onClick),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SurfaceElevated,
            focusedContainerColor = SurfaceHighlight,
            contentColor = Primary,
            focusedContentColor = OnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, FocusBorder),
                shape = RoundedCornerShape(18.dp)
            )
        ),
        cornerRadius = 18.dp
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = label, style = MaterialTheme.typography.titleSmall)
        }
    }
}

private fun <T : Any> shelfItemKey(keySelector: ((T) -> Any)?, item: T, index: Int): String =
    keySelector?.invoke(item)?.toString() ?: "#$index"
