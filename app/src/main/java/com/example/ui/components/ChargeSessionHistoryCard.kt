package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FormatUtils
import com.example.model.ActiveChargeSession
import com.example.model.BatteryChargeSession
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.TinhGonTheme

private const val DEFAULT_VISIBLE_CHARGE_SESSIONS = 4

@Composable
fun ChargeSessionHistoryCard(
    sessions: List<BatteryChargeSession>,
    activeSession: ActiveChargeSession?,
    isCharging: Boolean,
    modifier: Modifier = Modifier
) {
    val semantic = TinhGonTheme.semantic
    var expanded by remember { mutableStateOf(false) }

    val orderedSessions = remember(sessions) { sessions.asReversed() }
    val visibleSessions = remember(orderedSessions, expanded) {
        if (expanded) orderedSessions else orderedSessions.take(DEFAULT_VISIBLE_CHARGE_SESSIONS)
    }
    val hiddenCount = (orderedSessions.size - DEFAULT_VISIBLE_CHARGE_SESSIONS).coerceAtLeast(0)
    val bestPeakPower = remember(sessions, activeSession) {
        val histMax = sessions.maxOfOrNull { it.peakPowerWatts } ?: 0f
        maxOf(histMax, activeSession?.peakPowerWatts ?: 0f)
    }
    val bestPeakMa = remember(sessions, activeSession) {
        val histMax = sessions.maxOfOrNull { it.peakCurrentMa } ?: 0
        maxOf(histMax, activeSession?.peakCurrentMa ?: 0)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("charge_session_history_card"),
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
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.healthyContainer,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = semantic.healthy,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.charge_history_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (sessions.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.charge_history_count_fmt, sessions.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (bestPeakPower > 0.1f || bestPeakMa > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50.dp),
                        color = semantic.healthyContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = semantic.healthy,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (bestPeakPower > 0.1f) {
                                    "${FormatUtils.formatWattsValue(bestPeakPower)} W"
                                } else {
                                    "+$bestPeakMa mA"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = semantic.healthy,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (isCharging && activeSession != null && (activeSession.peakPowerWatts > 0.1f || activeSession.peakCurrentMa > 0)) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.charge_history_live_peak_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = formatPeakSpeed(activeSession.peakPowerWatts, activeSession.peakCurrentMa),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMono,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (orderedSessions.isEmpty()) {
                Text(
                    text = stringResource(R.string.charge_history_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                visibleSessions.forEachIndexed { index, session ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = semantic.cardBorder,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    ChargeSessionRow(session = session)
                }

                if (hiddenCount > 0) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("charge_history_show_more_button")
                    ) {
                        Text(
                            text = if (expanded) {
                                stringResource(R.string.charge_history_show_less)
                            } else {
                                stringResource(R.string.charge_history_show_more, hiddenCount)
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChargeSessionRow(session: BatteryChargeSession) {
    val semantic = TinhGonTheme.semantic
    val peakText = formatPeakSpeed(session.peakPowerWatts, session.peakCurrentMa)
    val durationText = if (session.durationMinutes > 0) {
        FormatUtils.formatDurationCompactVi(session.durationMinutes)
    } else {
        "--"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${session.startPercent}% → ${session.endPercent}%",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = semantic.healthyContainer
                ) {
                    Text(
                        text = "+${session.deltaPercent}%",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = semantic.healthy,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        maxLines = 1
                    )
                }
            }
            val avgPart = if (session.avgCurrentMa > 0) {
                stringResource(R.string.charge_history_avg_fmt, session.avgCurrentMa)
            } else {
                ""
            }
            Text(
                text = buildString {
                    append(FormatUtils.formatTimestampShort(session.timestampMs))
                    append(" • ")
                    append(durationText)
                    if (avgPart.isNotEmpty()) {
                        append(" • ")
                        append(avgPart)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (peakText.isNotEmpty()) {
                    stringResource(R.string.charge_history_peak_fmt, peakText)
                } else {
                    "+${session.deliveredMah} mAh"
                },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold
                ),
                color = if (peakText.isNotEmpty()) semantic.healthy else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (peakText.isNotEmpty()) {
                Text(
                    text = "+${session.deliveredMah} mAh",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

private fun formatPeakSpeed(peakPowerWatts: Float, peakCurrentMa: Int): String = when {
    peakPowerWatts > 0.1f && peakCurrentMa > 0 ->
        "${FormatUtils.formatWattsValue(peakPowerWatts)}W (${peakCurrentMa}mA)"
    peakPowerWatts > 0.1f ->
        "${FormatUtils.formatWattsValue(peakPowerWatts)} W"
    peakCurrentMa > 0 ->
        "$peakCurrentMa mA"
    else -> ""
}
