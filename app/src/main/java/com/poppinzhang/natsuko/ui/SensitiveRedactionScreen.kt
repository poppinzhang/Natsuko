package com.poppinzhang.natsuko.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.RedactionCategory
import com.poppinzhang.natsuko.processing.RedactionStyleRegistry
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer
import com.poppinzhang.natsuko.processing.SolidRedactionStyle

private class AddedMask(val rect: IntRect?, val existingIndices: Set<Int>, val expectedRegionCount: Int)
private class RemovedMask(val region: Rect, val expectedMasks: List<IndexedValue<IntRect>>, val expectedRegionCount: Int)

/**
 * Review step of sensitive-information redaction, shown inside the caller's Scaffold content.
 *
 * [regions] are the masks to paint, in pixels of the oriented [bitmap]; the parts inside the image
 * use the same style as the export. Tapping a mask selects it for removal and
 * dragging over the image adds one. Saving needs at least one mask that covers a pixel, so an
 * image with no suggestions has to be checked by hand first.
 *
 * Window insets are left to the caller; pass the Scaffold's content padding through [modifier] or
 * an enclosing layout.
 */
@Composable
internal fun SensitiveRedactionScreen(
    bitmap: Bitmap,
    regions: List<Rect>,
    onAdd: (Rect) -> Unit,
    onRemove: (Int) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
    style: RedactionStyleRenderer = RedactionStyleRegistry.defaultStyle,
    onStyleChange: (RedactionStyleRenderer) -> Unit = {},
    animationsEnabled: () -> Boolean = ValueAnimator::areAnimatorsEnabled,
) {
    val masks = remember(regions, bitmap.width, bitmap.height) {
        RedactionGeometry.validMasks(regions.map { it.toIntRect() }, bitmap.width, bitmap.height)
    }
    val motionController = remember(bitmap) { RedactionMotionController<RedactionStyleRenderer>() }
    val motionTick = remember(bitmap) { mutableLongStateOf(0L) }
    val durationScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    fun motionEnabled() = animationsEnabled() && (durationScale?.scaleFactor ?: 1f) > 0f

    // Bind accepted adds/removes before the canvas draws the new list, including its very first frame.
    val previousRevision = motionController.membershipRevision
    motionController.syncWithMasks(masks, motionEnabled())
    if (motionController.membershipRevision != previousRevision) motionTick.longValue++

    var selection by remember(bitmap) { mutableStateOf<IndexedValue<IntRect>?>(null) }
    var justAdded by remember(bitmap) { mutableStateOf<AddedMask?>(null) }
    var justRemoved by remember(bitmap) { mutableStateOf<RemovedMask?>(null) }
    var removed by remember(bitmap) { mutableStateOf<Rect?>(null) }
    // Allow at most one add/remove dispatch per regions snapshot so same-frame duplicate clicks
    // cannot delete the next shifted mask or spawn stacked exits.
    val editDispatched = remember(bitmap, regions) { BooleanArray(1) }
    val lastPresetByCategory = remember(bitmap) {
        RedactionCategory.entries.associateWith(RedactionStyleRegistry::defaultFor).toMutableMap()
    }
    SideEffect { lastPresetByCategory[style.category] = style }
    val requestedAdd = justAdded
    val addedSelection = requestedAdd?.rect?.let { rect ->
        masks.lastOrNull { it.value == rect && it.index !in requestedAdd.existingIndices }
    }
    val addAccepted = requestedAdd != null && (
        addedSelection != null || (requestedAdd.rect == null && regions.size == requestedAdd.expectedRegionCount)
    )
    val requestedRemove = justRemoved
    val removeAccepted = requestedRemove != null &&
        regions.size == requestedRemove.expectedRegionCount &&
        masks == requestedRemove.expectedMasks
    val selected = when {
        addedSelection != null -> addedSelection
        removeAccepted -> null
        else -> selection?.takeIf { it in masks }
    }
    val undoRegion = when {
        addAccepted -> null
        removeAccepted -> requestedRemove.region
        else -> removed
    }
    // The first rendered frame already exposes the accepted edit to TalkBack and the action panel.
    // A caller that rejects an add or remove leaves selection, Undo, and active motions intact.
    val pendingEnterToken = motionController.pendingEnterToken
    val pendingExitToken = motionController.pendingExitToken
    LaunchedEffect(regions, pendingEnterToken, pendingExitToken, requestedAdd, requestedRemove) {
        if (pendingEnterToken != 0L) motionController.clearPendingEnter(pendingEnterToken)
        if (pendingExitToken != 0L) motionController.clearPendingExit(pendingExitToken)
        if (justAdded === requestedAdd) {
            if (addAccepted) {
                removed = null
                selection = addedSelection
            }
            justAdded = null
        }
        if (justRemoved === requestedRemove) {
            if (removeAccepted) {
                removed = requestedRemove.region
                selection = null
            }
            justRemoved = null
        }
        editDispatched[0] = false
    }

    fun add(
        region: Rect,
        direction: RedactionStrokeDirection = RedactionStrokeDirection.Default,
        fromDrag: Boolean = false,
    ) {
        if (editDispatched[0]) return
        editDispatched[0] = true
        val clamped = RedactionGeometry.clamp(region.toIntRect(), bitmap.width, bitmap.height)
        val existingIndices = masks.mapTo(HashSet()) { it.index }
        clamped?.let { motionController.expectAdd(it, direction, fromDrag, motionEnabled(), existingIndices) }
        justRemoved = null
        justAdded = AddedMask(clamped, existingIndices, regions.size + 1)
        onAdd(region)
    }
    fun remove(index: Int) {
        if (editDispatched[0]) return
        regions.getOrNull(index)?.let { region ->
            editDispatched[0] = true
            val zSlot = masks.indexOfFirst { it.index == index }
            val expectedMasks = masks.mapNotNull { mask ->
                when {
                    mask.index == index -> null
                    mask.index > index -> IndexedValue(mask.index - 1, mask.value)
                    else -> mask
                }
            }
            masks.getOrNull(zSlot)?.let {
                motionController.expectRemove(
                    removedIndex = index,
                    rect = it.value,
                    zSlot = zSlot,
                    wasSelected = selected?.index == index,
                    style = style,
                    expectedMasks = expectedMasks,
                    animationsEnabled = motionEnabled(),
                )
            }
            justAdded = null
            justRemoved = RemovedMask(Rect(region), expectedMasks, regions.size - 1)
            onRemove(index)
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().testTag("redaction-screen")) {
        val panelWidth = minOf(360.dp, maxWidth * 0.45f)
        val panelMaxHeight = maxHeight * 0.45f
        val canvas: @Composable (Modifier) -> Unit = { canvasModifier ->
            Surface(canvasModifier, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                RedactionCanvas(
                    bitmap = bitmap,
                    masks = masks,
                    selectedIndex = selected?.index,
                    onSelect = { index -> selection = masks.firstOrNull { it.index == index } },
                    onDraw = { rect, direction ->
                        add(Rect(rect.left, rect.top, rect.right, rect.bottom), direction, fromDrag = true)
                    },
                    onRemove = ::remove,
                    motionController = motionController,
                    motionTick = motionTick,
                    animationsEnabled = animationsEnabled,
                    modifier = Modifier.fillMaxSize(),
                    style = style,
                )
            }
        }
        val panel: @Composable (Modifier) -> Unit = { panelModifier ->
            ReviewPanel(
                maskCount = masks.size,
                selectedPosition = selected?.let { masks.indexOf(it) + 1 },
                canUndo = undoRegion != null,
                onRemove = { selected?.let { remove(it.index) } },
                onUndo = { undoRegion?.let { add(it) } },
                style = style,
                onSelectCategory = { onStyleChange(lastPresetByCategory.getValue(it)) },
                onSelectStyle = { preset ->
                    lastPresetByCategory[preset.category] = preset
                    onStyleChange(preset)
                },
                modifier = panelModifier,
            )
        }
        val save: @Composable () -> Unit = { SaveBar(enabled = masks.isNotEmpty(), onExport = onExport) }

        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
            Row(Modifier.fillMaxSize()) {
                canvas(Modifier.weight(1f).fillMaxHeight())
                VerticalDivider()
                Column(Modifier.width(panelWidth).fillMaxHeight()) {
                    panel(Modifier.weight(1f).fillMaxWidth())
                    save()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                canvas(Modifier.weight(1f).fillMaxWidth())
                HorizontalDivider()
                panel(Modifier.fillMaxWidth().heightIn(max = panelMaxHeight))
                save()
            }
        }
    }
}

@Composable
private fun ReviewPanel(
    maskCount: Int,
    selectedPosition: Int?,
    canUndo: Boolean,
    onRemove: () -> Unit,
    onUndo: () -> Unit,
    style: RedactionStyleRenderer,
    onSelectCategory: (RedactionCategory) -> Unit,
    onSelectStyle: (RedactionStyleRenderer) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("redaction-notice"),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Outlined.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.redaction_review_notice), style = MaterialTheme.typography.bodySmall)
            }
        }
        // A fixed minimum height keeps the image still when the action appears or disappears.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = when {
                    selectedPosition != null -> stringResource(R.string.redaction_review_area_position, selectedPosition, maskCount)
                    maskCount == 0 -> stringResource(R.string.redaction_review_area_required)
                    else -> pluralStringResource(R.plurals.redaction_review_area_count, maskCount, maskCount)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (maskCount == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("redaction-status"),
            )
            when {
                selectedPosition != null -> FilledTonalButton(onClick = onRemove, modifier = Modifier.testTag("redaction-remove")) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.main_remove))
                }
                canUndo -> TextButton(onClick = onUndo, modifier = Modifier.testTag("redaction-undo")) {
                    Text(stringResource(R.string.redaction_review_undo_remove))
                }
            }
        }
        StylePicker(style, onSelectCategory, onSelectStyle)
        Text(
            stringResource(R.string.redaction_review_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("redaction-hint"),
        )
    }
}

