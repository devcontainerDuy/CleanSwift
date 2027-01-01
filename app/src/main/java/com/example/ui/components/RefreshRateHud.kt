package com.example.ui.components

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.model.DisplayRefreshInfo
import com.example.model.RefreshHudPosition
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme
import kotlin.math.roundToInt

private fun readDisplayRefreshInfo(context: Context): DisplayRefreshInfo {
    val displayManager = context.getSystemService(DisplayManager::class.java)
    val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        ?: return DisplayRefreshInfo()
    val current = display.refreshRate.takeIf { it > 0f && it.isFinite() } ?: 60f
    val supported = runCatching {
        display.supportedModes
            .map { it.refreshRate.roundToInt() }
            .filter { it in 24..360 }
            .distinct()
            .sorted()
    }.getOrDefault(emptyList())
    return DisplayRefreshInfo(currentHz = current, supportedHzList = supported)
}

/**
 * Observes the default display's live refresh rate via DisplayManager.DisplayListener
 * (event-driven, zero polling overhead, zero extra permissions).
 */
@Composable
fun rememberDisplayRefreshInfo(): DisplayRefreshInfo {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var info by remember(context) { mutableStateOf(readDisplayRefreshInfo(context)) }

    DisposableEffect(context, lifecycleOwner) {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val mainHandler = Handler(Looper.getMainLooper())
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) {
                    info = readDisplayRefreshInfo(context)
                }
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                info = readDisplayRefreshInfo(context)
            }
        }

        displayManager?.registerDisplayListener(listener, mainHandler)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            displayManager?.unregisterDisplayListener(listener)
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        }
    }

    return info
}

/**
 * Zero-permission in-app refresh rate HUD pill.
 * Supports both fixed corner presets and direct drag-to-snap positioning within app bounds.
 */
