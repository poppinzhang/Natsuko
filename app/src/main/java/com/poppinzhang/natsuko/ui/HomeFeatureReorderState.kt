package com.poppinzhang.natsuko.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureOrder

/** Drag coordinates stay in the grid viewport, including while the content scrolls underneath. */
internal class HomeFeatureReorderState(
    private val gridState: LazyGridState,
    initialOrder: List<Feature>,
    private val save: (List<Feature>) -> Unit,
    private val onReordered: () -> Unit,
) {
    var order by mutableStateOf(initialOrder)
        private set
    var draggedFeature by mutableStateOf<Feature?>(null)
        private set
    private var originalOrder = initialOrder
    private var pointer = Offset.Zero
    private var grabOffset = Offset.Zero
    private var draggedSize = IntSize.Zero
    private var draggedOrigin by mutableStateOf<Offset?>(null)
    private var groupByKey = emptyMap<String, Feature>()
    private var awaitingLayout = false

    fun updateSavedOrder(saved: List<Feature>) {
        if (saved != originalOrder) {
            draggedFeature = null
            order = saved
            originalOrder = saved
        }
    }

    fun start(position: Offset, leftContentPaddingPx: Float): Boolean {
        pointer = position - Offset(leftContentPaddingPx, gridState.layoutInfo.beforeContentPadding.toFloat())
        val item = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.contains(pointer) } ?: return false
        val feature = order.firstOrNull { it.name == item.key } ?: return false
        groupByKey = order.filter { it.category == feature.category }.associateBy(Feature::name)
        if (groupByKey.size < 2) return false
        originalOrder = order
        awaitingLayout = false
        val origin = Offset(item.offset.x.toFloat(), item.offset.y.toFloat())
        grabOffset = pointer - origin
        draggedOrigin = origin
        draggedSize = item.size
        draggedFeature = feature
        return true
    }

    fun dragBy(delta: Offset) {
        if (draggedFeature == null) return
        pointer += delta
        moveIfNeeded()
    }

    fun translationFor(feature: Feature): Offset {
        if (draggedFeature != feature) return Offset.Zero
        val origin = draggedOrigin ?: return Offset.Zero
        val item = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == feature.name } ?: return Offset.Zero
        return Offset(origin.x - item.offset.x, origin.y - item.offset.y)
    }

    private fun visibleGroupItems() = gridState.layoutInfo.visibleItemsInfo.filter { it.key in groupByKey }

    private fun groupBounds(items: List<LazyGridItemInfo>): Rect {
        // A group can extend beyond the viewport. Its true edges become known when its end rows appear.
        val first = order.first { it.name in groupByKey }
        val last = order.last { it.name in groupByKey }
        // Use row geometry even when the previous order is still laid out.
        return Rect(
            left = items.minOf { it.offset.x }.toFloat(),
            top = if (items.any { it.key == first.name }) items.minOf { it.offset.y }.toFloat() else Float.NEGATIVE_INFINITY,
            right = items.maxOf { it.offset.x + it.size.width }.toFloat(),
            bottom = if (items.any { it.key == last.name }) {
                items.maxOf { it.offset.y + it.size.height }.toFloat()
            } else Float.POSITIVE_INFINITY,
        )
    }

    suspend fun scrollAndMove(edgeSize: Float, maxDistance: Float) {
        if (draggedFeature == null) return
        val items = visibleGroupItems()
        if (items.isEmpty()) {
            cancel()
            return
        }
        val bounds = groupBounds(items)
        val layout = gridState.layoutInfo
        val top = layout.viewportStartOffset
        val bottom = layout.viewportEndOffset
        if (bounds.contains(pointer)) {
            val distance = when {
                pointer.y < top + edgeSize -> -((top + edgeSize - pointer.y) / edgeSize).coerceAtMost(1f) * maxDistance
                pointer.y > bottom - edgeSize -> ((pointer.y - bottom + edgeSize) / edgeSize).coerceAtMost(1f) * maxDistance
                else -> 0f
            }.coerceIn((bounds.top - top).coerceAtMost(0f), (bounds.bottom - bottom).coerceAtLeast(0f))
            if (distance != 0f) gridState.scrollBy(distance)
        }
        moveIfNeeded()
    }

    private fun moveIfNeeded() {
        val feature = draggedFeature ?: return
        val items = visibleGroupItems()
        val bounds = if (items.isEmpty()) null else groupBounds(items)
        if (bounds == null || !bounds.contains(pointer)) {
            // Leaving the group withdraws the preview. The same gesture can still re-enter it.
            draggedOrigin = null
            if (order != originalOrder) updateOrder(originalOrder, waitForLayout = true)
            return
        }
        val origin = pointer - grabOffset
        draggedOrigin = Offset(
            origin.x.coerceIn(bounds.left, (bounds.right - draggedSize.width).coerceAtLeast(bounds.left)),
            origin.y.coerceIn(bounds.top, (bounds.bottom - draggedSize.height).coerceAtLeast(bounds.top)),
        )

        if (awaitingLayout) {
            val visible = items.sortedBy { it.index }.map { it.key }
            if (order.filter { it.name in visible }.map(Feature::name) != visible) return
            awaitingLayout = false
        }
        val targetItem = items.firstOrNull { it.contains(pointer) } ?: return
        val target = groupByKey[targetItem.key] ?: return
        if (target != feature) {
            updateOrder(FeatureOrder.move(order, feature, target), waitForLayout = true)
            onReordered()
        }
    }

    private fun updateOrder(updated: List<Feature>, waitForLayout: Boolean) {
        // Keep the viewport still if the first visible card changes position.
        gridState.requestScrollToItem(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
        awaitingLayout = waitForLayout
        order = updated
    }

    fun finish() {
        if (draggedFeature == null) return
        draggedFeature = null
        if (order != originalOrder) save(order)
        originalOrder = order
    }

    fun cancel() {
        if (draggedFeature == null) return
        draggedFeature = null
        order = originalOrder
    }

    fun moveBy(feature: Feature, delta: Int): Boolean {
        if (draggedFeature != null) return false
        val index = order.indexOf(feature)
        if (index < 0) return false
        val target = order.getOrNull(index + delta) ?: return false
        if (feature == target || feature.category != target.category) return false
        updateOrder(FeatureOrder.move(order, feature, target), waitForLayout = false)
        save(order)
        originalOrder = order
        return true
    }
}

private fun LazyGridItemInfo.contains(position: Offset): Boolean =
    position.x >= offset.x && position.x < offset.x + size.width &&
        position.y >= offset.y && position.y < offset.y + size.height
