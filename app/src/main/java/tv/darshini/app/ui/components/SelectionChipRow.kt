package tv.darshini.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import tv.darshini.app.ui.theme.FocusBorder
import tv.darshini.app.ui.theme.OnSurface
import tv.darshini.app.ui.theme.OnSurfaceDim
import tv.darshini.app.ui.theme.Primary
import tv.darshini.app.ui.theme.SurfaceElevated
import tv.darshini.app.ui.theme.SurfaceHighlight
import tv.darshini.app.ui.interaction.mouseClickable
import tv.darshini.app.ui.interaction.rememberTvInteractionSounds
import tv.darshini.app.ui.interaction.TvClickableSurface

data class SelectionChip(
    val key: String,
    val label: String,
    val supportingText: String? = null
)

data class ChipRowItem(
    val key: String,
    val label: String,
    val supportingText: String? = null,
    val onClick: () -> Unit
)

@Composable
fun ChipRowSection(
    chips: List<ChipRowItem>,
    selectedKey: String?,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    headerHorizontalPadding: Int = 24,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    chipHorizontalPadding: Int = 16,
    supportingTextStyle: TextStyle = MaterialTheme.typography.bodySmall,
    supportingTextMaxLines: Int = Int.MAX_VALUE,
    focusedContainerBoostWhenSelected: Boolean = false,
    firstItemFocusRequester: FocusRequester? = null,
    /** Chip that receives [firstItemFocusRequester] (e.g. the one last pressed); the first chip when null. */
    focusAnchorKey: String? = null,
) {
    if (chips.isEmpty()) return
    val anchorKey = focusAnchorKey?.takeIf { key -> chips.any { it.key == key } } ?: chips.first().key
    val sounds = rememberTvInteractionSounds()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = OnSurfaceDim,
                modifier = Modifier.padding(horizontal = headerHorizontalPadding.dp)
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OnSurfaceDim,
                modifier = Modifier.padding(horizontal = headerHorizontalPadding.dp, vertical = 2.dp)
            )
        }
        LazyRow(
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(
                items = chips,
                key = { it.key },
                contentType = { "selection_chip" }
            ) { chip ->
                val isSelected = chip.key == selectedKey
                var wasFocused by remember(chip.key) { mutableStateOf(false) }
                val focusRequester = remember(chip.key) { FocusRequester() }
                val isFirst = chip.key == anchorKey
                TvClickableSurface(
                    onClick = {
                        sounds.playSelect()
                        chip.onClick()
                    },
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .then(if (isFirst && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                        .mouseClickable(
                            focusRequester = focusRequester,
                            onClick = {
                                sounds.playSelect()
                                chip.onClick()
                            }
                        )
                        .onFocusChanged {
                            if (it.isFocused && !wasFocused) {
                                sounds.playNavigate()
                            }
                            wasFocused = it.isFocused
                        },
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSelected) Primary.copy(alpha = 0.18f) else SurfaceElevated,
                        focusedContainerColor = if (isSelected && focusedContainerBoostWhenSelected) Primary.copy(alpha = 0.28f) else SurfaceHighlight,
                        contentColor = if (isSelected) Primary else OnSurface,
                        focusedContentColor = OnSurface
                    ),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    border = ClickableSurfaceDefaults.border(
                        focusedBorder = Border(
                            border = BorderStroke(2.dp, FocusBorder),
                            shape = RoundedCornerShape(999.dp)
                        )
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    cornerRadius = 24.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = chipHorizontalPadding.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = chip.label,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        chip.supportingText?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = it,
                                style = supportingTextStyle,
                                color = OnSurfaceDim,
                                maxLines = supportingTextMaxLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SelectionChipRow(
    title: String,
    chips: List<SelectionChip>,
    selectedKey: String?,
    onChipSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp)
) {
    ChipRowSection(
        title = title,
        subtitle = subtitle,
        chips = chips.map { chip ->
            ChipRowItem(
                key = chip.key,
                label = chip.label,
                supportingText = chip.supportingText,
                onClick = { onChipSelected(chip.key) }
            )
        },
        selectedKey = selectedKey,
        modifier = modifier,
        contentPadding = contentPadding
    )
}
