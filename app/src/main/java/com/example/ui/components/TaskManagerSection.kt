package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FormatUtils
import com.example.model.RunningAppProcessItem
import com.example.model.SystemSnapshot
import com.example.model.TaskManagerFilter
import com.example.model.TaskManagerSort
import com.example.model.TaskManagerState
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme

private const val DEFAULT_VISIBLE_TASK_ROWS = 6

/**
 * Upgraded Windows Task Manager mini-style RAM manager.
 * - Performance strip with live RAM usage bar + 3-column readout (Used / Free / Own app).
 * - Filter chips (All / Recent / Background) + Sort toggle (Recent / Usage time).
 * - Corner status dot on real icons, relative usage micro-bar, and expandable inline action tray.
 * - Honest Android 7+ behavior: zero fake per-app RAM MB numbers; real availMem delta measured on End Task.
 */
@Composable
fun TaskManagerSection(
    snapshot: SystemSnapshot,
    taskState: TaskManagerState,
    appCacheByPackage: Map<String, Long> = emptyMap(),
    ultraLiteMode: Boolean = false,
    onRefresh: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onEndTask: (String, String) -> Unit,
    onEndAllTasks: () -> Unit,
    onOpenForceStop: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    var activeFilter by remember { mutableStateOf(TaskManagerFilter.ALL) }
    var activeSort by remember { mutableStateOf(TaskManagerSort.LAST_USED) }
    var showInfoNote by remember { mutableStateOf(false) }
    var expandedPkg by remember { mutableStateOf<String?>(null) }
    var showAllRows by remember { mutableStateOf(false) }

    val allItems = taskState.items
    val recentCount = remember(allItems) { allItems.count { it.isRecent && !it.isStoppedByUser } }
    val bgCount = remember(allItems) { allItems.count { !it.isRecent && !it.isStoppedByUser } }
    val activeBgCount = remember(allItems) { allItems.count { !it.isStoppedByUser } }

    val filteredItems = remember(allItems, activeFilter, activeSort) {
        val base = when (activeFilter) {
            TaskManagerFilter.ALL -> allItems
            TaskManagerFilter.RECENT -> allItems.filter { it.isRecent }
            TaskManagerFilter.BACKGROUND -> allItems.filter { !it.isRecent }
        }
        when (activeSort) {
            TaskManagerSort.LAST_USED -> base.sortedByDescending { it.lastUsedTimeMs }
            TaskManagerSort.USAGE_TIME -> base.sortedWith(
                compareByDescending<RunningAppProcessItem> { it.foregroundTimeMs }
                    .thenByDescending { it.lastUsedTimeMs }
            )
        }
    }
    val maxForegroundMs = remember(filteredItems) {
        filteredItems.maxOfOrNull { it.foregroundTimeMs }?.coerceAtLeast(1L) ?: 1L
    }
    val visibleItems = if (showAllRows || filteredItems.size <= DEFAULT_VISIBLE_TASK_ROWS) {
        filteredItems
    } else {
        filteredItems.take(DEFAULT_VISIBLE_TASK_ROWS)
    }
    val hiddenCount = (filteredItems.size - visibleItems.size).coerceAtLeast(0)

    val ramColor = when {
        snapshot.ramUsedFraction >= 0.85f -> semantic.heavy
        snapshot.ramUsedFraction >= 0.70f -> semantic.moderate
        else -> MaterialTheme.colorScheme.primary
    }
    val animatedRamFraction by if (ultraLiteMode) {
        androidx.compose.runtime.rememberUpdatedState(snapshot.ramUsedFraction.coerceIn(0f, 1f))
    } else {
        animateFloatAsState(
            targetValue = snapshot.ramUsedFraction.coerceIn(0f, 1f),
            animationSpec = tween(260),
            label = "task_mgr_ram_progress"
        )
    }
    val ownRamBytes = if (taskState.ownRamBytes > 0L) taskState.ownRamBytes else snapshot.appRamBytes

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Section Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.task_mgr_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (taskState.hasPermission && allItems.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(50.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                        ) {
                            Text(
                                text = stringResource(R.string.task_mgr_count_badge, activeBgCount),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.task_mgr_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { showInfoNote = !showInfoNote },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("task_mgr_info_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = stringResource(R.string.task_mgr_info_cd),
                        tint = if (showInfoNote) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !taskState.isScanning && !taskState.isEndingTasks,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("refresh_task_manager_button")
                ) {
                    if (taskState.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.task_mgr_refresh),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Collapsible honest Android RAM note
        AnimatedVisibility(visible = showInfoNote) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.task_mgr_honest_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("task_manager_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.cardBorder),
            tonalElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1) Task Manager Mini Performance Strip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = ramColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.metric_ram_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50.dp),
                            color = ramColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "${(snapshot.ramUsedFraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = ramColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { animatedRamFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50.dp)),
                        color = ramColor,
                        trackColor = semantic.trackBackground,
                        strokeCap = StrokeCap.Round
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MiniRamStatBox(
                            label = stringResource(R.string.task_mgr_stat_used),
                            value = FormatUtils.formatRamMbOrGb(snapshot.usedRamBytes),
                            valueColor = ramColor,
                            modifier = Modifier.weight(1f)
                        )
                        MiniRamStatBox(
                            label = stringResource(R.string.task_mgr_stat_free),
                            value = FormatUtils.formatRamMbOrGb(snapshot.availableRamBytes),
                            valueColor = semantic.healthy,
                            modifier = Modifier.weight(1f)
                        )
                        MiniRamStatBox(
                            label = stringResource(R.string.task_mgr_stat_self),
                            value = FormatUtils.formatBytes(ownRamBytes),
                            valueColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Live session freed banner
                if (taskState.sessionFreedRamBytes > 0L) {
                    HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.7f))
                    Surface(
                        color = semantic.healthyContainer.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = semantic.healthy,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.task_mgr_session_freed_fmt,
                                    FormatUtils.formatBytes(taskState.sessionFreedRamBytes)
                                ),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = semantic.healthy
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.7f))

                // 2) Always-visible own process row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.size(40.dp)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Eco,
                                    contentDescription = stringResource(R.string.app_name),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(semantic.healthy)
                                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.task_mgr_own_badge),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = FormatUtils.formatBytes(ownRamBytes),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.task_mgr_status_running),
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.healthy
                        )
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.7f))

                // 3) Active apps list
                when {
                    !taskState.hasPermission -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Security,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.task_mgr_perm_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenUsageAccess,
                                shape = RoundedCornerShape(50.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("task_mgr_grant_usage_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(text = stringResource(R.string.app_cache_perm_action))
                            }
                        }
                    }

                    taskState.isScanning && allItems.isEmpty() -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.action_scanning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    allItems.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.task_mgr_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }

                    else -> {
                        // Filter chips + Sort toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TaskFilterChip(
                                    label = stringResource(R.string.task_mgr_filter_all, allItems.size),
                                    selected = activeFilter == TaskManagerFilter.ALL,
                                    onClick = { activeFilter = TaskManagerFilter.ALL },
                                    testTag = "task_filter_all"
                                )
                                TaskFilterChip(
                                    label = stringResource(R.string.task_mgr_filter_recent, recentCount),
                                    selected = activeFilter == TaskManagerFilter.RECENT,
                                    onClick = { activeFilter = TaskManagerFilter.RECENT },
                                    testTag = "task_filter_recent"
                                )
                                TaskFilterChip(
                                    label = stringResource(R.string.task_mgr_filter_bg, bgCount),
                                    selected = activeFilter == TaskManagerFilter.BACKGROUND,
                                    onClick = { activeFilter = TaskManagerFilter.BACKGROUND },
                                    testTag = "task_filter_bg"
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(50.dp))
                                    .clickable {
                                        activeSort = if (activeSort == TaskManagerSort.LAST_USED) {
                                            TaskManagerSort.USAGE_TIME
                                        } else {
                                            TaskManagerSort.LAST_USED
                                        }
                                    }
                                    .testTag("task_sort_toggle"),
                                shape = RoundedCornerShape(50.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, semantic.cardBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Sort,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stringResource(
                                            if (activeSort == TaskManagerSort.LAST_USED) {
                                                R.string.task_mgr_sort_recent
                                            } else {
                                                R.string.task_mgr_sort_usage
                                            }
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.7f))

                        if (visibleItems.isEmpty()) {
                            Text(
                                text = stringResource(R.string.task_mgr_empty_filter),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        } else {
                            visibleItems.forEachIndexed { idx, item ->
                                val cacheBytes = appCacheByPackage[item.packageName] ?: item.cacheBytesHint
                                val isExpanded = expandedPkg == item.packageName
                                val isEndingThis = taskState.endingPackageName == item.packageName
                                val usageRatio = (item.foregroundTimeMs.toFloat() / maxForegroundMs.toFloat())
                                    .coerceIn(0f, 1f)

                                TaskManagerAppRow(
                                    item = item,
                                    cacheBytes = cacheBytes,
                                    usageRatio = usageRatio,
                                    isExpanded = isExpanded,
                                    isEnding = isEndingThis,
                                    ultraLiteMode = ultraLiteMode,
                                    onToggleExpand = {
                                        expandedPkg = if (isExpanded) null else item.packageName
                                    },
                                    onEndTask = { onEndTask(item.packageName, item.appLabel) },
                                    onOpenForceStop = { onOpenForceStop(item.packageName) }
                                )
                                if (idx < visibleItems.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.75.dp,
                                        color = semantic.cardBorder.copy(alpha = 0.6f)
                                    )
                                }
                            }

                            if (hiddenCount > 0 || (showAllRows && filteredItems.size > DEFAULT_VISIBLE_TASK_ROWS)) {
                                HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.6f))
                                TextButton(
                                    onClick = { showAllRows = !showAllRows },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("task_mgr_show_more_button")
                                ) {
                                    Icon(
                                        imageVector = if (showAllRows) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (showAllRows) {
                                            stringResource(R.string.task_mgr_show_less)
                                        } else {
                                            stringResource(R.string.task_mgr_show_more, hiddenCount)
                                        },
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.75.dp, color = semantic.cardBorder.copy(alpha = 0.7f))

                        // Bottom primary End All CTA
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Button(
                                onClick = onEndAllTasks,
                                enabled = activeBgCount > 0 && !taskState.isEndingTasks,
                                shape = RoundedCornerShape(50.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = semantic.heavy,
                                    contentColor = MaterialTheme.colorScheme.surface
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("task_mgr_end_all_button")
                            ) {
                                if (taskState.isEndingTasks && taskState.endingPackageName == null) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.surface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.task_mgr_ending_all),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (activeBgCount > 0) {
                                            stringResource(R.string.task_mgr_end_all, activeBgCount)
                                        } else {
                                            stringResource(R.string.task_mgr_all_stopped)
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniRamStatBox(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TaskFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val semantic = TinhGonTheme.semantic
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(50.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else semantic.cardBorder
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskManagerAppRow(
    item: RunningAppProcessItem,
    cacheBytes: Long,
    usageRatio: Float,
    isExpanded: Boolean,
    isEnding: Boolean,
    ultraLiteMode: Boolean,
    onToggleExpand: () -> Unit,
    onEndTask: () -> Unit,
    onOpenForceStop: () -> Unit
) {
    val semantic = TinhGonTheme.semantic
    val appIcon by rememberAppIconBitmap(item.packageName)

    val statusText = when {
        item.isStoppedByUser -> stringResource(R.string.task_mgr_status_stopped)
        item.isRecent -> stringResource(R.string.task_mgr_status_recent)
        else -> stringResource(R.string.task_mgr_status_bg)
    }
    val statusColor = when {
        item.isStoppedByUser -> semantic.healthy
        item.isRecent -> semantic.moderate
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val fgMinutes = (item.foregroundTimeMs / 60_000L).toInt()
    val lastUsedCompact = FormatUtils.formatRelativeTimeCompactVi(item.lastUsedTimeMs)
    val usageCompact = if (fgMinutes >= 1) {
        stringResource(R.string.task_mgr_fg_used_fmt, FormatUtils.formatDurationCompactVi(fgMinutes))
    } else {
        null
    }
    val cacheCompact = if (cacheBytes >= 1024L * 1024L) {
        stringResource(R.string.task_mgr_cache_short_fmt, FormatUtils.formatCleanSizeVi(cacheBytes))
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand)
            .testTag("task_row_${item.packageName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App icon with corner status dot
            Box(modifier = Modifier.size(40.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val bmp = appIcon
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = item.appLabel,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = item.appLabel,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Line 1: App title + subtle chevron
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.appLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Line 2: Wrapping compact pills so nothing gets cut off on small screens
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TaskMetaPill(
                        text = statusText,
                        textColor = statusColor,
                        containerColor = statusColor.copy(alpha = 0.14f)
                    )
                    TaskMetaPill(
                        text = lastUsedCompact,
                        textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    )
                    if (usageCompact != null) {
                        TaskMetaPill(
                            text = usageCompact,
                            textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    if (cacheCompact != null) {
                        TaskMetaPill(
                            text = cacheCompact,
                            textColor = MaterialTheme.colorScheme.primary,
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        )
                    }
                }

                // Honest relative foreground activity micro-bar
                if (item.foregroundTimeMs >= 60_000L && !item.isStoppedByUser) {
                    LinearProgressIndicator(
                        progress = { usageRatio.coerceIn(0.06f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .padding(top = 2.dp)
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(50.dp)),
                        color = statusColor.copy(alpha = 0.8f),
                        trackColor = semantic.trackBackground,
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            FilledTonalButton(
                onClick = onEndTask,
                enabled = !item.isStoppedByUser && !isEnding,
                shape = RoundedCornerShape(50.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("end_task_${item.packageName}")
            ) {
                when {
                    isEnding -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                    item.isStoppedByUser -> Text(
                        text = stringResource(R.string.action_done),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    else -> Text(
                        text = stringResource(R.string.task_mgr_end_task),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }

        // Expandable inline quick-action tray
        val actionTray: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenForceStop,
                    shape = RoundedCornerShape(50.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("force_stop_${item.packageName}")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.task_mgr_force_stop_action),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (cacheBytes >= 512L * 1024L) {
                    FilledTonalButton(
                        onClick = onOpenForceStop,
                        shape = RoundedCornerShape(50.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("task_cache_shortcut_${item.packageName}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cached,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                R.string.task_mgr_view_cache_action,
                                FormatUtils.formatCleanSizeVi(cacheBytes)
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (ultraLiteMode) {
            if (isExpanded) actionTray()
        } else {
            AnimatedVisibility(visible = isExpanded) { actionTray() }
        }
    }
}

@Composable
private fun TaskMetaPill(
    text: String,
    textColor: Color,
    containerColor: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