@Composable
private fun StylePicker(
    style: RedactionStyleRenderer,
    onSelectCategory: (RedactionCategory) -> Unit,
    onSelectStyle: (RedactionStyleRenderer) -> Unit,
) {
    val label = stringResource(R.string.redaction_review_style_label)
    val presetsLabel = stringResource(R.string.redaction_review_style_presets_description)
    Column(
        Modifier.semantics { contentDescription = label }.testTag("redaction-style-picker"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("redaction-style-categories")) {
            RedactionCategory.entries.forEachIndexed { index, category ->
                val categoryLabel = stringResource(category.labelRes)
                SegmentedButton(
                    selected = style.category == category,
                    onClick = { onSelectCategory(category) },
                    shape = SegmentedButtonDefaults.itemShape(index, RedactionCategory.entries.size),
                    icon = {},
                    modifier = Modifier.semantics { contentDescription = categoryLabel }
                        .testTag("redaction-category-${category.name.lowercase()}"),
                ) {
                    Text(categoryLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState())
                .selectableGroup().semantics { contentDescription = presetsLabel }.testTag("redaction-style-presets"),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RedactionStyleRegistry.presetsFor(style.category).forEach { preset ->
                val selected = style.id == preset.id
                val description = stringResource(preset.accessibilityLabelRes)
                val slot = when (preset.category) {
                    RedactionCategory.SOLID -> Modifier.size(48.dp)
                    RedactionCategory.BLUR -> Modifier.height(48.dp)
                    RedactionCategory.CUTE -> Modifier.size(62.dp, 48.dp)
                }
                Box(
                    slot.selectable(selected, role = Role.RadioButton, onClick = { onSelectStyle(preset) })
                        .semantics { contentDescription = description }.testTag("redaction-style-${preset.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    when (preset.category) {
                        RedactionCategory.BLUR -> BlurPresetPill(preset, selected)
                        RedactionCategory.SOLID, RedactionCategory.CUTE -> PresetArtwork(preset, selected)
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetArtwork(preset: RedactionStyleRenderer, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val solid = preset.category == RedactionCategory.SOLID
    if (selected) {
        val shape = if (solid) CircleShape else RoundedCornerShape(13.dp)
        val size = if (solid) DpSize(42.dp, 42.dp) else DpSize(62.dp, 46.dp)
        Box(Modifier.size(size).border(2.5.dp, colors.primary, shape))
    }
    val shape = if (solid) CircleShape else RoundedCornerShape(10.dp)
    val size = if (solid) DpSize(34.dp, 34.dp) else DpSize(54.dp, 38.dp)
    val swatch = Modifier.size(size).border(1.dp, colors.outline.copy(alpha = 0.55f), shape)
    if (preset is SolidRedactionStyle) Box(swatch.background(Color(preset.argb), shape))
    else StyleSwatch(preset, swatch.clip(shape))
}

@Composable
private fun BlurPresetPill(preset: RedactionStyleRenderer, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.height(40.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            Modifier.padding(start = 6.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val shape = RoundedCornerShape(6.dp)
            StyleSwatch(preset, Modifier.size(28.dp).clip(shape).border(0.75.dp, colors.outline.copy(alpha = 0.4f), shape))
            Text(stringResource(preset.labelRes), style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun StyleSwatch(preset: RedactionStyleRenderer, modifier: Modifier) {
    Canvas(modifier) {
        drawIntoCanvas { preset.renderSwatch(it.nativeCanvas, size.width, size.height) }
    }
}

@Composable
private fun SaveBar(enabled: Boolean, onExport: () -> Unit) {
    Surface(shadowElevation = 8.dp) {
        Button(
            onClick = onExport,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .heightIn(min = 52.dp)
                .testTag("redaction-save"),
            shape = RoundedCornerShape(18.dp),
        ) {
            Text(stringResource(R.string.redaction_review_save), fontWeight = FontWeight.Bold)
        }
    }
}

private fun Rect.toIntRect() = IntRect(left, top, right, bottom)
