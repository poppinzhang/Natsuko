package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R

/**
 * Review step of sensitive-information redaction, shown inside the caller's Scaffold content.
 *
 * [regions] are the masks to paint, in pixels of the oriented [bitmap]; the parts inside the image
 * are drawn as the opaque black the export produces. Tapping a mask selects it for removal and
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
) {
    val masks = remember(regions, bitmap.width, bitmap.height) {
        RedactionGeometry.validMasks(regions.map { it.toIntRect() }, bitmap.width, bitmap.height)
    }
    var selection by remember(bitmap) { mutableStateOf<IndexedValue<IntRect>?>(null) }
    var justAdded by remember(bitmap) { mutableStateOf<IntRect?>(null) }
    var removed by remember(bitmap) { mutableStateOf<Rect?>(null) }
    // A selection only counts while the caller's list still holds that mask at that index.
    val selected = selection?.takeIf { it in masks }

    // Select a mask once the caller has added it, so a wrong drag can be removed straight away.
    LaunchedEffect(masks) {
        val added = justAdded ?: return@LaunchedEffect
        justAdded = null
        selection = masks.lastOrNull { it.value == added }
    }

    val add: (Rect) -> Unit = { region ->
        removed = null
        justAdded = RedactionGeometry.clamp(region.toIntRect(), bitmap.width, bitmap.height)
        onAdd(region)
    }
    val remove: (Int) -> Unit = { index ->
        regions.getOrNull(index)?.let { region ->
            removed = Rect(region)
            selection = null
            justAdded = null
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
                    onDraw = { add(Rect(it.left, it.top, it.right, it.bottom)) },
                    onRemove = remove,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val panel: @Composable (Modifier) -> Unit = { panelModifier ->
            ReviewPanel(
                maskCount = masks.size,
                selectedPosition = selected?.let { masks.indexOf(it) + 1 },
                canUndo = removed != null,
                onRemove = { selected?.let { remove(it.index) } },
                onUndo = { removed?.let(add) },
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
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("redaction-notice"),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Outlined.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.redaction_review_notice), style = MaterialTheme.typography.bodyMedium)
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
        Text(
            stringResource(R.string.redaction_review_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("redaction-hint"),
        )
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
