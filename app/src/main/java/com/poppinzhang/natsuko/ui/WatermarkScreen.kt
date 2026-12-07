@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.poppinzhang.natsuko.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withClip
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.VisibleWatermarkOptions
import com.poppinzhang.natsuko.model.VisibleWatermarkSpacing
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkPlacement
import com.poppinzhang.natsuko.model.WatermarkType
import com.poppinzhang.natsuko.processing.ImageSize
import com.poppinzhang.natsuko.processing.VisibleWatermarkRenderer
import kotlin.math.roundToInt

sealed interface WatermarkInspectionState {
    data object Idle : WatermarkInspectionState
    data class Scanning(val fileName: String) : WatermarkInspectionState
    data class Found(val fileName: String, val text: String) : WatermarkInspectionState
    data class NotFound(val fileName: String) : WatermarkInspectionState
    data class Failed(val fileName: String, val reason: UiText) : WatermarkInspectionState
}

/** Windows at least this tall keep the preview above the scrolling settings instead of inside them. */
private val PinnedPreviewMinWindowHeight = 600.dp
private val StageMinHeight = 240.dp
private val StageMaxHeight = 300.dp
private val StageFloorHeight = 132.dp
private val StagePadding = 12.dp
private val StageCaptionHeight = 34.dp
private const val DEFAULT_PREVIEW_ASPECT = 4f / 3f

private class WatermarkColorChoice(val argb: Int, @param:StringRes val nameRes: Int, val key: String)

private val WatermarkColorChoices = listOf(
    WatermarkColorChoice(0xFFFFFFFF.toInt(), R.string.watermark_color_white, "white"),
    WatermarkColorChoice(0xFF000000.toInt(), R.string.watermark_color_black, "black"),
    WatermarkColorChoice(0xFF7A7F87.toInt(), R.string.watermark_color_gray, "gray"),
    WatermarkColorChoice(0xFFD9403A.toInt(), R.string.watermark_color_red, "red"),
    WatermarkColorChoice(0xFF2B6CB0.toInt(), R.string.watermark_color_blue, "blue"),
    WatermarkColorChoice(0xFFD4A024.toInt(), R.string.watermark_color_gold, "gold"),
)