@Composable
fun RefreshRateHudOverlay(
    visible: Boolean,
    position: RefreshHudPosition,
    refreshInfo: DisplayRefreshInfo,
    ultraLiteMode: Boolean,
    onPositionChanged: (RefreshHudPosition) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!visible) return

    val semantic = TinhGonTheme.semantic
    val density = LocalDensity.current
    val marginPx = with(density) { 10.dp.roundToPx() }
    val hzInt = refreshInfo.currentHz.roundToInt().coerceAtLeast(1)

    val dotColor = when {
        hzInt >= 90 -> semantic.healthy
        hzInt >= 55 -> MaterialTheme.colorScheme.primary
        else -> semantic.moderate
    }

    val cdText = stringResource(R.string.refresh_hud_cd, hzInt)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        var pillSize by remember { mutableStateOf(IntSize.Zero) }
        var isDragging by remember { mutableStateOf(false) }
        var liveDragOffset by remember { mutableStateOf(Offset.Zero) }

        val targetOffset = remember(position, containerW, containerH, pillSize, marginPx) {
            computeCornerOffset(
                position = position,
                containerWidth = containerW,
                containerHeight = containerH,
                pillWidth = pillSize.width,
                pillHeight = pillSize.height,
                marginPx = marginPx
            )
        }

        val animatedOffset by animateIntOffsetAsState(
            targetValue = targetOffset,
            animationSpec = if (ultraLiteMode || pillSize == IntSize.Zero) {
                snap()
            } else {
                spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
            },
            label = "refresh_hud_snap"
        )

        val currentDisplayOffset = if (isDragging) {
            val maxX = (containerW - pillSize.width - marginPx).coerceAtLeast(marginPx)
            val maxY = (containerH - pillSize.height - marginPx).coerceAtLeast(marginPx)
            IntOffset(
                x = liveDragOffset.x.roundToInt().coerceIn(marginPx, maxX),
                y = liveDragOffset.y.roundToInt().coerceIn(marginPx, maxY)
            )
        } else {
            animatedOffset
        }

        val cornerBoundsMaxX = (containerW - pillSize.width - marginPx).coerceAtLeast(marginPx).toFloat()
        val cornerBoundsMaxY = (containerH - pillSize.height - marginPx).coerceAtLeast(marginPx).toFloat()

        Box(
            modifier = Modifier
                .offset { currentDisplayOffset }
                .onSizeChanged { pillSize = it }
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .pointerInput(position, containerW, containerH, pillSize, marginPx) {
                    detectDragGestures(
                        onDragStart = {
                            isDragging = true
                            liveDragOffset = Offset(targetOffset.x.toFloat(), targetOffset.y.toFloat())
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                        onDragEnd = {
                            val centerX = liveDragOffset.x + pillSize.width / 2f
                            val centerY = liveDragOffset.y + pillSize.height / 2f
                            val nearest = when {
                                centerY < containerH / 2f && centerX < containerW / 2f -> RefreshHudPosition.TOP_LEFT
                                centerY < containerH / 2f -> RefreshHudPosition.TOP_RIGHT
                                centerX < containerW / 2f -> RefreshHudPosition.BOTTOM_LEFT
                                else -> RefreshHudPosition.BOTTOM_RIGHT
                            }
                            isDragging = false
                            if (nearest != position) {
                                onPositionChanged(nearest)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            liveDragOffset = Offset(
                                x = (liveDragOffset.x + dragAmount.x).coerceIn(marginPx.toFloat(), cornerBoundsMaxX),
                                y = (liveDragOffset.y + dragAmount.y).coerceIn(marginPx.toFloat(), cornerBoundsMaxY)
                            )
                        }
                    )
                }
                .semantics { contentDescription = cdText }
                .testTag("refresh_rate_hud_pill"),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(50.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDragging) 0.98f else 0.92f),
                border = BorderStroke(
                    width = if (isDragging) 1.5.dp else 1.dp,
                    color = if (isDragging) MaterialTheme.colorScheme.primary else semantic.cardBorder
                ),
                shadowElevation = if (isDragging) 8.dp else 3.dp,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = "$hzInt Hz",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

private fun computeCornerOffset(
    position: RefreshHudPosition,
    containerWidth: Int,
    containerHeight: Int,
    pillWidth: Int,
    pillHeight: Int,
    marginPx: Int
): IntOffset {
    val rightX = (containerWidth - pillWidth - marginPx).coerceAtLeast(marginPx)
    val bottomY = (containerHeight - pillHeight - marginPx).coerceAtLeast(marginPx)
    return when (position) {
        RefreshHudPosition.TOP_LEFT -> IntOffset(marginPx, marginPx)
        RefreshHudPosition.TOP_RIGHT -> IntOffset(rightX, marginPx)
        RefreshHudPosition.BOTTOM_LEFT -> IntOffset(marginPx, bottomY)
        RefreshHudPosition.BOTTOM_RIGHT -> IntOffset(rightX, bottomY)
    }
}

@Composable
fun refreshHudPositionLabel(position: RefreshHudPosition): String = when (position) {
    RefreshHudPosition.TOP_LEFT -> stringResource(R.string.hud_pos_top_left)
    RefreshHudPosition.TOP_RIGHT -> stringResource(R.string.hud_pos_top_right)
    RefreshHudPosition.BOTTOM_LEFT -> stringResource(R.string.hud_pos_bottom_left)
    RefreshHudPosition.BOTTOM_RIGHT -> stringResource(R.string.hud_pos_bottom_right)
}

/**
 * Compact live display refresh-rate card for the Monitor tab.
 */
@Composable
fun DisplayRefreshCard(
    refreshInfo: DisplayRefreshInfo,
    hudEnabled: Boolean,
    hudPosition: RefreshHudPosition,
    onToggleHud: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    val hzInt = refreshInfo.currentHz.roundToInt().coerceAtLeast(1)
    val accent = when {
        hzInt >= 90 -> semantic.healthy
        hzInt >= 55 -> MaterialTheme.colorScheme.primary
        else -> semantic.moderate
    }
    val container = when {
        hzInt >= 90 -> semantic.healthyContainer
        hzInt >= 55 -> MaterialTheme.colorScheme.primaryContainer
        else -> semantic.moderateContainer
    }
    val modesText = if (refreshInfo.supportedHzList.isNotEmpty()) {
        stringResource(
            R.string.monitor_refresh_modes_fmt,
            refreshInfo.supportedHzList.joinToString(" / ")
        )
    } else {
        stringResource(R.string.monitor_refresh_single_fmt, hzInt)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("display_refresh_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.cardBorder),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = container,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DisplaySettings,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.padding(9.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.monitor_refresh_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(50.dp),
                            color = container
                        ) {
                            Text(
                                text = "$hzInt Hz",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = accent,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (hudEnabled) {
                            "$modesText • ${refreshHudPositionLabel(hudPosition)}"
                        } else {
                            modesText
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onToggleHud(!hudEnabled) }
                    .testTag("monitor_toggle_hud_chip"),
                shape = RoundedCornerShape(12.dp),
                color = if (hudEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (hudEnabled) MaterialTheme.colorScheme.primary else semantic.cardBorder
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (hudEnabled) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        tint = if (hudEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(if (hudEnabled) R.string.monitor_hud_on else R.string.monitor_hud_off),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hudEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
