package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.FormatUtils
import com.example.data.SystemPreferences
import com.example.model.AppPreferences
import com.example.model.DisplayRefreshInfo
import com.example.model.RefreshHudPosition
import com.example.model.SystemSnapshot
import com.example.model.ThemeMode
import com.example.ui.components.refreshHudPositionLabel
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme
import kotlin.math.roundToInt

private enum class AlertPermissionTarget {
    SMART_ALERTS,
    CHARGE_ALERT,
    WEAK_CHARGER
}

@Composable
fun SettingsScreen(
    snapshot: SystemSnapshot,
    preferences: AppPreferences,
    refreshInfo: DisplayRefreshInfo,
    onToggleUltraLite: (Boolean) -> Unit,
    onToggleAutoTrim: (Boolean) -> Unit,
    onToggleRefreshRateHud: (Boolean) -> Unit,
    onSelectRefreshRateHudPosition: (RefreshHudPosition) -> Unit,
    onToggleSmartAlerts: (Boolean) -> Unit,
    onToggleChargeAlert: (Boolean) -> Unit,
    onSelectChargeTarget: (Int) -> Unit,
    onToggleWeakChargerAlert: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    val context = LocalContext.current
    val deniedMessage = stringResource(R.string.settings_smart_alerts_denied)
    var pendingTarget by remember { mutableStateOf<AlertPermissionTarget?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val target = pendingTarget
        pendingTarget = null
        if (granted) {
            when (target) {
                AlertPermissionTarget.SMART_ALERTS -> onToggleSmartAlerts(true)
                AlertPermissionTarget.CHARGE_ALERT -> onToggleChargeAlert(true)
                AlertPermissionTarget.WEAK_CHARGER -> onToggleWeakChargerAlert(true)
                null -> Unit
            }
        } else {
            onShowMessage(deniedMessage)
        }
    }

    val requestOrToggle: (AlertPermissionTarget, Boolean, (Boolean) -> Unit) -> Unit =
        { target, nextEnabled, action ->
            if (!nextEnabled) {
                action(false)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingTarget = target
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                action(true)
            }
        }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "settings_header") {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // Performance toggles (Ultra-Lite mode for 1GB RAM)
        item(key = "perf_section") {
            Text(
                text = stringResource(R.string.settings_section_perf),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SwitchSettingRow(
                        icon = Icons.Rounded.Bolt,
                        title = stringResource(R.string.settings_ultra_lite_title),
                        description = stringResource(R.string.settings_ultra_lite_desc),
                        checked = preferences.ultraLiteMode,
                        onCheckedChange = onToggleUltraLite,
                        testTag = "ultra_lite_switch"
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = semantic.cardBorder
                    )
                    SwitchSettingRow(
                        icon = Icons.Rounded.AutoDelete,
                        title = stringResource(R.string.settings_auto_trim_title),
                        description = stringResource(R.string.settings_auto_trim_desc),
                        checked = preferences.autoTrimCacheOnLaunch,
                        onCheckedChange = onToggleAutoTrim,
                        testTag = "auto_trim_switch"
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = semantic.cardBorder
                    )
                    SwitchSettingRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = stringResource(R.string.settings_smart_alerts_title),
                        description = stringResource(R.string.settings_smart_alerts_desc),
                        checked = preferences.smartAlertsEnabled,
                        onCheckedChange = {
                            requestOrToggle(AlertPermissionTarget.SMART_ALERTS, it, onToggleSmartAlerts)
                        },
                        testTag = "smart_alerts_switch"
                    )
                }
            }
        }

        // Display & Refresh Rate HUD
        item(key = "display_refresh_section") {
            val currentHzInt = refreshInfo.currentHz.roundToInt().coerceAtLeast(1)
            Text(
                text = stringResource(R.string.settings_section_display_refresh),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SwitchSettingRow(
                        icon = Icons.Rounded.DisplaySettings,
                        title = stringResource(R.string.settings_refresh_hud_title),
                        description = stringResource(R.string.settings_refresh_hud_desc, currentHzInt),
                        checked = preferences.showRefreshRateHud,
                        onCheckedChange = onToggleRefreshRateHud,
                        testTag = "refresh_rate_hud_switch"
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_refresh_hud_position),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HudCornerOptionChip(
                                position = RefreshHudPosition.TOP_LEFT,
                                selected = preferences.refreshRateHudPosition == RefreshHudPosition.TOP_LEFT,
                                onClick = { onSelectRefreshRateHudPosition(RefreshHudPosition.TOP_LEFT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_pos_top_left")
                            )
                            HudCornerOptionChip(
                                position = RefreshHudPosition.TOP_RIGHT,
                                selected = preferences.refreshRateHudPosition == RefreshHudPosition.TOP_RIGHT,
                                onClick = { onSelectRefreshRateHudPosition(RefreshHudPosition.TOP_RIGHT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_pos_top_right")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HudCornerOptionChip(
                                position = RefreshHudPosition.BOTTOM_LEFT,
                                selected = preferences.refreshRateHudPosition == RefreshHudPosition.BOTTOM_LEFT,
                                onClick = { onSelectRefreshRateHudPosition(RefreshHudPosition.BOTTOM_LEFT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_pos_bottom_left")
                            )
                            HudCornerOptionChip(
                                position = RefreshHudPosition.BOTTOM_RIGHT,
                                selected = preferences.refreshRateHudPosition == RefreshHudPosition.BOTTOM_RIGHT,
                                onClick = { onSelectRefreshRateHudPosition(RefreshHudPosition.BOTTOM_RIGHT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_pos_bottom_right")
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_refresh_hud_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Battery & Charge Alerts (#5)
        item(key = "battery_alerts_section") {
            Text(
                text = stringResource(R.string.settings_section_battery_alerts),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SwitchSettingRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = stringResource(R.string.settings_charge_alert_title),
                        description = stringResource(
                            R.string.settings_charge_alert_desc,
                            preferences.chargeAlertTargetPercent
                        ),
                        checked = preferences.chargeAlertEnabled,
                        onCheckedChange = {
                            requestOrToggle(AlertPermissionTarget.CHARGE_ALERT, it, onToggleChargeAlert)
                        },
                        testTag = "charge_alert_switch"
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 50.dp, end = 16.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_charge_target_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SystemPreferences.SUPPORTED_CHARGE_TARGETS.forEach { target ->
                                ThemeOptionChip(
                                    label = "$target%",
                                    selected = preferences.chargeAlertTargetPercent == target,
                                    onClick = { onSelectChargeTarget(target) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("charge_target_${target}_chip")
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = semantic.cardBorder
                    )
                    SwitchSettingRow(
                        icon = Icons.Rounded.Power,
                        title = stringResource(R.string.settings_weak_charger_title),
                        description = stringResource(R.string.settings_weak_charger_desc),
                        checked = preferences.weakChargerAlertEnabled,
                        onCheckedChange = {
                            requestOrToggle(AlertPermissionTarget.WEAK_CHARGER, it, onToggleWeakChargerAlert)
                        },
                        testTag = "weak_charger_alert_switch"
                    )
                }
            }
        }

        // Theme Selector
        item(key = "theme_section") {
            Text(
                text = stringResource(R.string.settings_theme_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeOptionChip(
                            label = stringResource(R.string.theme_system),
                            selected = preferences.themeMode == ThemeMode.SYSTEM,
                            onClick = { onSelectTheme(ThemeMode.SYSTEM) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_system_button")
                        )
                        ThemeOptionChip(
                            label = stringResource(R.string.theme_light),
                            selected = preferences.themeMode == ThemeMode.LIGHT,
                            onClick = { onSelectTheme(ThemeMode.LIGHT) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_light_button")
                        )
                        ThemeOptionChip(
                            label = stringResource(R.string.theme_dark),
                            selected = preferences.themeMode == ThemeMode.DARK,
                            onClick = { onSelectTheme(ThemeMode.DARK) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_dark_button")
                        )
                    }
                }
            }
        }

        // Recent clean history
        item(key = "history_section") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_history_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (preferences.history.isNotEmpty()) {
                    TextButton(
                        onClick = onClearHistory,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringResource(R.string.action_clear_history))
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                if (preferences.history.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_history_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        preferences.history.forEachIndexed { idx, entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.typeLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = FormatUtils.formatTimestampShort(entry.timestampMs),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    if (entry.bytesFreed > 0L) {
                                        Text(
                                            text = FormatUtils.formatBytes(entry.bytesFreed),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMono,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = semantic.storageAccent
                                        )
                                    }
                                    if (entry.ramDeltaBytes > 0L) {
                                        Text(
                                            text = "+${FormatUtils.formatBytes(entry.ramDeltaBytes)} RAM",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (entry.bytesFreed == 0L && entry.ramDeltaBytes <= 0L) {
                                        Text(
                                            text = "Đã tối ưu",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.healthy
                                        )
                                    }
                                }
                            }
                            if (idx < preferences.history.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = semantic.cardBorder
                                )
                            }
                        }
                    }
                }
            }
        }

        // Device Hardware Info
        item(key = "device_info") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.settings_device_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.cardBorder),
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DeviceInfoRow(stringResource(R.string.device_model), snapshot.deviceModel)
                    DeviceInfoRow(stringResource(R.string.device_android), snapshot.androidVersionLabel)
                    DeviceInfoRow(
                        stringResource(R.string.device_ram_total),
                        FormatUtils.formatRamMbOrGb(snapshot.totalRamBytes)
                    )
                    DeviceInfoRow(
                        stringResource(R.string.device_low_ram_flag),
                        stringResource(if (snapshot.isSystemLowRamFlag) R.string.value_yes else R.string.value_no)
                    )
                    DeviceInfoRow(
                        stringResource(R.string.device_cpu_cores),
                        stringResource(R.string.metric_cores_fmt, snapshot.cpuCores)
                    )
                    DeviceInfoRow(stringResource(R.string.device_cpu_source), snapshot.cpuSource.labelVi)
                    DeviceInfoRow(
                        stringResource(R.string.device_app_footprint),
                        FormatUtils.formatBytes(snapshot.appRamBytes)
                    )
                    Text(
                        text = stringResource(R.string.settings_app_ram_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "settings_bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SwitchSettingRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(8.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun ThemeOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else semantic.cardBorder
        )
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun HudCornerOptionChip(
    position: RefreshHudPosition,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    val accent = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val dotAlignment = when (position) {
        RefreshHudPosition.TOP_LEFT -> Alignment.TopStart
        RefreshHudPosition.TOP_RIGHT -> Alignment.TopEnd
        RefreshHudPosition.BOTTOM_LEFT -> Alignment.BottomStart
        RefreshHudPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
    }

    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else semantic.cardBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .border(
                        width = 1.25.dp,
                        color = accent.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(4.dp)
                    )
                    .padding(2.dp),
                contentAlignment = dotAlignment
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = refreshHudPositionLabel(position),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.9f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFamily = JetBrainsMono
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            modifier = Modifier.weight(1.1f)
        )
    }
}