@Composable
internal fun WatermarkConfigurationScreen(
    inputs: List<InputItem>,
    selectedPreviewIndex: Int,
    previewBitmap: Bitmap?,
    previewLoading: Boolean,
    options: WatermarkOptions,
    inspection: WatermarkInspectionState,
    isBusy: Boolean,
    onBack: () -> Unit,
    onRepick: () -> Unit,
    onSelectPreview: (Int) -> Unit,
    onRemoveInput: (Int) -> Unit,
    onTypeChange: (WatermarkType) -> Unit,
    onTextChange: (String) -> Unit,
    onPlacementChange: (WatermarkPlacement) -> Unit,
    onColorChange: (Int) -> Unit,
    onOpacityChange: (Int) -> Unit,
    onSizeChange: (Int) -> Unit,
    onRotationChange: (Int) -> Unit,
    onSpacingChange: (VisibleWatermarkSpacing) -> Unit,
    onStrengthChange: (InvisibleWatermarkStrength) -> Unit,
    onInspectInvisibleWatermark: () -> Unit,
    onDismissInspection: () -> Unit,
    onProcess: () -> Unit,
    /**
     * Dimensions of the image the export will draw on, when [previewBitmap] is a reduced copy of it.
     * The visible watermark has a minimum text size in pixels, so only the real dimensions give a
     * preview that matches the export for small or elongated images.
     */
    previewSourceSize: ImageSize? = null,
) {
    val focusManager = LocalFocusManager.current
    val selectedIndex = selectedPreviewIndex.coerceIn(0, (inputs.size - 1).coerceAtLeast(0))
    val selectedInput = inputs.getOrNull(selectedIndex)
    val canInspect = inputs.isNotEmpty() && !isBusy
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feature_add_watermark), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.main_back)) }
                },
                actions = {
                    IconButton(
                        onClick = onInspectInvisibleWatermark,
                        enabled = canInspect,
                        modifier = Modifier.testTag("watermark-inspect-top-action"),
                    ) { Icon(WatermarkIcons.InspectInvisible, stringResource(R.string.watermark_inspect_action)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp) {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onProcess()
                    },
                    enabled = inputs.isNotEmpty() && options.isValid() && !isBusy,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(52.dp).testTag("watermark-start-button"),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text(stringResource(R.string.main_start_processing), fontWeight = FontWeight.Bold)
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val windowHeight = LocalWindowInfo.current.containerDpSize.height
            // Every control redraws the preview, so it stays in view while the settings scroll under it.
            // A short window has no room for both: there the preview scrolls with the settings.
            val pinPreview = windowHeight >= PinnedPreviewMinWindowHeight
            val stageHeightLimit = maxHeight * if (pinPreview) 0.45f else 0.85f
            val stage: @Composable (Modifier) -> Unit = { modifier ->
                WatermarkPreviewStage(
                    bitmap = previewBitmap,
                    sourceSize = previewSourceSize,
                    loading = previewLoading,
                    options = options,
                    fileName = selectedInput?.displayName,
                    position = selectedIndex,
                    count = inputs.size,
                    heightLimit = stageHeightLimit,
                    windowHeight = windowHeight,
                    modifier = modifier,
                )
            }
            Column(Modifier.fillMaxSize()) {
                if (pinPreview) stage(Modifier.padding(start = 20.dp, top = 4.dp, end = 20.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f).testTag("watermark-configure-list"),
                    contentPadding = PaddingValues(start = 20.dp, top = if (pinPreview) 14.dp else 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (!pinPreview) item(key = "preview") { stage(Modifier) }
                    item(key = "inputs") {
                        WatermarkInputs(inputs, selectedIndex, enabled = !isBusy, onRepick, onSelectPreview, onRemoveInput)
                    }
                    item(key = "divider") { HorizontalDivider() }
                    item(key = "settings") {
                        WatermarkSettings(
                            options = options,
                            canInspect = canInspect,
                            onTypeChange = onTypeChange,
                            onTextChange = onTextChange,
                            onPlacementChange = onPlacementChange,
                            onColorChange = onColorChange,
                            onOpacityChange = onOpacityChange,
                            onSizeChange = onSizeChange,
                            onRotationChange = onRotationChange,
                            onSpacingChange = onSpacingChange,
                            onStrengthChange = onStrengthChange,
                            onInspect = onInspectInvisibleWatermark,
                        )
                    }
                }
            }
        }
    }
    WatermarkInspectionDialog(inspection, onDismissInspection)
}

