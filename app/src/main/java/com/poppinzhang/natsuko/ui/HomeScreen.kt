package com.poppinzhang.natsuko.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.data.FeatureOrderPreferences
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureCategory
import com.poppinzhang.natsuko.model.ProcessingProgress

private val HomeHorizontalPadding = 18.dp
private val HomeWideHorizontalPadding = 20.dp
private val HomeGridSpacing = 8.dp
private val FeatureCardCornerRadius = 18.dp
private val FeatureCardPaddingHorizontal = 11.dp
private val FeatureCardPaddingVertical = 10.dp
private val FeatureIconBadgeSize = 34.dp
private val FeatureTitleGap = 8.dp
private val FeatureCardMinHeight = 64.dp

@Composable
internal fun HomeScreen(
    state: NatsukoUiState,
    onFeature: (Feature) -> Unit,
    onSettings: () -> Unit,
    onResults: () -> Unit,
    onAbout: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { FeatureOrderPreferences(context) }
    val gridState = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    val currentHaptic by rememberUpdatedState(haptic)
    val reorder = remember(preferences, gridState) {
        HomeFeatureReorderState(
            gridState = gridState,
            initialOrder = preferences.read(),
            save = { preferences.write(it) },
            onReordered = { currentHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        )
    }
    DisposableEffect(reorder, preferences) {
        val unsubscribe = preferences.observe(reorder::updateSavedOrder)
        onDispose { unsubscribe() }
    }

    val sections = remember(reorder.order) { buildHomeCategorySections(reorder.order) }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val surfacePalette = MaterialTheme.colorScheme.homeSurfacePalette()

    val edgeSize = with(density) { 64.dp.toPx() }
    val scrollSpeed = with(density) { 700.dp.toPx() }
    LaunchedEffect(reorder.draggedFeature, edgeSize, scrollSpeed) {
        if (reorder.draggedFeature != null) {
            var previousFrame = withFrameNanos { it }
            while (reorder.draggedFeature != null) {
                val frame = withFrameNanos { it }
                val elapsed = ((frame - previousFrame) / 1_000_000_000f).coerceAtMost(0.05f)
                previousFrame = frame
                reorder.scrollAndMove(edgeSize, scrollSpeed * elapsed)
            }
        }
    }

    val titleStyle = MaterialTheme.typography.titleSmall.copy(
        fontSize = 14.sp,
        lineHeight = 18.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
        hyphens = Hyphens.Auto,
    )
    val featureTitles = Feature.entries.map { feature ->
        stringResource(feature.homeTitleRes())
    }
    val textMeasurer = rememberTextMeasurer()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val startInset = padding.calculateStartPadding(layoutDirection)
            val endInset = padding.calculateEndPadding(layoutDirection)
            val contentWidth = (maxWidth - startInset - endInset).coerceAtLeast(1.dp)
            val columnCount = when {
                contentWidth / density.fontScale.coerceAtLeast(1f) < 275.dp -> 1
                contentWidth >= 900.dp -> 4
                contentWidth >= 600.dp -> 3
                else -> 2
            }
            val horizontalPadding = if (columnCount >= 3) HomeWideHorizontalPadding else HomeHorizontalPadding
            val gridContentPadding = PaddingValues(
                start = startInset + horizontalPadding,
                end = endInset + horizontalPadding,
                top = padding.calculateTopPadding() + 14.dp,
                bottom = padding.calculateBottomPadding() + 20.dp,
            )
            val leftContentPaddingPx = with(density) {
                gridContentPadding.calculateLeftPadding(layoutDirection).roundToPx().toFloat()
            }
            val columnWidth = ((contentWidth - horizontalPadding * 2 - HomeGridSpacing * (columnCount - 1)) /
                columnCount.toFloat()).coerceAtLeast(1.dp)
            val textMaxWidthPx = with(density) {
                val textWidth = columnWidth - FeatureCardPaddingHorizontal * 2 - FeatureIconBadgeSize - FeatureTitleGap
                textWidth.toPx().toInt().coerceAtLeast(1)
            }
            val uniformCardHeight = remember(
                featureTitles,
                textMaxWidthPx,
                density,
                titleStyle,
            ) {
                val iconBadgePx = with(density) { FeatureIconBadgeSize.roundToPx() }
                val verticalChromePx = with(density) {
                    FeatureCardPaddingVertical.roundToPx() * 2
                }
                val maxCardPx = featureTitles.maxOfOrNull { displayTitle ->
                    val titleHeightPx = textMeasurer.measure(
                        text = displayTitle,
                        style = titleStyle,
                        constraints = Constraints(maxWidth = textMaxWidthPx),
                    ).size.height
                    verticalChromePx + maxOf(iconBadgePx, titleHeightPx)
                } ?: 0
                with(density) { maxCardPx.toDp() }.coerceAtLeast(FeatureCardMinHeight)
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(columnCount),
                state = gridState,
                userScrollEnabled = reorder.draggedFeature == null,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("home-list")
                    .pointerInput(reorder, leftContentPaddingPx) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { position ->
                                if (reorder.start(position, leftContentPaddingPx)) {
                                    currentHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDrag = { change, amount ->
                                if (reorder.draggedFeature != null) {
                                    change.consume()
                                    reorder.dragBy(amount)
                                }
                            },
                            onDragEnd = reorder::finish,
                            onDragCancel = reorder::cancel,
                        )
                    },
                contentPadding = gridContentPadding,
                horizontalArrangement = Arrangement.spacedBy(HomeGridSpacing),
                verticalArrangement = Arrangement.spacedBy(HomeGridSpacing),
            ) {
                item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                    HomeHeader(onSettings)
                }

                state.successMessage?.let { message ->
                    item(key = "success", span = { GridItemSpan(maxLineSpan) }) {
                        HomeSuccessBanner(
                            message = message.asString(),
                            isSavingToUserStorage = state.isSavingToUserStorage,
                            progress = state.progress,
                            savedToUserDirectory = state.outcome?.outputs?.all { it.userStorage != null } == true,
                            surfacePalette = surfacePalette,
                            onResults = onResults,
                        )
                    }
                }

                var sectionOffset = 0
                sections.forEachIndexed { sectionIndex, section ->
                    val baseIndex = sectionOffset
                    sectionOffset += section.features.size
                    item(
                        key = section.key,
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        HomeSectionHeader(
                            category = section.category,
                            sectionTag = if (section.isRepeatedCategory) "home-${section.key}" else "home-section-${section.category.name}",
                            isFirstSection = sectionIndex == 0,
                            surfacePalette = surfacePalette,
                            modifier = Modifier.animateItem(
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
                            ),
                        )
                    }
                    itemsIndexed(
                        items = section.features,
                        key = { _, feature -> feature.name },
                        span = if (section.features.size == 1) {
                            { _, _ -> GridItemSpan(maxLineSpan) }
                        } else null,
                    ) { localIndex, feature ->
                        val globalIndex = baseIndex + localIndex
                        HomeGridFeatureSlot(
                            feature = feature,
                            index = globalIndex,
                            totalCount = reorder.order.size,
                            reorder = reorder,
                            minHeight = uniformCardHeight,
                            surfacePalette = surfacePalette,
                            titleStyle = titleStyle,
                            onFeature = onFeature,
                            modifier = Modifier.animateItem(
                                placementSpec = if (reorder.draggedFeature == feature) {
                                    null
                                } else {
                                    spring(dampingRatio = 0.82f, stiffness = 520f)
                                },
                            ),
                        )
                    }
                }

                item(key = "about", span = { GridItemSpan(maxLineSpan) }) {
                    HomeFooter(
                        surfacePalette = surfacePalette,
                        onAbout = onAbout,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeGridFeatureSlot(
    feature: Feature,
    index: Int,
    totalCount: Int,
    reorder: HomeFeatureReorderState,
    minHeight: Dp,
    surfacePalette: HomeSurfacePalette,
    titleStyle: TextStyle,
    onFeature: (Feature) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dragging = reorder.draggedFeature == feature
    val moveEarlier = stringResource(R.string.main_move_earlier)
    val moveLater = stringResource(R.string.main_move_later)
    val position = stringResource(R.string.home_feature_position, index + 1, totalCount)
    val description = if (dragging) stringResource(R.string.home_feature_dragging, position) else position
    HomeFeatureCard(
        feature = feature,
        dragging = dragging,
        minHeight = minHeight,
        surfacePalette = surfacePalette,
        titleStyle = titleStyle,
        onClick = onFeature,
        modifier = modifier
            .zIndex(if (dragging) 2f else 0f)
            .graphicsLayer {
                val translation = reorder.translationFor(feature)
                translationX = translation.x
                translationY = translation.y
            }
            .semantics {
                stateDescription = description
                customActions = buildList {
                    if (index > 0) {
                        add(CustomAccessibilityAction(moveEarlier) { reorder.moveBy(feature, -1) })
                    }
                    if (index < totalCount - 1) {
                        add(CustomAccessibilityAction(moveLater) { reorder.moveBy(feature, 1) })
                    }
                }
            },
    )
}

@Composable
private fun HomeHeader(onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)),
        )
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.8).sp,
            ),
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(
            onClick = onSettings,
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                .size(48.dp).testTag("home-settings"),
        ) {
            Icon(HomeIcons.Settings, stringResource(R.string.main_settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
private fun HomeSuccessBanner(
    message: String,
    isSavingToUserStorage: Boolean,
    progress: ProcessingProgress,
    savedToUserDirectory: Boolean,
    surfacePalette: HomeSurfacePalette,
    onResults: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val bannerShape = RoundedCornerShape(18.dp)
    val bannerContainer = lerp(
        surfacePalette.cardContainer,
        primary,
        if (surfacePalette.isDark) 0.16f else 0.08f,
    )
    val bannerBorder = primary.copy(alpha = if (surfacePalette.isDark) 0.36f else 0.24f)
    val actionShape = RoundedCornerShape(12.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp),
        shape = bannerShape,
        color = bannerContainer,
        border = BorderStroke(1.dp, bannerBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(primary.copy(alpha = if (surfacePalette.isDark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HomeIcons.Check,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!isSavingToUserStorage) {
                        Text(
                            text = if (savedToUserDirectory) {
                                stringResource(R.string.main_saved_user_directory)
                            } else {
                                stringResource(R.string.main_saved_app_directory)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (isSavingToUserStorage) {
                UserStorageProgress(progress)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 44.dp)
                    .clip(actionShape)
                    .background(primary.copy(alpha = if (surfacePalette.isDark) 0.22f else 0.12f), actionShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = primary),
                        role = Role.Button,
                        onClick = onResults,
                    )
                    .testTag("home-crop-results")
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.main_view_results),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                    )
                    Icon(
                        imageVector = HomeIcons.ChevronRight,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    category: FeatureCategory,
    sectionTag: String,
    isFirstSection: Boolean,
    surfacePalette: HomeSurfacePalette,
    modifier: Modifier = Modifier,
) {
    val accent = category.homePalette(surfacePalette).accent
    Row(
        modifier.fillMaxWidth().padding(top = if (isFirstSection) 8.dp else 14.dp, bottom = 2.dp)
            .semantics(mergeDescendants = true) { heading() }.testTag(sectionTag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(category.titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
        Spacer(Modifier.weight(1f).height(1.dp).background(accent.copy(alpha = 0.18f)))
    }
}

@Composable
private fun HomeFeatureCard(
    feature: Feature,
    dragging: Boolean,
    minHeight: Dp,
    surfacePalette: HomeSurfacePalette,
    titleStyle: TextStyle,
    onClick: (Feature) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = feature.category.homePalette(surfacePalette)
    val shape = RoundedCornerShape(FeatureCardCornerRadius)
    val badgeShape = RoundedCornerShape(12.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            dragging -> 1.035f
            pressed -> 0.975f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 620f),
        label = "featureCardScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (dragging) 12.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "featureCardElevation",
    )
    val containerColor by animateColorAsState(
        targetValue = if (dragging) {
            lerp(
                surfacePalette.cardContainer,
                palette.accent,
                if (surfacePalette.isDark) 0.18f else 0.10f,
            )
        } else {
            lerp(surfacePalette.cardContainer, palette.accent, 0.035f)
        },
        animationSpec = tween(durationMillis = 160),
        label = "featureCardContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (dragging) {
            palette.accent.copy(alpha = if (surfacePalette.isDark) 0.74f else 0.62f)
        } else {
            surfacePalette.cardBorder
        },
        animationSpec = tween(durationMillis = 160),
        label = "featureCardBorder",
    )
    val borderWidth = if (dragging) 1.5.dp else 1.dp

    val fullTitle = stringResource(feature.titleRes)
    val displayTitle = stringResource(feature.homeTitleRes())

    // Foundation click semantics stay attached on the tagged node across lazy grid moves.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(elevation = elevation, shape = shape, clip = false)
            .clip(shape)
            .background(containerColor, shape)
            .border(BorderStroke(borderWidth, borderColor), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = palette.accent),
                role = Role.Button,
            ) { onClick(feature) }
            .then(
                if (displayTitle != fullTitle) {
                    Modifier.semantics { contentDescription = fullTitle }
                } else {
                    Modifier
                },
            )
            .testTag(homeFeatureTestTag(feature)),
    ) {
        Row(
            modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth()
                .padding(horizontal = FeatureCardPaddingHorizontal, vertical = FeatureCardPaddingVertical),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FeatureTitleGap),
        ) {
            Box(
                Modifier.size(FeatureIconBadgeSize).background(palette.badgeContainer, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(feature.homeIcon(), contentDescription = null, tint = palette.accent, modifier = Modifier.size(21.dp))
            }
            Text(displayTitle, modifier = Modifier.weight(1f), style = titleStyle, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun HomeFooter(surfacePalette: HomeSurfacePalette, onAbout: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(surfacePalette.subtleDivider))
        TextButton(onClick = onAbout, modifier = Modifier.heightIn(min = 48.dp).testTag("home-about")) {
            Icon(HomeIcons.Info, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.main_about))
        }
    }
}
