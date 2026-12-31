package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BatteryConfidence
import com.example.model.BatteryTelemetry
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme

private val PRESET_DESIGN_CAPACITIES = listOf(3000, 4000, 4500, 5000, 6000)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatteryHealthCard(
    battery: BatteryTelemetry,
    onSaveDesignCapacityMah: (Int?) -> Unit,
    onResetCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    var showEditDialog by remember { mutableStateOf(false) }

    val (confidenceRes, confColor, confContainer) = when (battery.healthConfidence) {
        BatteryConfidence.HIGH -> Triple(
            R.string.battery_confidence_high,
            semantic.healthy,
            semantic.healthyContainer
        )
        BatteryConfidence.MEDIUM -> Triple(
            R.string.battery_confidence_medium,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer
        )
        BatteryConfidence.LOW -> Triple(
            R.string.battery_confidence_low,
            semantic.moderate,
            semantic.moderateContainer
        )
        BatteryConfidence.NONE -> Triple(
            R.string.battery_confidence_none,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
    }

    val healthAccent = when {
        battery.estimatedHealthPercent == null -> MaterialTheme.colorScheme.onSurfaceVariant
        battery.estimatedHealthPercent >= 85 -> semantic.healthy
        battery.estimatedHealthPercent >= 70 -> semantic.moderate
        else -> semantic.heavy
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("battery_health_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.cardBorder),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row with title + confidence badge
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
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.healthyContainer,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.HealthAndSafety,
                            contentDescription = null,
                            tint = semantic.healthy,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.battery_health_card_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50.dp),
                    color = confContainer
                ) {
                    Text(
                        text = stringResource(confidenceRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = confColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Health % & Wear % side-by-side summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.battery_health_score_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = battery.estimatedHealthPercent?.let { "~$it%" } ?: "--",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold
                            ),
                            color = healthAccent,
                            maxLines = 1
                        )
                    }
                }
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.battery_wear_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = battery.estimatedWearPercent?.let { "~$it%" } ?: "--",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold
                            ),
                            color = if ((battery.estimatedWearPercent ?: 0) >= 20) semantic.heavy else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            if (battery.estimatedHealthPercent != null) {
                LinearProgressIndicator(
                    progress = { (battery.estimatedHealthPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(50.dp)),
                    color = healthAccent,
                    trackColor = semantic.trackBackground,
                    strokeCap = StrokeCap.Round
                )
            }

            // Source + capacity summary
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (battery.capacitySourceLabel.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.battery_source_fmt, battery.capacitySourceLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val capCompare = buildString {
                    append(battery.estimatedFullCapacityMah?.let { "$it mAh" } ?: "--")
                    append(" / ")
                    append(battery.maxDesignCapacityMah?.let { "$it mAh" } ?: "--")
                    if (battery.isDesignCapacityCustom) {
                        append(" (${stringResource(R.string.battery_design_custom_tag)})")
                    }
                }
                Text(
                    text = stringResource(R.string.battery_est_design_fmt, capCompare),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (battery.calibratedSessionCount > 0) {
                        stringResource(R.string.battery_calibration_sessions_fmt, battery.calibratedSessionCount)
                    } else {
                        stringResource(R.string.battery_calibration_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Dual-cell mismatch alert banner
            if (battery.dualCellSuspected) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = semantic.moderateContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = semantic.moderate,
                            modifier = Modifier
                                .size(18.dp)
                                .padding(top = 1.dp)
                        )
                        Text(
                            text = stringResource(R.string.battery_dual_cell_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Action chips: Edit Design Capacity + Reset Calibration
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { showEditDialog = true },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("edit_design_capacity_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.battery_design_edit_btn))
                }
                if (battery.calibratedSessionCount > 0) {
                    TextButton(
                        onClick = onResetCalibration,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("reset_calibration_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.battery_calibration_reset_btn))
                    }
                }
            }
        }
    }

    if (showEditDialog) {
        DesignCapacityDialog(
            currentCustomMah = if (battery.isDesignCapacityCustom) battery.maxDesignCapacityMah else null,
            autoDetectedMah = battery.autoDetectedDesignCapacityMah,
            onDismiss = { showEditDialog = false },
            onSave = { value ->
                onSaveDesignCapacityMah(value)
                showEditDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesignCapacityDialog(
    currentCustomMah: Int?,
    autoDetectedMah: Int?,
    onDismiss: () -> Unit,
    onSave: (Int?) -> Unit
) {
    var inputText by remember(currentCustomMah, autoDetectedMah) {
        mutableStateOf((currentCustomMah ?: autoDetectedMah)?.toString().orEmpty())
    }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.battery_design_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.battery_design_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw ->
                        inputText = raw.filter { it.isDigit() }.take(5)
                        showError = false
                    },
                    label = { Text(stringResource(R.string.battery_design_dialog_hint)) },
                    suffix = { Text("mAh") },
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.battery_design_dialog_invalid)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("design_capacity_input")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PRESET_DESIGN_CAPACITIES.forEach { preset ->
                        val selected = inputText == preset.toString()
                        Surface(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    inputText = preset.toString()
                                    showError = false
                                },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = "$preset",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsed = inputText.toIntOrNull()
                    if (parsed != null && parsed in 800..25_000) {
                        onSave(parsed)
                    } else {
                        showError = true
                    }
                },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("design_capacity_save_button")
            ) {
                Text(stringResource(R.string.battery_design_dialog_save))
            }
        },
        dismissButton = {
            Row {
                if (currentCustomMah != null) {
                    TextButton(
                        onClick = { onSave(null) },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text(stringResource(R.string.battery_design_dialog_auto))
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(stringResource(R.string.battery_design_dialog_cancel))
                }
            }
        }
    )
}