@Composable
private fun WatermarkPreviewStage(
    bitmap: Bitmap?,
    sourceSize: ImageSize?,
    loading: Boolean,
    options: WatermarkOptions,
    fileName: String?,
    position: Int,
    count: Int,
    heightLimit: Dp,
    windowHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val usable = bitmap?.takeUnless { it.isRecycled }
    // The stage keeps the previous image's proportions while the next preview decodes, so the page does not jump.
    val lastAspect = remember { floatArrayOf(DEFAULT_PREVIEW_ASPECT) }
    if (usable != null) lastAspect[0] = (usable.width.toFloat() / usable.height.coerceAtLeast(1)).coerceIn(0.05f, 20f)
    val aspect = lastAspect[0]
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val tallest = maxOf(StageMaxHeight, windowHeight * 0.34f)
        // One image gets a stage of its own proportions. A batch keeps one height, so the
        // thumbnails below stay under the finger while its images are compared.
        val preferred = if (count > 1) {
            tallest
        } else {
            ((maxWidth - StagePadding * 2) / aspect + StagePadding + StageCaptionHeight).coerceIn(StageMinHeight, tallest)
        }
        val height = preferred.coerceAtMost(heightLimit).coerceAtLeast(StageFloorHeight)
        Surface(
            modifier = Modifier.fillMaxWidth().height(height).testTag("watermark-preview-stage"),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(start = StagePadding, top = StagePadding, end = StagePadding),
                    contentAlignment = Alignment.Center,
                ) {
                    if (usable != null) {
                        WatermarkPreviewImage(
                            bitmap = usable,
                            sourceSize = sourceSize,
                            options = options,
                            description = stringResource(R.string.watermark_preview_description, fileName.orEmpty()),
                            dimmed = loading,
                        )
                    } else if (!loading) {
                        Text(
                            stringResource(R.string.main_preview_unavailable),
                            modifier = Modifier.testTag("watermark-preview-unavailable"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (loading) {
                        val loadingLabel = stringResource(R.string.main_preview_loading)
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp).semantics { contentDescription = loadingLabel }.testTag("watermark-preview-loading"),
                            strokeWidth = 2.dp,
                        )
                    }
                    if (options.type == WatermarkType.INVISIBLE) {
                        InvisibleWatermarkBadge(Modifier.align(Alignment.BottomEnd).padding(8.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.watermark_preview_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        fileName.orEmpty(),
                        modifier = Modifier.weight(1f).testTag("watermark-preview-name"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (count > 1) {
                        Text(
                            "${position + 1}/$count",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WatermarkPreviewImage(
    bitmap: Bitmap,
    sourceSize: ImageSize?,
    options: WatermarkOptions,
    description: String,
    dimmed: Boolean,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val markSize = sourceSize?.takeIf { it.width > 0 && it.height > 0 } ?: ImageSize(bitmap.width, bitmap.height)
    val text = options.trimmedText
    val visible = options.visible.takeIf { options.type == WatermarkType.VISIBLE && text.isNotEmpty() }
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (dimmed) 0.45f else 1f }
            .semantics {
                contentDescription = description
                role = Role.Image
            }
            .testTag("watermark-preview-image"),
    ) {
        if (bitmap.isRecycled) return@Canvas
        val fit = watermarkPreviewRect(size.width, size.height, bitmap.width, bitmap.height) ?: return@Canvas
        drawImage(image, dstOffset = fit.topLeft, dstSize = fit.size, filterQuality = FilterQuality.Medium)
        if (visible != null) {
            // The export runs this same renderer over the image's own pixels. Drawing in that pixel
            // space, scaled onto the fitted image, keeps every size and position identical.
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.withClip(fit.left, fit.top, fit.right, fit.bottom) {
                    translate(fit.left.toFloat(), fit.top.toFloat())
                    scale(fit.width / markSize.width.toFloat(), fit.height / markSize.height.toFloat())
                    VisibleWatermarkRenderer.drawVisibleWatermark(this, markSize.width, markSize.height, text, visible)
                }
            }
        }
    }
}

/** The largest centred rectangle with the image's proportions inside the container, on whole pixels. */
internal fun watermarkPreviewRect(containerWidth: Float, containerHeight: Float, imageWidth: Int, imageHeight: Int): IntRect? {
    if (containerWidth < 1f || containerHeight < 1f || imageWidth <= 0 || imageHeight <= 0) return null
    val scale = minOf(containerWidth / imageWidth, containerHeight / imageHeight)
    val width = (imageWidth * scale).roundToInt().coerceIn(1, containerWidth.toInt())
    val height = (imageHeight * scale).roundToInt().coerceIn(1, containerHeight.toInt())
    val left = ((containerWidth - width) / 2f).roundToInt()
    val top = ((containerHeight - height) / 2f).roundToInt()
    return IntRect(left, top, left + width, top + height)
}

@Composable
private fun InvisibleWatermarkBadge(modifier: Modifier = Modifier) {
    // A fixed dark scrim stays legible over any photo in both themes.
    Surface(
        modifier = modifier.testTag("watermark-invisible-badge"),
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.62f),
        contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(WatermarkIcons.Watermark, null, Modifier.size(14.dp))
            Text(
                stringResource(R.string.watermark_invisible_preview_badge),
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WatermarkInputs(
    inputs: List<InputItem>,
    selectedIndex: Int,
    enabled: Boolean,
    onRepick: () -> Unit,
    onSelectPreview: (Int) -> Unit,
    onRemoveInput: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    pluralStringResource(R.plurals.main_images_added, inputs.size, inputs.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (inputs.size > 1) {
                    Text(
                        stringResource(R.string.watermark_batch_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = onRepick, enabled = enabled) { Text(stringResource(R.string.main_select_again)) }
        }
        if (inputs.size > 1) {
            WatermarkBatchStrip(inputs, selectedIndex, enabled, onSelectPreview, onRemoveInput)
        }
    }
}

@Composable
private fun WatermarkBatchStrip(
    inputs: List<InputItem>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelectPreview: (Int) -> Unit,
    onRemoveInput: (Int) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, inputs.size) {
        // Bring a selection that a removal or the owner moved off-screen back into view.
        val layout = listState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        val inView = item != null && item.offset >= layout.viewportStartOffset && item.offset + item.size <= layout.viewportEndOffset
        if (!inView) listState.animateScrollToItem(selectedIndex)
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().selectableGroup().testTag("watermark-batch-strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(inputs, key = { _, item -> item.uri }) { index, item ->
            WatermarkBatchThumbnail(
                item = item,
                index = index,
                selected = index == selectedIndex,
                enabled = enabled,
                onSelect = { onSelectPreview(index) },
                onRemove = { onRemoveInput(index) },
            )
        }
    }
}

@Composable
private fun WatermarkBatchThumbnail(
    item: InputItem,
    index: Int,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
) {
    val thumbnail = rememberInputThumbnailState(item, thumbnailSizePx = 192)
    val shape = RoundedCornerShape(12.dp)
    val description = stringResource(R.string.watermark_select_preview_image, index + 1, item.displayName)
    val removeDescription = stringResource(R.string.main_remove_named, item.displayName)
    Box(Modifier.size(76.dp)) {
        Box(
            Modifier
                .matchParentSize()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape,
                )
                .selectable(selected = selected, role = Role.Tab, onClick = onSelect)
                .semantics {
                    contentDescription = description
                    if (enabled) {
                        customActions = listOf(CustomAccessibilityAction(removeDescription) { onRemove(); true })
                    }
                }
                .testTag("watermark-batch-item-$index"),
        ) {
            ThumbnailContent(thumbnail, Modifier.fillMaxSize(), ContentScale.Crop)
            Text(
                (index + 1).toString(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
                    .clearAndSetSemantics { },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
        // The corner quadrant is the touch target; TalkBack also exposes removal as a custom action on the tile.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(40.dp)
                .clip(RoundedCornerShape(topEnd = 12.dp, bottomStart = 12.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onRemove)
                .testTag("watermark-batch-remove-$index"),
            contentAlignment = Alignment.TopEnd,
        ) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = removeDescription,
                tint = Color.White,
                modifier = Modifier.padding(4.dp).size(18.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(3.dp),
            )
        }
    }
}

@Composable
private fun WatermarkSettings(
    options: WatermarkOptions,
    canInspect: Boolean,
    onTypeChange: (WatermarkType) -> Unit,
    onTextChange: (String) -> Unit,
    onPlacementChange: (WatermarkPlacement) -> Unit,
    onColorChange: (Int) -> Unit,
    onOpacityChange: (Int) -> Unit,
    onSizeChange: (Int) -> Unit,
    onRotationChange: (Int) -> Unit,
    onSpacingChange: (VisibleWatermarkSpacing) -> Unit,
    onStrengthChange: (InvisibleWatermarkStrength) -> Unit,
    onInspect: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.watermark_settings_title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        SettingLabel(stringResource(R.string.watermark_type))
        // Equal halves of equal height: a long translated label wraps instead of being cut off.
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WatermarkTypeChip(WatermarkType.VISIBLE, options.type, R.string.watermark_type_visible, "watermark-type-visible", onTypeChange)
            WatermarkTypeChip(WatermarkType.INVISIBLE, options.type, R.string.watermark_type_invisible, "watermark-type-invisible", onTypeChange)
        }
        WatermarkTextField(options, onTextChange)
        when (options.type) {
            WatermarkType.VISIBLE -> VisibleWatermarkControls(
                options.visible, onPlacementChange, onColorChange, onOpacityChange, onSizeChange, onRotationChange, onSpacingChange,
            )
            WatermarkType.INVISIBLE -> InvisibleWatermarkControls(options.invisible.strength, canInspect, onStrengthChange, onInspect)
        }
    }
}

@Composable
private fun SettingLabel(text: String) {
    Text(text, fontWeight = FontWeight.Medium)
}

@Composable
private fun RowScope.WatermarkTypeChip(
    type: WatermarkType,
    selected: WatermarkType,
    @StringRes label: Int,
    tag: String,
    onTypeChange: (WatermarkType) -> Unit,
) {
    FilterChip(
        selected = type == selected,
        onClick = { onTypeChange(type) },
        label = {
            Text(stringResource(label), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        modifier = Modifier.weight(1f).fillMaxHeight().testTag(tag),
        shape = RoundedCornerShape(12.dp),
    )
}

@Composable
private fun WatermarkTextField(options: WatermarkOptions, onTextChange: (String) -> Unit) {
    // The field edits its own value synchronously: an IME composing Chinese, Japanese or Korean text
    // breaks when its edits only come back through the owner's state a dispatch later.
    var field by remember { mutableStateOf(TextFieldValue(options.text, TextRange(options.text.length))) }
    val ownerText by rememberUpdatedState(options.text)
    LaunchedEffect(field.text, options.text) {
        if (field.text == options.text) return@LaunchedEffect
        // An edit is echoed within a frame. A difference that outlives that is the owner's doing
        // (restored, cleared or limited text), and the owner's value wins.
        withFrameNanos { }
        withFrameNanos { }
        if (field.text != ownerText) field = TextFieldValue(ownerText, TextRange(ownerText.length))
    }

    val trimmedLength = options.trimmedText.length
    val byteCount = options.invisibleByteCount()
    val tooLong = when (options.type) {
        WatermarkType.VISIBLE -> trimmedLength > WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH
        WatermarkType.INVISIBLE -> byteCount > WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES
    }
    val supporting = when {
        trimmedLength == 0 -> stringResource(R.string.watermark_content_required)
        options.type == WatermarkType.VISIBLE ->
            stringResource(R.string.watermark_visible_char_count, trimmedLength, WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH)
        tooLong -> stringResource(R.string.watermark_invisible_too_long, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
        else -> stringResource(R.string.watermark_invisible_byte_count, byteCount, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
    }
    OutlinedTextField(
        value = field,
        onValueChange = { next ->
            val changed = next.text != field.text
            field = next
            if (changed) onTextChange(next.text)
        },
        modifier = Modifier.fillMaxWidth().testTag("watermark-text-input"),
        label = { Text(stringResource(R.string.watermark_content)) },
        placeholder = { Text(stringResource(R.string.watermark_content_placeholder)) },
        trailingIcon = if (field.text.isNotEmpty()) {
            {
                IconButton(
                    onClick = {
                        field = TextFieldValue("")
                        onTextChange("")
                    },
                    modifier = Modifier.testTag("watermark-text-clear"),
                ) { Icon(Icons.Outlined.Close, stringResource(R.string.watermark_clear_text)) }
            }
        } else {
            null
        },
        supportingText = { Text(supporting, Modifier.testTag("watermark-text-supporting")) },
        isError = tooLong,
        // The renderer draws each line of the text, so Enter adds a line.
        maxLines = 4,
    )
}

@Composable
private fun VisibleWatermarkControls(
    visible: VisibleWatermarkOptions,
    onPlacementChange: (WatermarkPlacement) -> Unit,
    onColorChange: (Int) -> Unit,
    onOpacityChange: (Int) -> Unit,
    onSizeChange: (Int) -> Unit,
    onRotationChange: (Int) -> Unit,
    onSpacingChange: (VisibleWatermarkSpacing) -> Unit,
) {
    SettingLabel(stringResource(R.string.watermark_placement))
    WatermarkChoiceChips(
        choices = listOf(
            WatermarkPlacement.TILED to R.string.watermark_placement_tiled,
            WatermarkPlacement.CENTER to R.string.watermark_placement_center,
            WatermarkPlacement.TOP_LEFT to R.string.watermark_placement_top_left,
            WatermarkPlacement.TOP_RIGHT to R.string.watermark_placement_top_right,
            WatermarkPlacement.BOTTOM_LEFT to R.string.watermark_placement_bottom_left,
            WatermarkPlacement.BOTTOM_RIGHT to R.string.watermark_placement_bottom_right,
        ),
        selected = visible.placement,
        tagPrefix = "watermark-placement-",
        onSelected = onPlacementChange,
    )
    SettingLabel(stringResource(R.string.watermark_color))
    WatermarkColorSwatches(visible.color, onColorChange)
    WatermarkSlider(
        label = stringResource(R.string.watermark_opacity, visible.opacityPercent),
        valueText = "${visible.opacityPercent}%",
        value = visible.opacityPercent,
        min = WatermarkOptions.MIN_OPACITY,
        max = WatermarkOptions.MAX_OPACITY,
        increment = 5,
        tag = "watermark-opacity-slider",
        onChange = onOpacityChange,
    )
    WatermarkSlider(
        label = stringResource(R.string.watermark_size, visible.sizePercent),
        valueText = "${visible.sizePercent}%",
        value = visible.sizePercent,
        min = WatermarkOptions.MIN_SIZE_PERCENT,
        max = WatermarkOptions.MAX_SIZE_PERCENT,
        increment = 1,
        tag = "watermark-size-slider",
        onChange = onSizeChange,
    )
    WatermarkSlider(
        label = stringResource(R.string.watermark_rotation, visible.rotationDegrees),
        valueText = "${visible.rotationDegrees}°",
        value = visible.rotationDegrees,
        min = WatermarkOptions.MIN_ROTATION,
        max = WatermarkOptions.MAX_ROTATION,
        increment = 5,
        tag = "watermark-rotation-slider",
        onChange = onRotationChange,
    )
    if (visible.placement == WatermarkPlacement.TILED) {
        SettingLabel(stringResource(R.string.watermark_spacing))
        WatermarkChoiceChips(
            choices = listOf(
                VisibleWatermarkSpacing.COMPACT to R.string.watermark_spacing_compact,
                VisibleWatermarkSpacing.NORMAL to R.string.watermark_spacing_normal,
                VisibleWatermarkSpacing.SPARSE to R.string.watermark_spacing_sparse,
            ),
            selected = visible.spacing,
            tagPrefix = "watermark-spacing-",
            onSelected = onSpacingChange,
        )
    }
}

@Composable
private fun InvisibleWatermarkControls(
    strength: InvisibleWatermarkStrength,
    canInspect: Boolean,
    onStrengthChange: (InvisibleWatermarkStrength) -> Unit,
    onInspect: () -> Unit,
) {
    SettingLabel(stringResource(R.string.watermark_invisible_strength))
    WatermarkChoiceChips(
        choices = listOf(
            InvisibleWatermarkStrength.LOW to R.string.watermark_strength_low,
            InvisibleWatermarkStrength.MEDIUM to R.string.watermark_strength_medium,
            InvisibleWatermarkStrength.HIGH to R.string.watermark_strength_high,
        ),
        selected = strength,
        tagPrefix = "watermark-strength-",
        onSelected = onStrengthChange,
    )
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp).testTag("watermark-invisible-hint"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(HomeIcons.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.watermark_invisible_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    OutlinedButton(
        onClick = onInspect,
        enabled = canInspect,
        modifier = Modifier.fillMaxWidth().testTag("watermark-inspect-button"),
    ) {
        Icon(WatermarkIcons.InspectInvisible, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.watermark_inspect_current), Modifier.weight(1f, fill = false), textAlign = TextAlign.Center)
    }
}

@Composable
private fun <T : Enum<T>> WatermarkChoiceChips(
    choices: List<Pair<T, Int>>,
    selected: T,
    tagPrefix: String,
    onSelected: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelected(value) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.testTag(tagPrefix + value.name),
            )
        }
    }
}

@Composable
private fun WatermarkColorSwatches(selectedArgb: Int, onColorChange: (Int) -> Unit) {
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WatermarkColorChoices.forEach { choice ->
            val isSelected = choice.argb == selectedArgb
            val name = stringResource(choice.nameRes)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onColorChange(choice.argb) })
                    .semantics { contentDescription = name }
                    .testTag("watermark-color-${choice.key}"),
                contentAlignment = Alignment.Center,
            ) {
                // The selection ring is separated from the swatch, so it reads against every colour;
                // the outline keeps white and black visible on the light and dark backgrounds.
                if (isSelected) Box(Modifier.matchParentSize().border(2.dp, MaterialTheme.colorScheme.primary, CircleShape))
                Box(
                    Modifier
                        .size(if (isSelected) 34.dp else 38.dp)
                        .background(Color(choice.argb), CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun WatermarkSlider(
    label: String,
    valueText: String,
    value: Int,
    min: Int,
    max: Int,
    increment: Int,
    tag: String,
    onChange: (Int) -> Unit,
) {
    SettingLabel(label)
    // A stepped slider reports values such as 59.999996 for the step at 60: round, never truncate.
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier
            .semantics {
                contentDescription = label
                stateDescription = valueText
            }
            .testTag(tag),
        valueRange = min.toFloat()..max.toFloat(),
        steps = (max - min) / increment - 1,
    )
}

@Composable
private fun WatermarkInspectionDialog(inspection: WatermarkInspectionState, onDismiss: () -> Unit) {
    if (inspection == WatermarkInspectionState.Idle) return
    val context = LocalContext.current
    val found = inspection as? WatermarkInspectionState.Found
    val clipLabel = stringResource(R.string.watermark_inspect_title)
    val close: @Composable () -> Unit = {
        TextButton(onClick = onDismiss, modifier = Modifier.testTag("watermark-inspect-close")) {
            Text(stringResource(R.string.watermark_inspect_close))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("watermark-inspect-dialog"),
        icon = { Icon(WatermarkIcons.InspectInvisible, null) },
        title = { Text(stringResource(R.string.watermark_inspect_title)) },
        text = {
            // One dialog carries the scan through to its result, announced as it changes.
            Column(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (inspection) {
                    WatermarkInspectionState.Idle -> Unit
                    is WatermarkInspectionState.Scanning -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Text(
                            stringResource(R.string.watermark_inspect_scanning, inspection.fileName),
                            modifier = Modifier.testTag("watermark-inspect-scanning"),
                        )
                    }
                    is WatermarkInspectionState.Found -> {
                        Text(stringResource(R.string.watermark_inspect_found_label, inspection.fileName))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            SelectionContainer {
                                Text(
                                    inspection.text,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp).testTag("watermark-inspect-found-text"),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    is WatermarkInspectionState.NotFound -> Text(
                        stringResource(R.string.watermark_inspect_not_found, inspection.fileName),
                        modifier = Modifier.testTag("watermark-inspect-not-found"),
                    )
                    is WatermarkInspectionState.Failed -> Text(
                        inspection.reason.asString(),
                        modifier = Modifier.testTag("watermark-inspect-failed"),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (found != null) {
                TextButton(
                    onClick = { copyWatermarkText(context, clipLabel, found.text) },
                    modifier = Modifier.testTag("watermark-inspect-copy"),
                ) { Text(stringResource(R.string.watermark_inspect_copy)) }
            } else {
                close()
            }
        },
        dismissButton = if (found != null) close else null,
    )
}

private fun copyWatermarkText(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    // Android 16 shows its own clipboard confirmation overlay; no extra Toast is needed.
    runCatching { clipboard.setPrimaryClip(ClipData.newPlainText(label, text)) }
}
