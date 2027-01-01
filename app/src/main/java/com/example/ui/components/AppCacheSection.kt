package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FormatUtils
import com.example.model.AppCacheFilter
import com.example.model.AppCacheItem
import com.example.model.AppCacheScanState
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme

/**
 * Play-Policy & Creator-Program compliant per-app cache list:
 * - Reads real cacheBytes via StorageStatsManager once the user grants Usage Access.
 * - Loads real app icons lazily off the main thread at 96x96px (never cached in ViewModel).
 * - Offers a guided 1-tap queue opening Android's App Info screen sequentially.
 */
@Composable
fun AppCacheSection(
    appCacheState: AppCacheScanState,
    selectedPackages: Set<String>,
    pendingQueue: List<String>,
    activeFilter: AppCacheFilter = AppCacheFilter.ALL,
    sessionCacheFreedBytes: Long = 0L,
    onSelectFilter: (AppCacheFilter) -> Unit = {},
    onToggleSelectAll: () -> Unit = {},
    onOpenUsageAccess: () -> Unit,
    onOpenSystemStorage: () -> Unit = {},
    onRescan: () -> Unit,
    onTogglePackage: (String) -> Unit,
    onStartQueue: () -> Unit,
    onOpenNextInQueue: () -> Unit,
    onCancelQueue: () -> Unit = {},
    onOpenSingleApp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    var showAllApps by remember { mutableStateOf(false) }
    val filteredItems = remember(appCacheState.items, activeFilter) {
        appCacheState.items.filter { it.cacheBytes >= activeFilter.minBytes }
    }
    val visibleItems = if (showAllApps || filteredItems.size <= DEFAULT_VISIBLE_APP_CACHE_ROWS) {
        filteredItems
    } else {
        filteredItems.take(DEFAULT_VISIBLE_APP_CACHE_ROWS)
    }
    val hiddenCount = (filteredItems.size - visibleItems.size).coerceAtLeast(0)
    val totalCacheBytes = filteredItems.sumOf { it.cacheBytes }
    val selectedItems = filteredItems.filter { it.packageName in selectedPackages }
    val selectedCount = selectedItems.size
    val allVisibleSelected = filteredItems.isNotEmpty() && selectedCount == filteredItems.size
    val nextQueuedPkg = pendingQueue.firstOrNull()
    val nextQueuedLabel = nextQueuedPkg?.let { pkg ->
        appCacheState.items.firstOrNull { it.packageName == pkg }?.appLabel ?: pkg
    }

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
                Text(
                    text = stringResource(R.string.app_cache_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (appCacheState.hasPermission && appCacheState.items.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.app_cache_total_fmt,
                            FormatUtils.formatCleanSizeVi(totalCacheBytes),
                            filteredItems.size
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(R.string.app_cache_section_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (appCacheState.hasPermission && appCacheState.isSupportedApi) {
                IconButton(
                    onClick = onRescan,
                    enabled = !appCacheState.isScanning,
                    modifier = Modifier.testTag("rescan_app_cache_button")
                ) {
                    if (appCacheState.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.app_cache_rescan),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Main Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_cache_section_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.cardBorder),
            tonalElevation = 0.dp
        ) {
            when {
                !appCacheState.isSupportedApi -> {
                    Text(
                        text = stringResource(R.string.app_cache_unsupported),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                !appCacheState.hasPermission -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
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
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.app_cache_perm_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(
                            text = stringResource(R.string.app_cache_perm_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = onOpenUsageAccess,
                            shape = RoundedCornerShape(50.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_usage_access_button")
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

                appCacheState.isScanning && appCacheState.items.isEmpty() -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = stringResource(R.string.app_cache_scanning),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                appCacheState.items.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.app_cache_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                else -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Session cleared feedback pill
                        if (sessionCacheFreedBytes > 0L) {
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
                                            R.string.app_cache_session_freed_fmt,
                                            FormatUtils.formatCleanSizeVi(sessionCacheFreedBytes)
                                        ),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = semantic.healthy
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = semantic.cardBorder.copy(alpha = 0.7f)
                            )
                        }

                        // Filter chips + Select All toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CacheFilterChip(
                                    label = stringResource(R.string.app_cache_filter_all),
                                    selected = activeFilter == AppCacheFilter.ALL,
                                    onClick = { onSelectFilter(AppCacheFilter.ALL) },
                                    testTag = "cache_filter_all"
                                )
                                CacheFilterChip(
                                    label = stringResource(R.string.app_cache_filter_10),
                                    selected = activeFilter == AppCacheFilter.OVER_10MB,
                                    onClick = { onSelectFilter(AppCacheFilter.OVER_10MB) },
                                    testTag = "cache_filter_10mb"
                                )
                                CacheFilterChip(
                                    label = stringResource(R.string.app_cache_filter_50),
                                    selected = activeFilter == AppCacheFilter.OVER_50MB,
                                    onClick = { onSelectFilter(AppCacheFilter.OVER_50MB) },
                                    testTag = "cache_filter_50mb"
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            TextButton(
                                onClick = onToggleSelectAll,
                                enabled = visibleItems.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("cache_select_all_button")
                            ) {
                                Text(
                                    text = stringResource(
                                        if (allVisibleSelected) R.string.app_cache_unselect_all else R.string.app_cache_select_all
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                        }
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = semantic.cardBorder.copy(alpha = 0.7f)
                        )

                        // Active queue continuation banner
                        if (nextQueuedLabel != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(top = 4.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.app_cache_queue_next_fmt, nextQueuedLabel),
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = stringResource(R.string.app_cache_queue_step_hint),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                            )
                                        }
                                        IconButton(
                                            onClick = onCancelQueue,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("cancel_app_cache_queue_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = stringResource(R.string.app_cache_queue_stop),
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = onOpenNextInQueue,
                                        shape = RoundedCornerShape(50.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 8.dp)
                                            .height(48.dp)
                                            .testTag("app_cache_next_queue_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.app_cache_queue_open_next, pendingQueue.size),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = semantic.cardBorder.copy(alpha = 0.7f)
                            )
                        }

                        if (filteredItems.isEmpty()) {
                            Text(
                                text = stringResource(R.string.app_cache_empty_filter),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        } else {
                            visibleItems.forEachIndexed { index, item ->
                                val checked = item.packageName in selectedPackages
                                AppCacheRow(
                                    item = item,
                                    checked = checked,
                                    onToggle = { onTogglePackage(item.packageName) },
                                    onOpenSingle = { onOpenSingleApp(item.packageName) }
                                )
                                if (index < visibleItems.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 20.dp),
                                        thickness = 0.75.dp,
                                        color = semantic.cardBorder.copy(alpha = 0.6f)
                                    )
                                }
                            }

                            if (hiddenCount > 0 || (showAllApps && filteredItems.size > DEFAULT_VISIBLE_APP_CACHE_ROWS)) {
                                HorizontalDivider(
                                    thickness = 0.75.dp,
                                    color = semantic.cardBorder.copy(alpha = 0.6f)
                                )
                                TextButton(
                                    onClick = { showAllApps = !showAllApps },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("app_cache_show_more_button")
                                ) {
                                    Icon(
                                        imageVector = if (showAllApps) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (showAllApps) {
                                            stringResource(R.string.task_mgr_show_less)
                                        } else {
                                            stringResource(R.string.task_mgr_show_more, hiddenCount)
                                        },
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }

                        // Compliant cache queue & system storage actions (compact layout)
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = semantic.cardBorder.copy(alpha = 0.7f)
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = onStartQueue,
                                enabled = selectedCount > 0,
                                shape = RoundedCornerShape(50.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("start_app_cache_queue_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.app_cache_queue_button, selectedCount),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.app_cache_queue_step_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onOpenSystemStorage,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("open_system_storage_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Storage,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.shortcut_storage_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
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
private fun AppCacheRow(
    item: AppCacheItem,
    checked: Boolean,
    onToggle: () -> Unit,
    onOpenSingle: () -> Unit
) {
    val selectCd = stringResource(R.string.clean_cd_toggle_select)
    val openCd = stringResource(R.string.app_cache_open_single)
    val appIcon by rememberAppIconBitmap(item.packageName)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .testTag("app_cache_row_${item.packageName}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                val bmp = appIcon
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = item.appLabel,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = item.appLabel,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.appLabel,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.clean_item_action_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        Text(
            text = FormatUtils.formatCleanSizeVi(item.cacheBytes),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = JetBrainsMono,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (checked) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1
        )

        IconButton(
            onClick = onOpenSingle,
            modifier = Modifier
                .size(48.dp)
                .testTag("app_cache_open_${item.packageName}")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = "$openCd: ${item.appLabel}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggle)
                .semantics { contentDescription = "$selectCd: ${item.appLabel}" },
            contentAlignment = Alignment.Center
        ) {
            AppCacheCheckCircle(checked = checked)
        }
    }
}

@Composable
private fun AppCacheCheckCircle(checked: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .then(
                if (checked) {
                    Modifier.background(primary)
                } else {
                    Modifier.border(width = 1.6.dp, color = outlineColor, shape = CircleShape)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = onPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun CacheFilterChip(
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
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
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

private const val DEFAULT_VISIBLE_APP_CACHE_ROWS = 6
