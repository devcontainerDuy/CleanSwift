package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.AppPreferences
import com.example.model.BatteryChargeSession
import com.example.model.BatteryHealthSample
import com.example.model.CleanHistoryEntry
import com.example.model.RefreshHudPosition
import com.example.model.ThemeMode
import kotlin.math.roundToInt

class SystemPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(defaultLowRam: Boolean): AppPreferences {
        val themeStr = prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name)
        val theme = runCatching { ThemeMode.valueOf(themeStr ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)

        val ultraLite = if (prefs.contains(KEY_ULTRA_LITE)) {
            prefs.getBoolean(KEY_ULTRA_LITE, defaultLowRam)
        } else {
            defaultLowRam
        }

        val targetPct = prefs.getInt(KEY_CHARGE_ALERT_TARGET, 85).let {
            if (it in SUPPORTED_CHARGE_TARGETS) it else 85
        }

        val hudPosStr = prefs.getString(KEY_REFRESH_HUD_POS, RefreshHudPosition.TOP_RIGHT.name)
        val hudPos = runCatching { RefreshHudPosition.valueOf(hudPosStr ?: RefreshHudPosition.TOP_RIGHT.name) }
            .getOrDefault(RefreshHudPosition.TOP_RIGHT)

        return AppPreferences(
            ultraLiteMode = ultraLite,
            autoTrimCacheOnLaunch = prefs.getBoolean(KEY_AUTO_TRIM, true),
            showHiddenFiles = prefs.getBoolean(KEY_SHOW_HIDDEN_FILES, false),
            smartAlertsEnabled = prefs.getBoolean(KEY_SMART_ALERTS, false),
            chargeAlertEnabled = prefs.getBoolean(KEY_CHARGE_ALERT_ENABLED, false),
            chargeAlertTargetPercent = targetPct,
            weakChargerAlertEnabled = prefs.getBoolean(KEY_WEAK_CHARGER_ALERT_ENABLED, false),
            themeMode = theme,
            showRefreshRateHud = prefs.getBoolean(KEY_SHOW_REFRESH_HUD, false),
            refreshRateHudPosition = hudPos,
            lastCleanTimestampMs = prefs.getLong(KEY_LAST_CLEAN, 0L),
            totalFreedBytes = prefs.getLong(KEY_TOTAL_FREED, 0L),
            selectedSafUri = prefs.getString(KEY_SAF_URI, null),
            history = decodeHistory(prefs.getString(KEY_HISTORY, "")),
            batteryHealthHistory = decodeBatteryHealthHistory(prefs.getString(KEY_BATTERY_HEALTH_HISTORY, "")),
            customDesignCapacityMah = prefs.getInt(KEY_CUSTOM_DESIGN_CAPACITY_MAH, 0).takeIf { it in 800..25_000 },
            batteryChargeSessions = decodeChargeSessions(prefs.getString(KEY_BATTERY_CHARGE_SESSIONS, "")),
            currentUnitIsMicroAmps = if (prefs.contains(KEY_CURRENT_UNIT_UA)) prefs.getBoolean(KEY_CURRENT_UNIT_UA, true) else null
        )
    }

    fun setUltraLiteMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ULTRA_LITE, enabled).apply()
    }

    fun setAutoTrimOnLaunch(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_TRIM, enabled).apply()
    }

    fun setShowHiddenFiles(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_HIDDEN_FILES, enabled).apply()
    }

    fun setSmartAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SMART_ALERTS, enabled).apply()
    }

    fun setChargeAlertEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CHARGE_ALERT_ENABLED, enabled).apply()
    }

    fun setChargeAlertTargetPercent(targetPercent: Int) {
        val safe = if (targetPercent in SUPPORTED_CHARGE_TARGETS) targetPercent else 85
        prefs.edit()
            .putInt(KEY_CHARGE_ALERT_TARGET, safe)
            .putLong(KEY_LAST_CHARGE_ALERT_TS, 0L)
            .apply()
    }

    fun setWeakChargerAlertEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEAK_CHARGER_ALERT_ENABLED, enabled).apply()
    }

    fun getLastAlertTimestampMs(): Long = prefs.getLong(KEY_LAST_ALERT_TS, 0L)

    fun setLastAlertTimestampMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_ALERT_TS, timestampMs).apply()
    }

    fun getLastChargeAlertTimestampMs(): Long = prefs.getLong(KEY_LAST_CHARGE_ALERT_TS, 0L)

    fun setLastChargeAlertTimestampMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_CHARGE_ALERT_TS, timestampMs).apply()
    }

    fun getLastWeakChargerAlertTimestampMs(): Long = prefs.getLong(KEY_LAST_WEAK_CHARGER_ALERT_TS, 0L)

    fun setLastWeakChargerAlertTimestampMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_WEAK_CHARGER_ALERT_TS, timestampMs).apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setShowRefreshRateHud(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_REFRESH_HUD, enabled).apply()
    }

    fun setRefreshRateHudPosition(position: RefreshHudPosition) {
        prefs.edit().putString(KEY_REFRESH_HUD_POS, position.name).apply()
    }

    fun setSafUri(uriString: String?) {
        val editor = prefs.edit()
        if (uriString.isNullOrBlank()) {
            editor.remove(KEY_SAF_URI)
        } else {
            editor.putString(KEY_SAF_URI, uriString)
        }
        editor.apply()
    }

    fun recordClean(entry: CleanHistoryEntry, currentTotalFreed: Long): Pair<Long, List<CleanHistoryEntry>> {
        val newTotal = (currentTotalFreed + entry.bytesFreed + entry.ramDeltaBytes.coerceAtLeast(0L))
        val updatedHistory = (listOf(entry) + decodeHistory(prefs.getString(KEY_HISTORY, "")))
            .take(MAX_HISTORY_ITEMS)
        prefs.edit()
            .putLong(KEY_LAST_CLEAN, entry.timestampMs)
            .putLong(KEY_TOTAL_FREED, newTotal)
            .putString(KEY_HISTORY, encodeHistory(updatedHistory))
            .apply()
        return newTotal to updatedHistory
    }

    /**
     * Records one battery health/capacity snapshot per UTC day (max 30 days).
     * Returns updated list only if changed so callers can avoid unnecessary StateFlow churn.
     */
    fun recordBatteryHealthSample(
        estimatedFullMah: Int,
        healthPercent: Int?,
        nowMs: Long = System.currentTimeMillis()
    ): List<BatteryHealthSample>? {
        if (estimatedFullMah !in 800..25_000) return null
        val dayEpoch = nowMs / MS_PER_DAY
        val existing = decodeBatteryHealthHistory(prefs.getString(KEY_BATTERY_HEALTH_HISTORY, ""))
        val last = existing.lastOrNull()
        val safeHealth = healthPercent?.takeIf { it in 35..100 }
        if (last != null && last.dayEpoch == dayEpoch &&
            kotlin.math.abs(last.estimatedFullMah - estimatedFullMah) < 15 &&
            last.healthPercent == safeHealth
        ) {
            return null
        }

        val filtered = existing.filter { it.dayEpoch != dayEpoch }
        val updated = (filtered + BatteryHealthSample(dayEpoch, estimatedFullMah, safeHealth))
            .sortedBy { it.dayEpoch }
            .takeLast(MAX_BATTERY_HEALTH_DAYS)

        prefs.edit()
            .putString(KEY_BATTERY_HEALTH_HISTORY, encodeBatteryHealthHistory(updated))
            .apply()
        return updated
    }

    fun setCustomDesignCapacityMah(capacityMah: Int?) {
        val editor = prefs.edit()
        if (capacityMah == null || capacityMah !in 800..25_000) {
            editor.remove(KEY_CUSTOM_DESIGN_CAPACITY_MAH)
        } else {
            editor.putInt(KEY_CUSTOM_DESIGN_CAPACITY_MAH, capacityMah)
        }
        editor.apply()
    }

    fun setCurrentUnitIsMicroAmps(isMicroAmps: Boolean?) {
        val editor = prefs.edit()
        if (isMicroAmps == null) {
            editor.remove(KEY_CURRENT_UNIT_UA)
        } else {
            editor.putBoolean(KEY_CURRENT_UNIT_UA, isMicroAmps)
        }
        editor.apply()
    }

    fun addBatteryChargeSession(session: BatteryChargeSession): List<BatteryChargeSession> {
        val existing = decodeChargeSessions(prefs.getString(KEY_BATTERY_CHARGE_SESSIONS, ""))
        val updated = (existing + session).takeLast(MAX_CHARGE_SESSIONS)
        prefs.edit()
            .putString(KEY_BATTERY_CHARGE_SESSIONS, encodeChargeSessions(updated))
            .apply()
        return updated
    }

    fun clearBatteryCalibration() {
        prefs.edit()
            .remove(KEY_BATTERY_CHARGE_SESSIONS)
            .remove(KEY_BATTERY_HEALTH_HISTORY)
            .apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private fun encodeHistory(list: List<CleanHistoryEntry>): String {
        return list.joinToString(ENTRY_SEP) { entry ->
            val safeLabel = entry.typeLabel.replace(FIELD_SEP, " ").replace(ENTRY_SEP, " ")
            "${entry.timestampMs}$FIELD_SEP$safeLabel$FIELD_SEP${entry.bytesFreed}$FIELD_SEP${entry.ramDeltaBytes}"
        }
    }

    private fun decodeHistory(raw: String?): List<CleanHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(ENTRY_SEP).mapNotNull { chunk ->
            val parts = chunk.split(FIELD_SEP)
            if (parts.size < 4) return@mapNotNull null
            val ts = parts[0].toLongOrNull() ?: return@mapNotNull null
            val label = parts[1]
            val bytes = parts[2].toLongOrNull() ?: 0L
            val ram = parts[3].toLongOrNull() ?: 0L
            CleanHistoryEntry(ts, label, bytes, ram)
        }
    }

    private fun encodeBatteryHealthHistory(list: List<BatteryHealthSample>): String {
        return list.joinToString(ENTRY_SEP) { sample ->
            val healthStr = sample.healthPercent?.toString().orEmpty()
            "${sample.dayEpoch}$FIELD_SEP${sample.estimatedFullMah}$FIELD_SEP$healthStr"
        }
    }

    private fun decodeBatteryHealthHistory(raw: String?): List<BatteryHealthSample> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(ENTRY_SEP).mapNotNull { chunk ->
            val parts = chunk.split(FIELD_SEP)
            if (parts.size < 2) return@mapNotNull null
            val day = parts[0].toLongOrNull() ?: return@mapNotNull null
            val mah = parts[1].toIntOrNull() ?: return@mapNotNull null
            val health = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it in 35..100 }
            BatteryHealthSample(day, mah, health)
        }.sortedBy { it.dayEpoch }.takeLast(MAX_BATTERY_HEALTH_DAYS)
    }

    private fun encodeChargeSessions(list: List<BatteryChargeSession>): String {
        return list.joinToString(ENTRY_SEP) { s ->
            val counterFlag = if (s.usedChargeCounter) 1 else 0
            // Store peak power in integer tenths of a watt to stay locale-independent
            val peakPowerTenths = (s.peakPowerWatts * 10f).roundToInt().coerceIn(0, 2400)
            listOf(
                s.timestampMs,
                s.startPercent,
                s.endPercent,
                s.deliveredMah,
                s.estimatedFullMah,
                counterFlag,
                s.peakCurrentMa.coerceAtLeast(0),
                peakPowerTenths,
                s.avgCurrentMa.coerceAtLeast(0),
                s.durationMinutes.coerceAtLeast(0)
            ).joinToString(FIELD_SEP)
        }
    }

    private fun decodeChargeSessions(raw: String?): List<BatteryChargeSession> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(ENTRY_SEP).mapNotNull { chunk ->
            val parts = chunk.split(FIELD_SEP)
            if (parts.size < 6) return@mapNotNull null
            val ts = parts[0].toLongOrNull() ?: return@mapNotNull null
            val start = parts[1].toIntOrNull() ?: return@mapNotNull null
            val end = parts[2].toIntOrNull() ?: return@mapNotNull null
            val delivered = parts[3].toIntOrNull() ?: return@mapNotNull null
            val estFull = parts[4].toIntOrNull()?.takeIf { it in 800..25_000 } ?: return@mapNotNull null
            val useCounter = parts[5] == "1"
            val peakMa = parts.getOrNull(6)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val peakPowerW = (parts.getOrNull(7)?.toIntOrNull()?.coerceIn(0, 2400) ?: 0) / 10f
            val avgMa = parts.getOrNull(8)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val durMin = parts.getOrNull(9)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            BatteryChargeSession(
                timestampMs = ts,
                startPercent = start,
                endPercent = end,
                deliveredMah = delivered,
                estimatedFullMah = estFull,
                usedChargeCounter = useCounter,
                peakCurrentMa = peakMa,
                peakPowerWatts = peakPowerW,
                avgCurrentMa = avgMa,
                durationMinutes = durMin
            )
        }.takeLast(MAX_CHARGE_SESSIONS)
    }

    companion object {
        private const val PREFS_NAME = "tinh_gon_prefs"
        private const val KEY_ULTRA_LITE = "ultra_lite_mode"
        private const val KEY_AUTO_TRIM = "auto_trim_cache"
        private const val KEY_SHOW_HIDDEN_FILES = "show_hidden_files"
        private const val KEY_SMART_ALERTS = "smart_alerts_enabled"
        private const val KEY_CHARGE_ALERT_ENABLED = "charge_alert_enabled"
        private const val KEY_CHARGE_ALERT_TARGET = "charge_alert_target_pct"
        private const val KEY_WEAK_CHARGER_ALERT_ENABLED = "weak_charger_alert_enabled"
        private const val KEY_LAST_ALERT_TS = "last_alert_ts"
        private const val KEY_LAST_CHARGE_ALERT_TS = "last_charge_alert_ts"
        private const val KEY_LAST_WEAK_CHARGER_ALERT_TS = "last_weak_charger_alert_ts"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_SHOW_REFRESH_HUD = "show_refresh_rate_hud"
        private const val KEY_REFRESH_HUD_POS = "refresh_rate_hud_pos"
        private const val KEY_LAST_CLEAN = "last_clean_ts"
        private const val KEY_TOTAL_FREED = "total_freed_bytes"
        private const val KEY_SAF_URI = "selected_saf_uri"
        private const val KEY_HISTORY = "clean_history"
        private const val KEY_BATTERY_HEALTH_HISTORY = "battery_health_history"
        private const val KEY_CUSTOM_DESIGN_CAPACITY_MAH = "custom_design_capacity_mah"
        private const val KEY_BATTERY_CHARGE_SESSIONS = "battery_charge_sessions"
        private const val KEY_CURRENT_UNIT_UA = "battery_current_unit_ua"
        private const val ENTRY_SEP = "\n"
        private const val FIELD_SEP = "|"
        private const val MAX_HISTORY_ITEMS = 12
        private const val MAX_BATTERY_HEALTH_DAYS = 30
        private const val MAX_CHARGE_SESSIONS = 10
        private const val MS_PER_DAY = 86_400_000L
        val SUPPORTED_CHARGE_TARGETS = listOf(80, 85, 90, 100)
    }
}
