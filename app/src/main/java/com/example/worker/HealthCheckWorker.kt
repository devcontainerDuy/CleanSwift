package com.example.worker

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.BatteryAnalytics
import com.example.data.FormatUtils
import com.example.data.SystemPreferences
import com.example.model.BatteryChargeStatus
import com.example.model.BatteryPowerSource
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight periodic device health & charge checker using WorkManager (no persistent service).
 * Posts gentle notifications with cooldowns only for enabled alerts:
 * - Smart health alerts (temp >= 42°C, free storage < 12%, OS lowMemory)
 * - Charge target alert (80% / 85% / 90% / 100%)
 * - Weak charger alert (AC/USB power < 2.5 W)
 */
class HealthCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = SystemPreferences(applicationContext)
        val loaded = prefs.load(defaultLowRam = false)
        if (!loaded.smartAlertsEnabled && !loaded.chargeAlertEnabled && !loaded.weakChargerAlertEnabled) {
            return Result.success()
        }

        if (!canPostNotifications(applicationContext)) return Result.success()

        val now = System.currentTimeMillis()
        val batteryIntent = runCatching {
            applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        // 1. Smart device health alert (6-hour cooldown)
        if (loaded.smartAlertsEnabled) {
            val lastAlert = prefs.getLastAlertTimestampMs()
            if (lastAlert == 0L || (now - lastAlert) >= HEALTH_ALERT_COOLDOWN_MS) {
                val rawTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    ?: Int.MIN_VALUE
                val tempCelsius = if (rawTenths == Int.MIN_VALUE || rawTenths <= 0) null else rawTenths / 10f
                val freeStorageInfo = readFreeStorageInfo()
                val isLowMemory = isSystemLowMemory()

                val alertMessage: String? = when {
                    tempCelsius != null && tempCelsius >= TEMP_ALERT_CELSIUS -> {
                        applicationContext.getString(
                            R.string.alert_msg_temp_high,
                            FormatUtils.formatTemp(tempCelsius)
                        )
                    }
                    freeStorageInfo != null && freeStorageInfo.first < STORAGE_FREE_RATIO_ALERT -> {
                        val pctFree = (freeStorageInfo.first * 100f).roundToInt().coerceAtLeast(1)
                        applicationContext.getString(
                            R.string.alert_msg_storage_low,
                            FormatUtils.formatBytes(freeStorageInfo.second),
                            pctFree
                        )
                    }
                    isLowMemory -> {
                        applicationContext.getString(R.string.alert_msg_ram_low)
                    }
                    else -> null
                }

                if (alertMessage != null) {
                    postNotification(
                        context = applicationContext,
                        notificationId = HEALTH_NOTIFICATION_ID,
                        title = applicationContext.getString(R.string.alert_notif_title),
                        message = alertMessage
                    )
                    prefs.setLastAlertTimestampMs(now)
                }
            }
        }

        // 2. Charge target & weak charger alerts
        if ((loaded.chargeAlertEnabled || loaded.weakChargerAlertEnabled) && batteryIntent != null) {
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val levelPercent = if (level >= 0 && scale > 0) {
                ((level * 100f) / scale.toFloat()).roundToInt().coerceIn(0, 100)
            } else {
                0
            }

            val rawStatus = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val status = when (rawStatus) {
                BatteryManager.BATTERY_STATUS_CHARGING -> BatteryChargeStatus.CHARGING
                BatteryManager.BATTERY_STATUS_DISCHARGING -> BatteryChargeStatus.DISCHARGING
                BatteryManager.BATTERY_STATUS_FULL -> BatteryChargeStatus.FULL
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> BatteryChargeStatus.NOT_CHARGING
                else -> BatteryChargeStatus.UNKNOWN
            }

            val rawPlugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val powerSource = when (rawPlugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> BatteryPowerSource.AC
                BatteryManager.BATTERY_PLUGGED_USB -> BatteryPowerSource.USB
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> BatteryPowerSource.WIRELESS
                0 -> BatteryPowerSource.BATTERY
                else -> BatteryPowerSource.UNKNOWN
            }

            val rawVoltage = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE)
            val voltageMv = when {
                rawVoltage == Int.MIN_VALUE || rawVoltage <= 0 -> null
                rawVoltage < 20 -> rawVoltage * 1000
                else -> rawVoltage
            }
            val bm = applicationContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val rawCur = bm?.let { runCatching { it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrNull() }
            val (curMa, _) = if (rawCur != null) {
                BatteryAnalytics.normalizeCurrentMa(
                    raw = rawCur,
                    status = status,
                    knownUnitIsMicroAmps = loaded.currentUnitIsMicroAmps,
                    voltageMv = voltageMv
                )
            } else {
                null to null
            }
            val powerWatts = BatteryAnalytics.computeSignedPowerWatts(voltageMv, curMa)?.let { abs(it) }

            checkAndPostChargeAlerts(
                context = applicationContext,
                prefs = prefs,
                chargeAlertEnabled = loaded.chargeAlertEnabled,
                chargeTargetPercent = loaded.chargeAlertTargetPercent,
                weakChargerAlertEnabled = loaded.weakChargerAlertEnabled,
                levelPercent = levelPercent,
                status = status,
                powerSource = powerSource,
                powerWatts = powerWatts,
                nowMs = now
            )
        }

        return Result.success()
    }

    private fun readFreeStorageInfo(): Pair<Float, Long>? {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val avail = stat.availableBytes
            if (total <= 0L) null else (avail.toFloat() / total.toFloat()) to avail
        } catch (_: Exception) {
            null
        }
    }

    private fun isSystemLowMemory(): Boolean {
        return try {
            val am = applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return false
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            memInfo.lowMemory
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "tinh_gon_health_check"
        private const val CHANNEL_ID = "tinh_gon_alerts"
        private const val HEALTH_NOTIFICATION_ID = 1001
        private const val CHARGE_NOTIFICATION_ID = 1002
        private const val WEAK_CHARGER_NOTIFICATION_ID = 1003
        private const val CHECK_INTERVAL_HOURS = 3L
        private const val HEALTH_ALERT_COOLDOWN_MS = 6L * 60L * 60L * 1000L
        private const val CHARGE_ALERT_COOLDOWN_MS = 90L * 60L * 1000L
        private const val WEAK_CHARGER_COOLDOWN_MS = 2L * 60L * 60L * 1000L
        private const val TEMP_ALERT_CELSIUS = 42.0f
        private const val STORAGE_FREE_RATIO_ALERT = 0.12f
        private const val WEAK_CHARGER_WATTS_MAX = 2.5f

        fun syncSchedule(
            context: Context,
            smartAlertsEnabled: Boolean,
            chargeAlertEnabled: Boolean,
            weakChargerAlertEnabled: Boolean
        ) {
            if (smartAlertsEnabled || chargeAlertEnabled || weakChargerAlertEnabled) {
                schedule(context)
            } else {
                cancel(context)
            }
        }

        fun schedule(context: Context) {
            val appCtx = context.applicationContext
            ensureNotificationChannel(appCtx)
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(false)
                .build()
            val request = PeriodicWorkRequestBuilder<HealthCheckWorker>(
                CHECK_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .setInitialDelay(1L, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        /**
         * Shared alert evaluator called both by foreground polling (CleanerViewModel)
         * and periodic WorkManager execution so alerts fire promptly without any background service.
         */
        fun checkAndPostChargeAlerts(
            context: Context,
            prefs: SystemPreferences,
            chargeAlertEnabled: Boolean,
            chargeTargetPercent: Int,
            weakChargerAlertEnabled: Boolean,
            levelPercent: Int,
            status: BatteryChargeStatus,
            powerSource: BatteryPowerSource,
            powerWatts: Float?,
            nowMs: Long = System.currentTimeMillis()
        ) {
            val isPluggedCharging = status == BatteryChargeStatus.CHARGING || status == BatteryChargeStatus.FULL
            if (!isPluggedCharging) {
                // Reset charge alert cooldowns once unplugged so the next charge cycle alerts cleanly
                if (prefs.getLastChargeAlertTimestampMs() != 0L) {
                    prefs.setLastChargeAlertTimestampMs(0L)
                }
                if (prefs.getLastWeakChargerAlertTimestampMs() != 0L) {
                    prefs.setLastWeakChargerAlertTimestampMs(0L)
                }
                return
            }

            if (!canPostNotifications(context)) return

            if (chargeAlertEnabled && levelPercent >= chargeTargetPercent) {
                val lastChargeAlert = prefs.getLastChargeAlertTimestampMs()
                if (lastChargeAlert == 0L || (nowMs - lastChargeAlert) >= CHARGE_ALERT_COOLDOWN_MS) {
                    postNotification(
                        context = context,
                        notificationId = CHARGE_NOTIFICATION_ID,
                        title = context.getString(R.string.alert_charge_title, levelPercent),
                        message = context.getString(R.string.alert_charge_msg, levelPercent, chargeTargetPercent)
                    )
                    prefs.setLastChargeAlertTimestampMs(nowMs)
                }
            }

            val isWiredSource = powerSource == BatteryPowerSource.AC || powerSource == BatteryPowerSource.USB
            if (weakChargerAlertEnabled &&
                status == BatteryChargeStatus.CHARGING &&
                isWiredSource &&
                levelPercent < 95 &&
                powerWatts != null &&
                powerWatts in 0.1f..WEAK_CHARGER_WATTS_MAX
            ) {
                val lastWeakAlert = prefs.getLastWeakChargerAlertTimestampMs()
                if (lastWeakAlert == 0L || (nowMs - lastWeakAlert) >= WEAK_CHARGER_COOLDOWN_MS) {
                    val wLabel = FormatUtils.formatWattsValue(powerWatts)
                    postNotification(
                        context = context,
                        notificationId = WEAK_CHARGER_NOTIFICATION_ID,
                        title = context.getString(R.string.alert_weak_charger_title, wLabel),
                        message = context.getString(R.string.alert_weak_charger_msg, wLabel)
                    )
                    prefs.setLastWeakChargerAlertTimestampMs(nowMs)
                }
            }
        }

        private fun postNotification(
            context: Context,
            notificationId: Int,
            title: String,
            message: String
        ) {
            ensureNotificationChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                pendingFlags
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_tinhgon)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            if (canPostNotifications(context)) {
                runCatching {
                    NotificationManagerCompat.from(context).notify(notificationId, notification)
                }
            }
        }

        private fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return false
            }
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        private fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.alert_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.alert_channel_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }
}
