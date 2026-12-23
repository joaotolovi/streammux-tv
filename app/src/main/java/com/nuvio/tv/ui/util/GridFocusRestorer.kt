package com.nuvio.tv.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer

// The lambda overload of focusRestorer evaluates its fallback during composition.
// Read the saved poster only on entry, after trying Compose's saved child first.
@Composable
internal fun Modifier.restoreGridFocus(fallback: () -> FocusRequester?): Modifier {
    val grid = remember { FocusRequester() }
    return focusRequester(grid).focusProperties {
        onExit = { grid.saveFocusedChild() }
        onEnter = {
            if (!grid.restoreFocusedChild()) fallback()?.requestFocus()
        }
    }
}

// Coming back from the menu, a list of rows must return to the row that was left: what Compose saved of a lazy list may be
// gone by then, and it settles for the first row it has, even one scrolled out of sight.
@Composable
internal fun Modifier.restoreListFocus(left: () -> FocusRequester?): Modifier {
    val list = remember { FocusRequester() }
    return focusRequester(list).focusProperties {
        onExit = { list.saveFocusedChild() }
        onEnter = {
            if (left()?.let { row -> runCatching { row.requestFocus() }.getOrDefault(false) } != true) list.restoreFocusedChild()
        }
    }
}

// A fallback that looks at the visible cards would rebuild its row whenever the row is measured, which measures it
// again: sixty times a second with nobody touching the remote. Derived, it only counts when the card itself changes.
@Composable
internal fun Modifier.restoreRowFocus(fallback: () -> FocusRequester): Modifier {
    val latest by rememberUpdatedState(fallback)
    val target by remember { derivedStateOf { latest() } }
    return focusRestorer(target)
}
