package stream.streammux.tv.look

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.nuvio.tv.domain.model.CatalogRow
import kotlinx.coroutines.flow.distinctUntilChanged

/** More than a screenful: the next titles are there before the last ones come into sight. */
internal const val CARDS_AHEAD = 12

/** The titles that hold the place of a row that did not come yet. */
internal val CatalogRow.isPlaceholder get() = items.firstOrNull()?.id?.startsWith("__placeholder_") == true

/** Whether there is anything after the titles of this row. */
internal val CatalogRow.goesOn get() = hasMore && items.isNotEmpty() && !isPlaceholder

/** Whether the next titles are wanted, with the card at [lastInSight] at the right edge of the screen. */
internal fun CatalogRow.wantsMore(lastInSight: Int) = goesOn && lastInSight >= items.size - 1 - CARDS_AHEAD

/** Asks for the next titles of a row as its end comes near; after a failure, again with the next step of the remote. */
@Composable
internal fun EndlessRow(state: LazyListState, row: CatalogRow, onLoadMore: () -> Unit) {
    val now by rememberUpdatedState(row)
    val more by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state) {
        // The offset tells a page that brought nothing new from no page at all.
        snapshotFlow { Triple(state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1, now.items.size, now.nextSkip) }
            .distinctUntilChanged()
            .collect { (last) -> if (last >= 0 && now.wantsMore(last)) more() }
    }
}
