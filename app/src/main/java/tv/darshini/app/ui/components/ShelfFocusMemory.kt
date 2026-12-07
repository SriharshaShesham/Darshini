package tv.darshini.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import tv.darshini.app.ui.design.requestFocusWithRetries

private const val RESTORE_WINDOW_MS = 2_000L

/**
 * Remembers which card of a shelf screen had focus, so Back from a detail page returns to that card
 * instead of the first card on the screen. A screen provides one through [LocalShelfFocusMemory];
 * shelves record into it and, when the screen is composed again, the remembered card takes focus back.
 *
 * Saved with the screen's back-stack entry, so it survives the trip to the detail page and back.
 */
class ShelfFocusMemory(section: String?, row: String?, item: String?) {
    /** The screen-level section (e.g. a Home shelf id), used to scroll the screen back to it. */
    var section by mutableStateOf(section)
    var row by mutableStateOf(row)
    var item by mutableStateOf(item)

    /** True from (re)composition of the screen until the remembered card has focus again. */
    var restorePending by mutableStateOf(false)

    fun record(row: String, item: String) {
        this.row = row
        this.item = item
    }

    fun isTarget(row: String, item: String) = restorePending && this.row == row && this.item == item

    companion object {
        val Saver = listSaver<ShelfFocusMemory, String?>(
            save = { listOf(it.section, it.row, it.item) },
            restore = { ShelfFocusMemory(it[0], it[1], it[2]) }
        )
    }
}

val LocalShelfFocusMemory = staticCompositionLocalOf<ShelfFocusMemory?> { null }

/** A memory that asks for focus to be restored each time the screen is composed again (e.g. after Back). */
@Composable
fun rememberShelfFocusMemory(): ShelfFocusMemory {
    val memory = rememberSaveable(saver = ShelfFocusMemory.Saver) { ShelfFocusMemory(null, null, null) }
    remember(memory) { memory.restorePending = memory.item != null; Unit }
    // If the card is gone (list changed) give up, so it cannot steal focus later while the person browses.
    LaunchedEffect(memory) {
        delay(RESTORE_WINDOW_MS)
        memory.restorePending = false
    }
    return memory
}

/**
 * Applied to each card of a shelf: records focus into the screen's memory and, if this is the card
 * the person left from, takes focus back once it is laid out.
 */
@Composable
fun Modifier.shelfFocusMemory(row: String, item: String): Modifier {
    val memory = LocalShelfFocusMemory.current ?: return this
    val requester = remember { FocusRequester() }
    if (memory.isTarget(row, item)) {
        LaunchedEffect(row, item) {
            requester.requestFocusWithRetries(target = "Shelf restore $row/$item")
            memory.restorePending = false
        }
    }
    return this
        .focusRequester(requester)
        .onFocusChanged { if (it.hasFocus) memory.record(row, item) }
}

/**
 * Wrap a shelf's row in this: RIGHT on its last card stops there instead of jumping to whatever is
 * up-right of it (the top-bar star). LEFT is still free, so the first card leads to the side rail.
 * Kept outside the row's own focusRestorer so that restorer still records the focused card on exit.
 */
fun Modifier.endOfShelfStop(): Modifier = this
    .focusProperties {
        onExit = {
            if (requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
        }
    }
    .focusGroup()
