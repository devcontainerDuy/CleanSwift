package com.example.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    private const val KB = 1024L
    private const val MB = KB * 1024L
    private const val GB = MB * 1024L

    // ThreadLocal prevents crashes/corruption when formatters run on IO & Main threads concurrently
    private val timeFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("HH:mm dd/MM", Locale.forLanguageTag("vi-VN"))
    }
    private val clockFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("HH:mm", Locale.forLanguageTag("vi-VN"))
    }

    private fun oneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)
    private fun twoDecimals(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= GB -> "${oneDecimal(safe.toDouble() / GB)} GB"
            safe >= MB -> {
                val mb = safe.toDouble() / MB
                if (mb >= 100.0) "${mb.toInt()} MB" else "${oneDecimal(mb)} MB"
            }
            safe >= KB -> "${safe / KB} KB"
            else -> "$safe B"
        }
    }

    fun formatCleanSizeVi(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe == 0L -> "0,00B"
            safe >= GB -> "${oneDecimal(safe.toDouble() / GB).replace('.', ',')}GB"
            safe >= MB -> {
                val mb = safe.toDouble() / MB
                if (mb >= 100.0) "${mb.toInt()}MB" else "${oneDecimal(mb).replace('.', ',')}MB"
            }
            safe >= KB -> "${safe / KB}KB"
            else -> "${safe}B"
        }
    }

    fun formatRamMbOrGb(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return if (safe >= GB) {
            "${oneDecimal(safe.toDouble() / GB)} GB"
        } else {
            "${safe / MB} MB"
        }
    }

    fun formatRelativeTimeVi(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        emptyLabel: String = "Chưa dọn"
    ): String {
        if (timestampMs <= 0L) return emptyLabel
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val minutes = diffMs / 60_000L
        val hours = diffMs / 3_600_000L
        val days = diffMs / 86_400_000L
        return when {
            minutes < 1 -> "Vừa xong"
            minutes < 60 -> "$minutes phút trước"
            hours < 24 -> "$hours giờ trước"
            days < 7 -> "$days ngày trước"
            else -> timeFormatThreadLocal.get()?.format(Date(timestampMs)) ?: "--"
        }
    }

    fun formatRelativeTimeCompactVi(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (timestampMs <= 0L) return "--"
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val minutes = diffMs / 60_000L
        val hours = diffMs / 3_600_000L
        val days = diffMs / 86_400_000L
        return when {
            minutes < 1 -> "Vừa xong"
            minutes < 60 -> "${minutes}p trước"
            hours < 24 -> "${hours}g trước"
            days < 7 -> "${days}n trước"
            else -> timeFormatThreadLocal.get()?.format(Date(timestampMs)) ?: "--"
        }
    }

    fun formatTimestampShort(timestampMs: Long): String {
        if (timestampMs <= 0L) return "--"
        return timeFormatThreadLocal.get()?.format(Date(timestampMs)) ?: "--"
    }

    fun formatTemp(celsius: Float?): String {
        return if (celsius == null) "-- °C" else "${oneDecimal(celsius.toDouble())}°C"
    }

    fun formatDurationMinutesVi(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(1)
        val hours = safe / 60
        val minutes = safe % 60
        return when {
            hours <= 0 -> "$minutes phút"
            minutes == 0 -> "$hours giờ"
            else -> "$hours giờ $minutes phút"
        }
    }

    fun formatDurationCompactVi(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(1)
        val hours = safe / 60
        val minutes = safe % 60
        return when {
            hours <= 0 -> "${minutes}p"
            minutes == 0 -> "${hours}g"
            else -> "${hours}g ${minutes}p"
        }
    }

    fun formatVoltageMv(voltageMv: Int?): String {
        return if (voltageMv == null || voltageMv <= 0) "--" else "${twoDecimals(voltageMv / 1000.0)} V"
    }

    fun formatWatts(watts: Float?, signed: Boolean = false): String {
        if (watts == null) return "--"
        val rounded = oneDecimal(watts.toDouble())
        return when {
            signed && watts > 0.04f -> "+$rounded W"
            else -> "$rounded W"
        }
    }

    fun formatWattsValue(watts: Float, signed: Boolean = false): String {
        val rounded = oneDecimal(watts.toDouble())
        return if (signed && watts > 0.04f) "+$rounded" else rounded
    }

    fun formatCurrentMa(currentMa: Int?): String {
        return when {
            currentMa == null -> "--"
            currentMa > 0 -> "+$currentMa mA"
            else -> "$currentMa mA"
        }
    }

    fun formatClockTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "--"
        return clockFormatThreadLocal.get()?.format(Date(timestampMs)) ?: "--"
    }

    fun formatPercentPerHour(pctPerHour: Float?): String {
        if (pctPerHour == null || pctPerHour <= 0f) return "--"
        return "${oneDecimal(pctPerHour.toDouble())}%/g"
    }
}
