package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FormatUtils
import com.example.model.BatteryChargeSession
import com.example.model.BatteryChargeStatus
import com.example.model.BatteryHealthSample
import com.example.model.BatteryHealthState
import com.example.model.BatteryPowerSource
import com.example.model.BatteryTelemetry
import com.example.model.ChargeChartMode
import com.example.model.DisplayRefreshInfo
import com.example.model.MetricSample
import com.example.model.RefreshHudPosition
import com.example.model.SystemSnapshot
import com.example.ui.components.BatteryHealthCard
import com.example.ui.components.ChargeSessionHistoryCard
import com.example.ui.components.ChartBadge
import com.example.ui.components.DisplayRefreshCard
import com.example.ui.components.SparklineChartCard
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme
import kotlin.math.roundToInt

@Composable
fun MonitorScreen(
    snapshot: SystemSnapshot,
    samples: List<MetricSample>,
    refreshInfo: DisplayRefreshInfo,
    refreshHudEnabled: Boolean,
    refreshHudPosition: RefreshHudPosition,
    onToggleRefreshHud: (Boolean) -> Unit,
    batteryHealthHistory: List<BatteryHealthSample> = emptyList(),
    chargeSessions: List<BatteryChargeSession> = emptyList(),
    ultraLiteMode: Boolean = false,
    chargeChartMode: ChargeChartMode,
    onSelectChargeChartMode: (ChargeChartMode) -> Unit,
    onSaveDesignCapacityMah: (Int?) -> Unit,
    onResetBatteryCalibration: () -> Unit,
    onResetCharts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    val ramValues = remember(samples) { samples.map { it.ramPercent } }
    val tempValues = remember(samples) { samples.mapNotNull { it.tempCelsius } }
    val currentValues = remember(samples) { samples.mapNotNull { it.currentMa?.toFloat() } }
    val powerValues = remember(samples) { samples.mapNotNull { it.powerWatts } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header + Reset button
        item(key = "monitor_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.monitor_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.monitor_samples_fmt, samples.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = onResetCharts,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("reset_charts_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.monitor_reset_chart))
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.monitor_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Live Display Refresh Rate Card
        item(key = "display_refresh_card") {
            DisplayRefreshCard(
                refreshInfo = refreshInfo,
                hudEnabled = refreshHudEnabled,
                hudPosition = refreshHudPosition,
                onToggleHud = onToggleRefreshHud
            )
        }

        // RAM Sparkline Chart
        item(key = "ram_chart") {
            SparklineChartCard(
                icon = Icons.Rounded.Memory,
                title = stringResource(R.string.monitor_ram_chart_title),
                values = ramValues,
                unitSuffix = "%",
                accentColor = MaterialTheme.colorScheme.primary,
                accentContainer = MaterialTheme.colorScheme.primaryContainer,
                warningThreshold = 85f,
                warningLabel = stringResource(R.string.monitor_spike_ram),
                minAxisFloor = 0f,
                maxAxisCeil = 100f,
                formatValue = { it.roundToInt().toString() },
                ultraLiteMode = ultraLiteMode,
                modifier = Modifier.testTag("ram_sparkline_card")
            )
        }

        // Temperature Sparkline Chart
        item(key = "temp_chart") {
            SparklineChartCard(
                icon = Icons.Rounded.Thermostat,
                title = stringResource(R.string.monitor_temp_chart_title),
                values = tempValues,
                unitSuffix = "°C",
                accentColor = semantic.moderate,
                accentContainer = semantic.moderateContainer,
                warningThreshold = 40f,
                warningLabel = stringResource(R.string.monitor_spike_temp),
                minAxisFloor = 22f,
                maxAxisCeil = 45f,
                formatValue = { FormatUtils.formatTemp(it).removeSuffix("°C") },
                ultraLiteMode = ultraLiteMode,
                modifier = Modifier.testTag("temp_sparkline_card")
            )
        }

        // Charging Current (mA) / Power (W) Chart (signed: + charging, - discharging)
        item(key = "charge_chart") {
            val isPower = chargeChartMode == ChargeChartMode.POWER_W
            val values = if (isPower) powerValues else currentValues
            val unstableLabel = stringResource(R.string.monitor_charge_unstable)
            val weakLabel = stringResource(R.string.monitor_charge_weak)
            val stableLabel = stringResource(R.string.monitor_charge_stable)
            // Use only the latest contiguous charging streak so plugging in right after discharge never triggers a false spike
            val recentChargingValues = remember(samples, isPower) {
                val streak = samples.takeLastWhile { it.isCharging == true }
                if (isPower) streak.mapNotNull { it.powerWatts }
                else streak.mapNotNull { it.currentMa?.toFloat() }
            }
            val chargeBadge = remember(
                recentChargingValues,
                isPower,
                snapshot.battery.isCharging,
                snapshot.battery.powerSource,
                semantic,
                unstableLabel,
                weakLabel,
                stableLabel
            ) {
                if (!snapshot.battery.isCharging || recentChargingValues.size < 3) return@remember null
                val recent = recentChargingValues.takeLast(8)
                val spread = (recent.maxOrNull() ?: 0f) - (recent.minOrNull() ?: 0f)
                val avg = recent.average().toFloat()
                when {
                    isPower && spread >= 2.5f -> ChartBadge(
                        text = unstableLabel,
                        color = semantic.heavy,
                        containerColor = semantic.heavyContainer,
                        showWarningIcon = true
                    )
                    !isPower && spread >= 500f -> ChartBadge(
                        text = unstableLabel,
                        color = semantic.heavy,
                        containerColor = semantic.heavyContainer,
                        showWarningIcon = true
                    )
                    isPower && snapshot.battery.powerSource == BatteryPowerSource.AC && avg in 0.1f..2.5f -> ChartBadge(
                        text = weakLabel,
                        color = semantic.moderate,
                        containerColor = semantic.moderateContainer,
                        showWarningIcon = true
                    )
                    else -> ChartBadge(
                        text = stableLabel,
                        color = semantic.healthy,
                        containerColor = semantic.healthyContainer,
                        showWarningIcon = false
                    )
                }
            }

            SparklineChartCard(
                icon = Icons.Rounded.ElectricBolt,
                title = stringResource(R.string.monitor_charge_chart_title),
                values = values,
                unitSuffix = if (isPower) " W" else " mA",
                accentColor = if (snapshot.battery.isCharging) semantic.healthy else semantic.cpuAccent,
                accentContainer = if (snapshot.battery.isCharging) semantic.healthyContainer else semantic.cpuContainer,
                warningThreshold = null,
                minAxisFloor = if (isPower) -6f else -600f,
                maxAxisCeil = if (isPower) 15f else 1500f,
                formatValue = { v ->
                    if (isPower) FormatUtils.formatWattsValue(v, signed = true)
                    else {
                        val iv = v.roundToInt()
                        if (iv > 0) "+$iv" else "$iv"
                    }
                },
                emptyHint = stringResource(R.string.monitor_charge_empty),
                customBadge = chargeBadge,
                compareByMagnitudeWhenNegative = true,
                extraControls = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChargeModeChip(
                            label = stringResource(R.string.monitor_mode_ma),
                            selected = !isPower,
                            onClick = { onSelectChargeChartMode(ChargeChartMode.CURRENT_MA) },
                            modifier = Modifier.testTag("charge_mode_ma_chip")
                        )
                        ChargeModeChip(
                            label = stringResource(R.string.monitor_mode_w),
                            selected = isPower,
                            onClick = { onSelectChargeChartMode(ChargeChartMode.POWER_W) },
                            modifier = Modifier.testTag("charge_mode_w_chip")
                        )
                    }
                },
                ultraLiteMode = ultraLiteMode,
                modifier = Modifier.testTag("charge_sparkline_card")
            )
        }

        // Battery & Charging Header
        item(key = "battery_header") {
            Text(
                text = stringResource(R.string.battery_section_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // Battery Hero & 2x2 Voltage/Current/Power/Temp Grid
        item(key = "battery_card") {
            BatteryDetailCard(battery = snapshot.battery)
        }

        // Battery Health, Wear %, Confidence & Manual Design Capacity Calibration Card
        item(key = "battery_health_card") {
            BatteryHealthCard(
                battery = snapshot.battery,
                onSaveDesignCapacityMah = onSaveDesignCapacityMah,
                onResetCalibration = onResetBatteryCalibration
            )
        }

        // Charge Session History & Peak Charge Speed (W / mA)
        item(key = "charge_session_history") {
            ChargeSessionHistoryCard(
                sessions = chargeSessions,
                activeSession = snapshot.battery.activeChargeSession,
                isCharging = snapshot.battery.status == BatteryChargeStatus.CHARGING
            )
        }

        // Daily Battery Health History Trend Chart (max 30 days)
        item(key = "battery_health_history_chart") {
            val usePercent = remember(batteryHealthHistory) {
                batteryHealthHistory.any { it.healthPercent != null }
            }
            val historyValues = remember(batteryHealthHistory, usePercent) {
                if (usePercent) {
                    batteryHealthHistory.mapNotNull { it.healthPercent?.toFloat() }
                } else {
                    batteryHealthHistory.map { it.estimatedFullMah.toFloat() }
                }
            }
            val daysLabel = stringResource(R.string.monitor_health_days_fmt, batteryHealthHistory.size)
            val healthBadge = if (batteryHealthHistory.isNotEmpty()) {
                ChartBadge(
                    text = daysLabel,
                    color = semantic.healthy,
                    containerColor = semantic.healthyContainer,
                    showWarningIcon = false
                )
            } else {
                null
            }
            SparklineChartCard(
                icon = Icons.Rounded.HealthAndSafety,
                title = stringResource(R.string.monitor_health_history_title),
                values = historyValues,
                unitSuffix = if (usePercent) "%" else " mAh",
                accentColor = semantic.healthy,
                accentContainer = semantic.healthyContainer,
                warningThreshold = null,
                minAxisFloor = if (usePercent) 60f else 1500f,
                maxAxisCeil = if (usePercent) 100f else 5000f,
                formatValue = { it.roundToInt().toString() },
                emptyHint = stringResource(R.string.monitor_health_history_empty),
                customBadge = healthBadge,
                ultraLiteMode = ultraLiteMode,
                modifier = Modifier.testTag("battery_health_history_card")
            )
        }

        item(key = "monitor_bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun BatteryDetailCard(battery: BatteryTelemetry) {
    val semantic = TinhGonTheme.semantic

    val statusRes = when (battery.status) {
        BatteryChargeStatus.CHARGING -> R.string.battery_status_charging
        BatteryChargeStatus.DISCHARGING -> R.string.battery_status_discharging
        BatteryChargeStatus.FULL -> R.string.battery_status_full
        BatteryChargeStatus.NOT_CHARGING -> R.string.battery_status_not_charging
        BatteryChargeStatus.UNKNOWN -> R.string.battery_status_unknown
    }
    val sourceRes = when (battery.powerSource) {
        BatteryPowerSource.AC -> R.string.battery_source_ac
        BatteryPowerSource.USB -> R.string.battery_source_usb
        BatteryPowerSource.WIRELESS -> R.string.battery_source_wireless
        BatteryPowerSource.DOCK -> R.string.battery_source_dock
        BatteryPowerSource.BATTERY -> R.string.battery_source_battery
        BatteryPowerSource.UNKNOWN -> R.string.battery_source_unknown
    }
    val healthRes = when (battery.health) {
        BatteryHealthState.GOOD -> R.string.battery_health_good
        BatteryHealthState.OVERHEAT -> R.string.battery_health_overheat
        BatteryHealthState.DEAD -> R.string.battery_health_dead
        BatteryHealthState.OVER_VOLTAGE -> R.string.battery_health_over_voltage
        BatteryHealthState.FAILURE -> R.string.battery_health_failure
        BatteryHealthState.COLD -> R.string.battery_health_cold
        BatteryHealthState.UNKNOWN -> R.string.battery_health_unknown
    }

    val batteryAccent = when {
        battery.status == BatteryChargeStatus.CHARGING -> semantic.healthy
        battery.levelPercent <= 20 -> semantic.heavy
        battery.levelPercent <= 35 -> semantic.moderate
        else -> MaterialTheme.colorScheme.primary
    }
    val batteryContainer = when {
        battery.status == BatteryChargeStatus.CHARGING -> semantic.healthyContainer
        battery.levelPercent <= 20 -> semantic.heavyContainer
        battery.levelPercent <= 35 -> semantic.moderateContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val batteryIcon = when {
        battery.status == BatteryChargeStatus.CHARGING -> Icons.Rounded.BatteryChargingFull
        battery.levelPercent >= 95 -> Icons.Rounded.BatteryFull
        else -> Icons.Rounded.BatteryStd
    }

    val voltageText = FormatUtils.formatVoltageMv(battery.voltageMv)
    val voltageSub = battery.voltageMv?.let { "$it mV" } ?: "Không có dữ liệu"

    val currentText = FormatUtils.formatCurrentMa(battery.currentNowMa)
    val currentSub = when {
        battery.currentNowMa == null -> "Thiết bị chưa hỗ trợ"
        battery.currentSmoothedMa != null -> stringResource(
            R.string.battery_metric_current_smoothed_sub,
            FormatUtils.formatCurrentMa(battery.currentSmoothedMa)
        )
        battery.currentNowMa > 0 -> "Dòng nạp vào"
        else -> "Dòng tiêu thụ ra"
    }

    val powerText = FormatUtils.formatWatts(battery.powerSignedWatts, signed = true)
    val powerSub = when {
        battery.powerSignedWatts == null -> "Cần cảm biến mA"
        battery.powerSmoothedWatts != null -> stringResource(
            R.string.battery_metric_power_smoothed,
            FormatUtils.formatWatts(battery.powerSmoothedWatts, signed = true)
        )
        battery.isCharging -> "Công suất sạc"
        else -> "Công suất xả"
    }

    val tempText = FormatUtils.formatTemp(battery.temperatureCelsius)
    val tempSub = when {
        battery.temperatureCelsius == null -> "Chưa rõ"
        battery.temperatureCelsius >= 42f -> "Nóng"
        battery.temperatureCelsius >= 38f -> "Hơi ấm"
        else -> "Mát / Ổn định"
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Level & Charging Status Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("battery_level_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.cardBorder),
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = batteryContainer,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = batteryIcon,
                                contentDescription = null,
                                tint = batteryAccent,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${battery.levelPercent}%",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            Text(
                                text = stringResource(statusRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = batteryAccent,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        shape = RoundedCornerShape(50.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = stringResource(sourceRes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                LinearProgressIndicator(
                    progress = { (battery.levelPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(50.dp)),
                    color = batteryAccent,
                    trackColor = semantic.trackBackground,
                    strokeCap = StrokeCap.Round
                )

                val estimateText = when {
                    battery.etaIsStabilizing -> stringResource(R.string.battery_estimate_unavailable)
                    battery.status == BatteryChargeStatus.CHARGING &&
                        battery.estimatedMinutesToFull != null &&
                        battery.estimatedFullAtMs != null ->
                        stringResource(
                            R.string.battery_estimate_to_full,
                            FormatUtils.formatDurationMinutesVi(battery.estimatedMinutesToFull),
                            FormatUtils.formatClockTime(battery.estimatedFullAtMs)
                        )
                    battery.status == BatteryChargeStatus.DISCHARGING && battery.estimatedMinutesRemaining != null ->
                        stringResource(
                            R.string.battery_estimate_remaining,
                            FormatUtils.formatDurationMinutesVi(battery.estimatedMinutesRemaining)
                        )
                    else -> null
                }
                if (estimateText != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("battery_estimate_row")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = batteryAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = estimateText,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (battery.status == BatteryChargeStatus.CHARGING && battery.estimatedMinutesTo80 != null) {
                            Text(
                                text = stringResource(
                                    R.string.battery_estimate_to_80,
                                    FormatUtils.formatDurationMinutesVi(battery.estimatedMinutesTo80)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 22.dp)
                            )
                        }
                        if (battery.status == BatteryChargeStatus.DISCHARGING &&
                            !battery.etaIsStabilizing &&
                            battery.drainPercentPerHour != null
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.battery_estimate_remaining_hint,
                                    FormatUtils.formatPercentPerHour(battery.drainPercentPerHour)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 22.dp)
                            )
                        }
                        if (!battery.etaIsStabilizing && battery.etaSourceLabel.isNotBlank()) {
                            Text(
                                text = battery.etaSourceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                modifier = Modifier.padding(start = 22.dp)
                            )
                        }
                    }
                }

                val activeSession = battery.activeChargeSession
                if (battery.status == BatteryChargeStatus.CHARGING && activeSession != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("active_charge_session_banner"),
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.healthyContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.battery_session_title),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = semantic.healthy
                            )
                            Text(
                                text = stringResource(
                                    R.string.battery_session_summary_fmt,
                                    activeSession.startPercent,
                                    activeSession.currentPercent,
                                    activeSession.deltaPercent,
                                    activeSession.deliveredMah,
                                    activeSession.avgCurrentMa
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (activeSession.peakPowerWatts > 0.1f || activeSession.peakCurrentMa > 0) {
                                val peakDisplay = when {
                                    activeSession.peakPowerWatts > 0.1f && activeSession.peakCurrentMa > 0 ->
                                        "${FormatUtils.formatWattsValue(activeSession.peakPowerWatts)} W (${activeSession.peakCurrentMa} mA)"
                                    activeSession.peakPowerWatts > 0.1f ->
                                        "${FormatUtils.formatWattsValue(activeSession.peakPowerWatts)} W"
                                    else -> "${activeSession.peakCurrentMa} mA"
                                }
                                Text(
                                    text = stringResource(R.string.charge_history_peak_fmt, peakDisplay),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMono,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = semantic.healthy
                                )
                            }
                            if (activeSession.deltaPercent < 15) {
                                Text(
                                    text = stringResource(R.string.battery_session_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2x2 Grid: Voltage, Current, Power, Temp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ElectricalTile(
                icon = Icons.Rounded.ElectricBolt,
                accent = semantic.storageAccent,
                accentContainer = semantic.storageContainer,
                label = stringResource(R.string.battery_metric_voltage),
                value = voltageText,
                subLabel = voltageSub,
                modifier = Modifier.weight(1f)
            )
            ElectricalTile(
                icon = Icons.Rounded.Bolt,
                accent = if ((battery.currentNowMa ?: 0) > 0) semantic.healthy else semantic.moderate,
                accentContainer = if ((battery.currentNowMa ?: 0) > 0) semantic.healthyContainer else semantic.moderateContainer,
                label = stringResource(R.string.battery_metric_current),
                value = currentText,
                subLabel = currentSub,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ElectricalTile(
                icon = Icons.Rounded.Speed,
                accent = semantic.cpuAccent,
                accentContainer = semantic.cpuContainer,
                label = stringResource(R.string.battery_metric_power),
                value = powerText,
                subLabel = powerSub,
                modifier = Modifier.weight(1f)
            )
            ElectricalTile(
                icon = Icons.Rounded.Thermostat,
                accent = if ((battery.temperatureCelsius ?: 0f) >= 40f) semantic.heavy else semantic.healthy,
                accentContainer = if ((battery.temperatureCelsius ?: 0f) >= 40f) semantic.heavyContainer else semantic.healthyContainer,
                label = stringResource(R.string.battery_metric_temp),
                value = tempText,
                subLabel = tempSub,
                modifier = Modifier.weight(1f)
            )
        }

        // Detailed Battery Specs Card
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
                BatterySpecRow(stringResource(R.string.battery_metric_health), stringResource(healthRes))
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(stringResource(R.string.battery_metric_source), stringResource(sourceRes))
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_current_smoothed),
                    FormatUtils.formatCurrentMa(battery.currentSmoothedMa)
                )
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_current_avg_os),
                    FormatUtils.formatCurrentMa(battery.currentAverageMa)
                )
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_capacity),
                    battery.chargeCounterMah?.let { "$it mAh" } ?: "--"
                )
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_max_design),
                    battery.maxDesignCapacityMah?.let { "$it mAh" } ?: "--"
                )
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_full_est),
                    when {
                        battery.estimatedFullCapacityMah != null && battery.estimatedHealthPercent != null ->
                            "${battery.estimatedFullCapacityMah} mAh (~${battery.estimatedHealthPercent}%)"
                        battery.estimatedFullCapacityMah != null ->
                            "${battery.estimatedFullCapacityMah} mAh"
                        else -> "--"
                    }
                )
                HorizontalDivider(color = semantic.cardBorder)
                BatterySpecRow(
                    stringResource(R.string.battery_metric_tech),
                    battery.technology.ifBlank { "--" }
                )
            }
        }

        if (battery.currentNowMa == null || battery.chargeCounterMah == null || battery.maxDesignCapacityMah == null) {
            Text(
                text = stringResource(R.string.battery_current_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun ChargeModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else semantic.cardBorder
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ElectricalTile(
    icon: ImageVector,
    accent: Color,
    accentContainer: Color,
    label: String,
    value: String,
    subLabel: String,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    Surface(
        modifier = modifier,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentContainer,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.padding(6.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BatterySpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}
