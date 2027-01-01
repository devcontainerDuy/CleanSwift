package com.example.data

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import com.example.R
import com.example.model.AppCacheItem
import com.example.model.AppCacheScanState
import com.example.model.BatteryChargeSession
import com.example.model.BatteryChargeStatus
import com.example.model.BatteryHealthState
import com.example.model.BatteryPowerSource
import com.example.model.BatteryTelemetry
import com.example.model.CleanItem
import com.example.model.CleanResult
import com.example.model.CleanSelection
import com.example.model.CpuReadSource
import com.example.model.RunningAppProcessItem
import com.example.model.SafCategoryBucket
import com.example.model.SafScanSummary
import com.example.model.TaskManagerState
import com.example.model.SystemSnapshot
import com.example.model.ThermalLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Lightweight, Play-Policy-compliant system metrics and cleaning repository.
 * Uses only standard Android OS APIs and zero sensitive/prohibited permissions.
 */
class SystemMetricsRepository(private val context: Context) {
    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val batteryManager =
        appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    // Previous /proc/stat snapshot for real CPU delta calculation on compatible kernels
    private var lastProcTotal: Long = 0L
    private var lastProcIdle: Long = 0L

    // Previous app-process CPU sample fallback (when SELinux blocks /proc/stat & cpufreq)
    private var lastProcessCpuMs: Long = Process.getElapsedCpuTime()
    private var lastWallClockMs: Long = SystemClock.elapsedRealtime()

    // Cached static hardware values (avoid repeated sysfs reads every polling tick)
    private var cachedDesignCapacityMah: Int? = null
    private var didAttemptDesignCapacity: Boolean = false
    private var cachedMaxCpuFreqMhz: Int? = null
    private var didAttemptMaxCpuFreq: Boolean = false

    // Cached sysfs charge_full reading with 60s TTL
    private var cachedSysfsFullCapacityMah: Int? = null
    private var cachedSysfsFullCapacityAtMs: Long = 0L

    // Stateful battery smoothing (24 samples ~ 60–108s) & Coulomb-counting charge session tracker
    private val currentSmoother = RollingCurrentSmoother(maxWindowSize = 24)
    private val chargeSessionTracker = ChargeSessionTracker()
    @Volatile private var detectedCurrentUnitIsMicroAmps: Boolean? = null
    @Volatile private var pendingFinalizedChargeSession: BatteryChargeSession? = null

    fun getDetectedCurrentUnitIsMicroAmps(): Boolean? = detectedCurrentUnitIsMicroAmps

    fun consumeFinalizedChargeSession(): BatteryChargeSession? {
        val session = pendingFinalizedChargeSession
        pendingFinalizedChargeSession = null
        return session
    }

    fun resetBatteryCalibrationState() {
        chargeSessionTracker.reset()
        pendingFinalizedChargeSession = null
    }

    private val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val batteryChangedFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val cachedDeviceModel: String = buildDeviceName()
    private val cachedAndroidVersionLabel: String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    fun isLowRamHardware(): Boolean {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        return activityManager.isLowRamDevice || memInfo.totalMem <= LOW_RAM_BYTES_CUTOFF
    }

    suspend fun collectSnapshot(
        safTreeUri: String?,
        includeStorageScan: Boolean = true,
        includeSafScan: Boolean = false,
        includeHiddenFiles: Boolean = false,
        customDesignCapacityMah: Int? = null,
        calibratedSessions: List<BatteryChargeSession> = emptyList(),
        knownCurrentUnitIsMicroAmps: Boolean? = null,
        previousSnapshot: SystemSnapshot? = null
    ): SystemSnapshot = withContext(Dispatchers.IO) {
        if (detectedCurrentUnitIsMicroAmps == null && knownCurrentUnitIsMicroAmps != null) {
            detectedCurrentUnitIsMicroAmps = knownCurrentUnitIsMicroAmps
        }
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val storagePair = if (includeStorageScan || previousSnapshot == null || previousSnapshot.totalStorageBytes == 0L) {
            readStorageInfo()
        } else {
            previousSnapshot.totalStorageBytes to previousSnapshot.availableStorageBytes
        }

        val cacheResult = if (includeStorageScan || previousSnapshot == null) {
            scanOwnCache()
        } else {
            CacheScanResult(
                fileCount = previousSnapshot.appCacheFileCount,
                totalBytes = previousSnapshot.appCacheBytes,
                items = previousSnapshot.cacheItems
            )
        }

        val cpuReading = readCpuLoad()
        val battery = readBatteryTelemetry(
            customDesignCapacityMah = customDesignCapacityMah,
            calibratedSessions = calibratedSessions
        )
        val tempCelsius = battery.temperatureCelsius
        val thermalLevel = readThermalLevel(tempCelsius)
        val appRamBytes = readOwnAppMemoryBytes()

        val safSummary = when {
            safTreeUri.isNullOrBlank() -> null
            includeSafScan -> scanSafFolderForJunk(safTreeUri, includeHiddenFiles)
            else -> previousSnapshot?.safSummary?.takeIf {
                it.treeUri == safTreeUri && it.includesHidden == includeHiddenFiles
            }
        }

        val isLowRam = activityManager.isLowRamDevice || memInfo.totalMem <= LOW_RAM_BYTES_CUTOFF
        val ramFreeFrac = if (memInfo.totalMem > 0L) {
            memInfo.availMem.toFloat() / memInfo.totalMem.toFloat()
        } else 0.5f
        val storageFreeFrac = if (storagePair.first > 0L) {
            storagePair.second.toFloat() / storagePair.first.toFloat()
        } else 0.5f

        val healthScore = computeHealthScore(
            ramFreeFraction = ramFreeFrac,
            storageFreeFraction = storageFreeFrac,
            cpuUsagePercent = cpuReading.usagePercent,
            thermalLevel = thermalLevel,
            cleanableBytes = cacheResult.totalBytes + (safSummary?.junkBytes ?: 0L)
        )

        SystemSnapshot(
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            isSystemLowRamFlag = activityManager.isLowRamDevice,
            isLowRamDevice = isLowRam,
            lowRamThresholdBytes = memInfo.threshold,
            appRamBytes = appRamBytes,
            totalStorageBytes = storagePair.first,
            availableStorageBytes = storagePair.second,
            appCacheBytes = cacheResult.totalBytes,
            appCacheFileCount = cacheResult.fileCount,
            cacheItems = cacheResult.items,
            cpuCores = cpuCores,
            cpuUsagePercent = cpuReading.usagePercent,
            cpuSource = cpuReading.source,
            cpuFreqMhz = cpuReading.curFreqMhz,
            cpuMaxFreqMhz = cpuReading.maxFreqMhz,
            batteryTempCelsius = tempCelsius,
            thermalLevel = thermalLevel,
            battery = battery,
            deviceModel = cachedDeviceModel,
            androidVersionLabel = cachedAndroidVersionLabel,
            safSummary = safSummary,
            healthScore = healthScore,
            timestampMs = System.currentTimeMillis()
        )
    }

    suspend fun performClean(
        selection: CleanSelection,
        safTreeUri: String?,
        safSummary: SafScanSummary?,
        includeHiddenFiles: Boolean = false
    ): CleanResult = withContext(Dispatchers.IO) {
        val didStorage = selection.anyStorageSelected
        val didRam = selection.includeRamBoost
        val didCpu = selection.includeCpuOptimize

        val beforeMem = if (didRam) {
            ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        } else {
            null
        }

        var bytesFreed = 0L
        var filesDeleted = 0

        if (selection.includeAppCache) {
            val cacheResult = clearOwnCache(selection.excludedItemIds)
            bytesFreed += cacheResult.second
            filesDeleted += cacheResult.first
        }

        if (selection.anySafSelected && !safTreeUri.isNullOrBlank()) {
            val summary = safSummary ?: scanSafFolderForJunk(safTreeUri, includeHiddenFiles)
            if (summary != null) {
                val bucketsToDelete = buildList {
                    if (selection.includeSafJunk) add(summary.junkBucket)
                    if (selection.includeSafApk) add(summary.apkBucket)
                    if (selection.includeSafResidual) add(summary.residualBucket)
                    if (selection.includeSafLarge) add(summary.largeFilesBucket)
                }
                for (bucket in bucketsToDelete) {
                    if (bucket.docUris.isNotEmpty()) {
                        val safResult = deleteSafBucket(bucket, selection.excludedItemIds)
                        bytesFreed += safResult.second
                        filesDeleted += safResult.first
                    }
                }
            }
        }

        if (didRam) {
            trimBackgroundMemory()
            delay(300L)
        }

        if (didCpu) {
            lastProcessCpuMs = Process.getElapsedCpuTime()
            lastWallClockMs = SystemClock.elapsedRealtime()
            System.runFinalization()
        }

        val afterMem = if (didRam) {
            ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        } else {
            null
        }
        val ramDelta = if (beforeMem != null && afterMem != null) {
            (afterMem.availMem - beforeMem.availMem).coerceAtLeast(0L)
        } else {
            0L
        }

        val tempAfter = if (didCpu) readBatteryTemperatureCelsius() else null
        val thermalAfter = if (didCpu) readThermalLevel(tempAfter) else ThermalLevel.UNKNOWN

        val scopesCount = listOf(didStorage, didRam, didCpu).count { it }
        val note = when {
            scopesCount >= 2 -> when {
                bytesFreed > 0L && ramDelta > 0L ->
                    "Đã dọn tổng hợp bộ nhớ, giải phóng thêm RAM và tối ưu CPU."
                bytesFreed > 0L ->
                    "Đã dọn tổng hợp bộ nhớ đệm, làm mới RAM nền và tối ưu CPU."
                else ->
                    "Đã hoàn tất dọn nhanh: bộ nhớ gọn gàng, RAM và CPU đã được tối ưu."
            }
            didStorage -> when {
                bytesFreed > 0L -> "Đã xóa an toàn các tệp rác/bộ nhớ đệm đã chọn."
                else -> "Bộ nhớ đã chọn hiện đang sạch. Có thể mở Lối tắt hệ thống để dọn cache app khác."
            }
            didRam -> when {
                ramDelta >= 1024L * 1024L -> "Đã yêu cầu Android dừng tiến trình nền và thu hồi bộ nhớ Heap."
                else -> "RAM hiện đang ổn định — đã tối ưu xong bộ nhớ tiến trình nền."
            }
            didCpu ->
                "Đã đặt lại nhịp lấy mẫu và giảm tác vụ nền để CPU nghỉ ngơi mát hơn."
            else ->
                "Hoàn tất."
        }

        CleanResult(
            bytesFreed = bytesFreed,
            filesDeleted = filesDeleted,
            ramDeltaBytes = ramDelta,
            ramBeforeAvailBytes = beforeMem?.availMem ?: 0L,
            ramAfterAvailBytes = afterMem?.availMem ?: 0L,
            didCleanStorage = didStorage,
            didBoostRam = didRam,
            cpuOptimized = didCpu,
            tempAfterCelsius = tempAfter,
            thermalAfter = thermalAfter,
            summaryNoteVi = note,
            timestampMs = System.currentTimeMillis()
        )
    }

    suspend fun autoTrimCacheIfNeeded(thresholdBytes: Long = 4L * 1024L * 1024L): Long =
        withContext(Dispatchers.IO) {
            val current = scanOwnCache()
            if (current.totalBytes >= thresholdBytes) {
                clearOwnCache(emptySet()).second
            } else {
                0L
            }
        }

    fun persistSafFolderPermission(uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            appContext.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Some OEM document providers only grant read/write for the session
        }
    }

    fun releaseSafFolderPermission(uriString: String) {
        try {
            val uri = Uri.parse(uriString)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            appContext.contentResolver.releasePersistableUriPermission(uri, flags)
        } catch (_: Exception) {
            // Ignore if already revoked
        }
    }

    fun createSettingsIntent(type: SystemShortcutType): Intent {
        return when (type) {
            SystemShortcutType.STORAGE -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            SystemShortcutType.APPS -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            SystemShortcutType.BATTERY_SAVER -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                    Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                } else {
                    Intent(Settings.ACTION_SETTINGS)
                }
            }
            SystemShortcutType.DISPLAY -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun readStorageInfo(): Pair<Long, Long> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val avail = stat.availableBytes
            total to avail
        } catch (_: Exception) {
            0L to 0L
        }
    }

    private fun readOwnAppMemoryBytes(): Long {
        val runtime = Runtime.getRuntime()
        val javaHeapUsed = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val nativeHeapUsed = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
        return javaHeapUsed + nativeHeapUsed
    }

    /**
     * Triggers one cooperative GC pass off the main thread when entering Ultra-Lite mode
     * so uncollected ART garbage does not inflate the app's measured memory badge.
     */
    suspend fun trimOwnHeapLight(): Long = withContext(Dispatchers.IO) {
        Runtime.getRuntime().gc()
        readOwnAppMemoryBytes()
    }

    private fun getCacheRoots(): List<File> {
        val roots = ArrayList<File>(3)
        roots.add(appContext.cacheDir)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            roots.add(appContext.codeCacheDir)
        }
        appContext.externalCacheDir?.let { roots.add(it) }
        return roots.distinctBy { it.absolutePath }
    }

    private data class CacheScanResult(
        val fileCount: Int,
        val totalBytes: Long,
        val items: List<CleanItem>
    )

    private fun scanOwnCache(): CacheScanResult {
        var count = 0
        var total = 0L
        val items = ArrayList<CleanItem>(8)

        for (root in getCacheRoots()) {
            if (!root.exists()) continue
            val rootLabel = when (root.absolutePath) {
                appContext.cacheDir.absolutePath -> appContext.getString(R.string.clean_cache_root_internal)
                appContext.externalCacheDir?.absolutePath -> appContext.getString(R.string.clean_cache_root_external)
                else -> appContext.getString(R.string.clean_cache_root_code)
            }
            val children = root.listFiles() ?: continue
            var rootBytes = 0L
            var rootCount = 0
            for (child in children) {
                val (c, b) = if (child.isDirectory) {
                    measureDirectory(child, maxDepth = 4)
                } else {
                    1 to child.length().coerceAtLeast(0L)
                }
                if (c > 0 || b > 0L) {
                    rootCount += c
                    rootBytes += b
                    items.add(
                        CleanItem(
                            id = child.absolutePath,
                            name = child.name.ifBlank { rootLabel },
                            subtitle = "$rootLabel • $c tệp",
                            sizeBytes = b,
                            isDirectory = false,
                            isCache = true
                        )
                    )
                }
            }
            count += rootCount
            total += rootBytes
        }

        items.sortByDescending { it.sizeBytes }
        return CacheScanResult(
            fileCount = count,
            totalBytes = total,
            items = items
        )
    }

    private fun clearOwnCache(excludedItemIds: Set<String>): Pair<Int, Long> {
        var deletedCount = 0
        var freedBytes = 0L
        for (root in getCacheRoots()) {
            if (!root.exists()) continue
            val children = root.listFiles() ?: continue
            for (child in children) {
                if (child.absolutePath in excludedItemIds) continue
                val (c, b) = deleteRecursivelyWithStats(child)
                deletedCount += c
                freedBytes += b
            }
        }
        return deletedCount to freedBytes
    }

    private fun measureDirectory(dir: File, maxDepth: Int, depth: Int = 0): Pair<Int, Long> {
        if (depth > maxDepth) return 0 to 0L
        val files = dir.listFiles() ?: return 0 to 0L
        var count = 0
        var bytes = 0L
        for (f in files) {
            if (f.isFile) {
                count++
                bytes += f.length().coerceAtLeast(0L)
            } else if (f.isDirectory) {
                val sub = measureDirectory(f, maxDepth, depth + 1)
                count += sub.first
                bytes += sub.second
            }
        }
        return count to bytes
    }

    private fun deleteRecursivelyWithStats(file: File): Pair<Int, Long> {
        if (!file.exists()) return 0 to 0L
        var count = 0
        var bytes = 0L
        if (file.isDirectory) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    val sub = deleteRecursivelyWithStats(child)
                    count += sub.first
                    bytes += sub.second
                }
            }
            file.delete()
        } else {
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                count = 1
                bytes = size
            }
        }
        return count to bytes
    }

    private fun trimBackgroundMemory() {
        val myPkg = appContext.packageName
        // Gently request OS to trim cached processes reported in running list (on older APIs / self)
        try {
            @Suppress("DEPRECATION")
            val running = activityManager.runningAppProcesses
            if (running != null) {
                for (proc in running) {
                    if (proc.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) {
                        proc.pkgList?.forEach { pkg ->
                            if (pkg != myPkg) {
                                runCatching { activityManager.killBackgroundProcesses(pkg) }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Safe ignore on restricted OS versions
        }
        // Hint GC to reclaim our own unused heap allocations
        Runtime.getRuntime().gc()
    }

    private data class CpuReading(
        val usagePercent: Int,
        val source: CpuReadSource,
        val curFreqMhz: Int?,
        val maxFreqMhz: Int?
    )

    private fun readCpuLoad(): CpuReading {
        // 1. Try /proc/stat delta (real total CPU utilization on kernels where readable)
        val procStat = tryReadProcStatUsage()
        if (procStat != null) {
            val freq = readCpuFreqMhz()
            return CpuReading(
                usagePercent = procStat,
                source = CpuReadSource.PROC_STAT,
                curFreqMhz = freq.first,
                maxFreqMhz = freq.second
            )
        }

        // 2. Try scaling_cur_freq vs cpuinfo_max_freq across cores
        val (curFreq, maxFreq) = readCpuFreqMhz()
        if (curFreq != null && maxFreq != null && maxFreq > 0) {
            val ratio = ((curFreq.toFloat() / maxFreq.toFloat()) * 100f).roundToInt().coerceIn(5, 100)
            return CpuReading(
                usagePercent = ratio,
                source = CpuReadSource.CPU_FREQ,
                curFreqMhz = curFreq,
                maxFreqMhz = maxFreq
            )
        }

        // 3. Honest fallback: own app process CPU usage + OS memory/thermal pressure isn't fabricated
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val dWall = (nowWall - lastWallClockMs).coerceAtLeast(1L)
        val dCpu = (nowCpu - lastProcessCpuMs).coerceAtLeast(0L)
        lastWallClockMs = nowWall
        lastProcessCpuMs = nowCpu

        val appCpuPct = ((dCpu.toFloat() / (dWall * cpuCores).toFloat()) * 100f)
            .roundToInt()
            .coerceIn(1, 100)

        return CpuReading(
            usagePercent = appCpuPct,
            source = CpuReadSource.PROCESS_ESTIMATE,
            curFreqMhz = curFreq,
            maxFreqMhz = maxFreq
        )
    }

    private fun tryReadProcStatUsage(): Int? {
        return try {
            val file = File("/proc/stat")
            if (!file.canRead()) return null
            val firstLine = file.bufferedReader().use { it.readLine() } ?: return null
            if (!firstLine.startsWith("cpu ")) return null
            val parts = firstLine.trim().split(WHITESPACE_REGEX)
            if (parts.size < 5) return null
            val user = parts[1].toLong()
            val nice = parts[2].toLong()
            val system = parts[3].toLong()
            val idle = parts[4].toLong()
            val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
            val irq = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            val softIrq = parts.getOrNull(7)?.toLongOrNull() ?: 0L

            val totalIdle = idle + iowait
            val total = user + nice + system + totalIdle + irq + softIrq

            if (lastProcTotal == 0L) {
                lastProcTotal = total
                lastProcIdle = totalIdle
                return null
            }

            val diffTotal = (total - lastProcTotal).coerceAtLeast(1L)
            val diffIdle = (totalIdle - lastProcIdle).coerceAtLeast(0L)
            lastProcTotal = total
            lastProcIdle = totalIdle

            val usage = (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f).roundToInt()
            usage.coerceIn(0, 100)
        } catch (_: Exception) {
            null
        }
    }

    private fun readCpuFreqMhz(): Pair<Int?, Int?> {
        var curSum = 0L
        var curCount = 0
        val coreLimit = cpuCores.coerceAtMost(8)

        for (i in 0 until coreLimit) {
            val curFile = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            if (curFile.canRead()) {
                runCatching {
                    val khz = curFile.readText().trim().toLongOrNull()
                    if (khz != null && khz > 0L) {
                        curSum += khz / 1000L
                        curCount++
                    }
                }
            }
        }

        val maxAvg = readCachedMaxCpuFreqMhz(coreLimit)
        val curAvg = if (curCount > 0) (curSum / curCount).toInt() else null
        return curAvg to maxAvg
    }

    private fun readCachedMaxCpuFreqMhz(coreLimit: Int): Int? {
        if (didAttemptMaxCpuFreq) return cachedMaxCpuFreqMhz
        didAttemptMaxCpuFreq = true

        var maxSum = 0L
        var maxCount = 0
        for (i in 0 until coreLimit) {
            val maxFile = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            if (maxFile.canRead()) {
                runCatching {
                    val khz = maxFile.readText().trim().toLongOrNull()
                    if (khz != null && khz > 0L) {
                        maxSum += khz / 1000L
                        maxCount++
                    }
                }
            }
        }
        cachedMaxCpuFreqMhz = if (maxCount > 0) (maxSum / maxCount).toInt() else null
        return cachedMaxCpuFreqMhz
    }

    private fun readBatteryTemperatureCelsius(): Float? {
        return try {
            val intent = appContext.registerReceiver(null, batteryChangedFilter)
            val rawTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?: Int.MIN_VALUE
            if (rawTenths == Int.MIN_VALUE || rawTenths <= 0) null else rawTenths / 10f
        } catch (_: Exception) {
            null
        }
    }

    private fun readBatteryTelemetry(
        customDesignCapacityMah: Int?,
        calibratedSessions: List<BatteryChargeSession>
    ): BatteryTelemetry {
        return try {
            val intent = appContext.registerReceiver(null, batteryChangedFilter)
            if (intent == null) return BatteryTelemetry()

            val nowMs = System.currentTimeMillis()
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val levelPercent = if (level >= 0 && scale > 0) {
                ((level * 100f) / scale.toFloat()).roundToInt().coerceIn(0, 100)
            } else {
                0
            }

            val rawStatus = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val status = when (rawStatus) {
                BatteryManager.BATTERY_STATUS_CHARGING -> BatteryChargeStatus.CHARGING
                BatteryManager.BATTERY_STATUS_DISCHARGING -> BatteryChargeStatus.DISCHARGING
                BatteryManager.BATTERY_STATUS_FULL -> BatteryChargeStatus.FULL
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> BatteryChargeStatus.NOT_CHARGING
                else -> BatteryChargeStatus.UNKNOWN
            }
            val isCharging = status == BatteryChargeStatus.CHARGING || status == BatteryChargeStatus.FULL

            val rawPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val powerSource = when (rawPlugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> BatteryPowerSource.AC
                BatteryManager.BATTERY_PLUGGED_USB -> BatteryPowerSource.USB
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> BatteryPowerSource.WIRELESS
                else -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        rawPlugged == BatteryManager.BATTERY_PLUGGED_DOCK
                    ) {
                        BatteryPowerSource.DOCK
                    } else if (rawPlugged == 0) {
                        BatteryPowerSource.BATTERY
                    } else {
                        BatteryPowerSource.UNKNOWN
                    }
                }
            }

            val rawHealth = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            val health = when (rawHealth) {
                BatteryManager.BATTERY_HEALTH_GOOD -> BatteryHealthState.GOOD
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> BatteryHealthState.OVERHEAT
                BatteryManager.BATTERY_HEALTH_DEAD -> BatteryHealthState.DEAD
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> BatteryHealthState.OVER_VOLTAGE
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> BatteryHealthState.FAILURE
                BatteryManager.BATTERY_HEALTH_COLD -> BatteryHealthState.COLD
                else -> BatteryHealthState.UNKNOWN
            }

            val rawTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val tempC = if (rawTenths == Int.MIN_VALUE || rawTenths <= 0) null else rawTenths / 10f

            val rawVoltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE)
            val voltageMv = when {
                rawVoltage == Int.MIN_VALUE || rawVoltage <= 0 -> null
                rawVoltage < 20 -> rawVoltage * 1000 // Rare OEMs report Volts instead of mV
                else -> rawVoltage
            }

            val technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty()

            val currentNowMa = readNormalizedCurrentMa(
                property = BatteryManager.BATTERY_PROPERTY_CURRENT_NOW,
                status = status,
                voltageMv = voltageMv
            )
            val currentAvgRawMa = readNormalizedCurrentMa(
                property = BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE,
                status = status,
                voltageMv = voltageMv
            )

            val smoothedFromWindow = currentSmoother.addAndSmooth(currentNowMa, status)
            // Keep blending the OS fuel-gauge average (CURRENT_AVERAGE) whenever sane so short CPU spikes
            // don't skew remaining-time or charging ETA diagnostics.
            val currentSmoothedMa = when {
                smoothedFromWindow != null && currentAvgRawMa != null -> {
                    val ratio = kotlin.math.abs(currentAvgRawMa).toFloat() /
                        kotlin.math.abs(smoothedFromWindow).coerceAtLeast(1).toFloat()
                    if (ratio in 0.35f..2.8f) {
                        val avgWeight = if (status == BatteryChargeStatus.DISCHARGING) 0.6f else 0.5f
                        (smoothedFromWindow * (1f - avgWeight) + currentAvgRawMa * avgWeight).roundToInt()
                    } else {
                        smoothedFromWindow
                    }
                }
                else -> smoothedFromWindow ?: currentAvgRawMa
            }

            val powerSignedWatts = BatteryAnalytics.computeSignedPowerWatts(voltageMv, currentNowMa)
            val powerWatts = powerSignedWatts?.let { kotlin.math.abs(it) }
            val powerSmoothedWatts = BatteryAnalytics.computeSignedPowerWatts(voltageMv, currentSmoothedMa)

            val chargeCounterMah = batteryManager?.let { bm ->
                val rawCounter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                BatteryAnalytics.normalizeChargeCounterMah(rawCounter, levelPercent)
            }

            // Track live charging session for Coulomb-counting capacity calibration & peak speed history
            val sessionUpdate = chargeSessionTracker.update(
                nowMs = nowMs,
                status = status,
                levelPercent = levelPercent,
                chargeCounterMah = chargeCounterMah,
                chargeCurrentMa = currentSmoothedMa ?: currentNowMa,
                instantCurrentMa = currentNowMa?.takeIf { it in 30..25_000 },
                chargePowerWatts = powerSignedWatts?.takeIf { it > 0f }
            )
            val updatedSessions = if (sessionUpdate.finalizedSession != null) {
                pendingFinalizedChargeSession = sessionUpdate.finalizedSession
                (calibratedSessions + sessionUpdate.finalizedSession).takeLast(10)
            } else {
                calibratedSessions
            }

            val autoDesignCapacityMah = readCachedDesignCapacityMah()
            val effectiveDesignMah = customDesignCapacityMah?.takeIf { it in 800..25_000 } ?: autoDesignCapacityMah
            val isDesignCustom = customDesignCapacityMah != null && customDesignCapacityMah in 800..25_000

            val sysfsFullMah = readCachedSysfsFullCapacityMah()
            val capacityEstimate = BatteryAnalytics.resolveCapacityEstimate(
                designCapacityMah = effectiveDesignMah,
                sysfsFullMah = sysfsFullMah,
                chargeCounterMah = chargeCounterMah,
                levelPercent = levelPercent,
                status = status,
                calibratedSessions = updatedSessions
            )

            // Cross-check full capacity for ETA (avoid using dual-cell half-capacity against full design)
            val fullCapacityForEstimate = if (capacityEstimate.dualCellSuspected) {
                effectiveDesignMah ?: capacityEstimate.fullMah
            } else {
                capacityEstimate.fullMah ?: effectiveDesignMah
            }

            val osChargeTimeMs = if (status == BatteryChargeStatus.CHARGING && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { batteryManager?.computeChargeTimeRemaining() }.getOrNull()?.takeIf { it > 0L }
            } else {
                null
            }

            val effectiveCurrentForEta = currentSmoothedMa ?: currentAvgRawMa ?: currentNowMa
            val hasOsChargeTime = osChargeTimeMs != null && (osChargeTimeMs / 60_000L) in 1L..960L
            // Show OS charge time immediately on tick 1; otherwise wait briefly for 2 samples unless hardware avg exists
            val etaIsStabilizing = when (status) {
                BatteryChargeStatus.CHARGING ->
                    !hasOsChargeTime && currentSmoother.sampleCount() < 2 && currentAvgRawMa == null
                BatteryChargeStatus.DISCHARGING ->
                    currentSmoother.sampleCount() < 2 && currentAvgRawMa == null
                else -> false
            }

            val (estimatedMinutesToFull, etaSourceLabel) = if (status == BatteryChargeStatus.CHARGING && levelPercent in 0..99 && !etaIsStabilizing) {
                BatteryAnalytics.resolveMinutesToFull(
                    levelPercent = levelPercent,
                    fullCapacityMah = fullCapacityForEstimate,
                    chargeCurrentMa = effectiveCurrentForEta,
                    powerSource = powerSource,
                    osChargeTimeMs = osChargeTimeMs,
                    activeSession = sessionUpdate.activeSession
                )
            } else if (status == BatteryChargeStatus.DISCHARGING && !etaIsStabilizing) {
                null to "Đo khi đang bật màn hình"
            } else {
                null to ""
            }

            val estimatedMinutesTo80 = if (status == BatteryChargeStatus.CHARGING && levelPercent in 0..79 && !etaIsStabilizing) {
                if (estimatedMinutesToFull != null && hasOsChargeTime) {
                    val pctTo80 = (80 - levelPercent).coerceAtLeast(1)
                    // Account for the slower 80..100% CV tail when scaling OS full-time down to 80%
                    val effectiveTailUnits = pctTo80.toFloat() + 20f * 1.55f
                    ((estimatedMinutesToFull.toFloat() * pctTo80.toFloat()) / effectiveTailUnits)
                        .roundToInt()
                        .coerceIn(1, estimatedMinutesToFull)
                } else {
                    BatteryAnalytics.estimateMinutesToTargetCcCv(
                        levelPercent = levelPercent,
                        targetPercent = 80,
                        fullCapacityMah = fullCapacityForEstimate,
                        chargeCurrentMa = effectiveCurrentForEta,
                        powerSource = powerSource
                    )
                }
            } else {
                null
            }

            val estimatedFullAtMs = estimatedMinutesToFull?.let { nowMs + it * 60_000L }

            val estimatedMinutesRemaining = if (status == BatteryChargeStatus.DISCHARGING && levelPercent > 0 && !etaIsStabilizing) {
                BatteryAnalytics.estimateMinutesRemaining(
                    levelPercent = levelPercent,
                    fullCapacityMah = fullCapacityForEstimate,
                    chargeCounterMah = chargeCounterMah,
                    dischargeCurrentMa = effectiveCurrentForEta
                )
            } else {
                null
            }

            val drainPercentPerHour = if (status == BatteryChargeStatus.DISCHARGING && !etaIsStabilizing) {
                BatteryAnalytics.estimateDrainPercentPerHour(
                    fullCapacityMah = fullCapacityForEstimate,
                    dischargeCurrentMa = effectiveCurrentForEta
                )
            } else {
                null
            }

            BatteryTelemetry(
                levelPercent = levelPercent,
                status = status,
                powerSource = powerSource,
                health = health,
                temperatureCelsius = tempC,
                voltageMv = voltageMv,
                currentNowMa = currentNowMa,
                currentAverageMa = currentAvgRawMa,
                currentSmoothedMa = currentSmoothedMa,
                powerWatts = powerWatts,
                powerSignedWatts = powerSignedWatts,
                powerSmoothedWatts = powerSmoothedWatts,
                chargeCounterMah = chargeCounterMah,
                maxDesignCapacityMah = effectiveDesignMah,
                autoDetectedDesignCapacityMah = autoDesignCapacityMah,
                isDesignCapacityCustom = isDesignCustom,
                estimatedFullCapacityMah = capacityEstimate.fullMah,
                estimatedHealthPercent = capacityEstimate.healthPercent,
                estimatedWearPercent = capacityEstimate.wearPercent,
                estimatedMinutesToFull = estimatedMinutesToFull,
                estimatedMinutesTo80 = estimatedMinutesTo80,
                estimatedFullAtMs = estimatedFullAtMs,
                estimatedMinutesRemaining = estimatedMinutesRemaining,
                drainPercentPerHour = drainPercentPerHour,
                etaIsStabilizing = etaIsStabilizing,
                etaSourceLabel = etaSourceLabel,
                healthConfidence = capacityEstimate.confidence,
                dualCellSuspected = capacityEstimate.dualCellSuspected,
                calibratedSessionCount = updatedSessions.count { it.deltaPercent >= 15 },
                activeChargeSession = sessionUpdate.activeSession,
                capacitySourceLabel = capacityEstimate.sourceLabel,
                technology = technology,
                isCharging = isCharging
            )
        } catch (_: Exception) {
            BatteryTelemetry()
        }
    }

    private fun readCachedDesignCapacityMah(): Int? {
        if (didAttemptDesignCapacity) return cachedDesignCapacityMah
        didAttemptDesignCapacity = true

        // 1. Check standard Linux power_supply sysfs (no root needed on many kernels)
        val sysfsDesign = readCapacityFromSysfs(
            "/sys/class/power_supply/battery/charge_full_design",
            "/sys/class/power_supply/bms/charge_full_design"
        )
        if (sysfsDesign != null) {
            cachedDesignCapacityMah = sysfsDesign
            return sysfsDesign
        }

        // 2. Safe read-only PowerProfile fallback for OEM design capacity (mAh)
        cachedDesignCapacityMah = try {
            val clazz = Class.forName("com.android.internal.os.PowerProfile")
            val ctor = clazz.getConstructor(Context::class.java)
            val instance = ctor.newInstance(appContext)
            val method = clazz.getMethod("getBatteryCapacity")
            val cap = (method.invoke(instance) as? Double)?.roundToInt()
            if (cap != null && cap in 800..25_000) cap else null
        } catch (_: Exception) {
            null
        }
        return cachedDesignCapacityMah
    }

    private fun readCachedSysfsFullCapacityMah(): Int? {
        val now = SystemClock.elapsedRealtime()
        if (cachedSysfsFullCapacityAtMs > 0L && (now - cachedSysfsFullCapacityAtMs) < FULL_CAPACITY_CACHE_MS) {
            return cachedSysfsFullCapacityMah
        }
        val sysfsFull = readCapacityFromSysfs(
            "/sys/class/power_supply/battery/charge_full",
            "/sys/class/power_supply/bms/charge_full"
        )
        cachedSysfsFullCapacityMah = sysfsFull
        cachedSysfsFullCapacityAtMs = now
        return sysfsFull
    }

    private fun readCapacityFromSysfs(vararg paths: String): Int? {
        for (path in paths) {
            val file = File(path)
            if (!file.canRead()) continue
            val raw = runCatching { file.readText().trim().toLongOrNull() }.getOrNull() ?: continue
            if (raw <= 0L) continue
            val mah = if (raw >= 50_000L) (raw / 1000L).toInt() else raw.toInt()
            if (mah in 800..25_000) return mah
        }
        return null
    }

    private fun readNormalizedCurrentMa(
        property: Int,
        status: BatteryChargeStatus,
        voltageMv: Int?
    ): Int? {
        val bm = batteryManager ?: return null
        val raw = runCatching { bm.getIntProperty(property) }.getOrNull() ?: return null
        val (normalized, updatedUnit) = BatteryAnalytics.normalizeCurrentMa(
            raw = raw,
            status = status,
            knownUnitIsMicroAmps = detectedCurrentUnitIsMicroAmps,
            voltageMv = voltageMv
        )
        if (updatedUnit != null && updatedUnit != detectedCurrentUnitIsMicroAmps) {
            detectedCurrentUnitIsMicroAmps = updatedUnit
        }
        return normalized
    }

    private fun readThermalLevel(tempCelsius: Float?): ThermalLevel {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> return ThermalLevel.COOL
                PowerManager.THERMAL_STATUS_LIGHT -> return ThermalLevel.NORMAL
                PowerManager.THERMAL_STATUS_MODERATE -> return ThermalLevel.WARM
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> return ThermalLevel.HOT
            }
        }
        if (tempCelsius == null) return ThermalLevel.UNKNOWN
        return when {
            tempCelsius < 33f -> ThermalLevel.COOL
            tempCelsius < 38f -> ThermalLevel.NORMAL
            tempCelsius < 42f -> ThermalLevel.WARM
            else -> ThermalLevel.HOT
        }
    }

    private fun computeHealthScore(
        ramFreeFraction: Float,
        storageFreeFraction: Float,
        cpuUsagePercent: Int,
        thermalLevel: ThermalLevel,
        cleanableBytes: Long
    ): Int {
        // Transparent scoring: RAM 40%, Storage 30%, CPU/Thermal 20%, Cache cleanliness 10%
        val ramPts = (ramFreeFraction / 0.45f).coerceIn(0.15f, 1f) * 40f
        val storagePts = (storageFreeFraction / 0.25f).coerceIn(0.15f, 1f) * 30f
        val thermalPenalty = when (thermalLevel) {
            ThermalLevel.COOL -> 0f
            ThermalLevel.NORMAL -> 2f
            ThermalLevel.WARM -> 7f
            ThermalLevel.HOT -> 13f
            ThermalLevel.UNKNOWN -> 2f
        }
        val cpuPts = (20f - (cpuUsagePercent * 0.08f) - thermalPenalty).coerceIn(2f, 20f)
        val cachePenalty = (cleanableBytes.toFloat() / (120f * 1024f * 1024f)).coerceIn(0f, 1f) * 10f
        val cachePts = 10f - cachePenalty
        return (ramPts + storagePts + cpuPts + cachePts).roundToInt().coerceIn(20, 100)
    }

    private fun scanSafFolderForJunk(
        treeUriString: String,
        includeHiddenFiles: Boolean
    ): SafScanSummary? {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootName = rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Thư mục đã chọn" }

            val junkUris = ArrayList<String>(16)
            val junkItems = ArrayList<CleanItem>(16)
            var junkBytes = 0L

            val apkUris = ArrayList<String>(8)
            val apkItems = ArrayList<CleanItem>(8)
            var apkBytes = 0L

            val residualUris = ArrayList<String>(16)
            val residualItems = ArrayList<CleanItem>(16)
            var residualBytes = 0L

            val largeItems = ArrayList<CleanItem>(16)

            var visited = 0
            var hiddenCount = 0

            fun walk(parentDocId: String, parentLabel: String, depth: Int, inHiddenBranch: Boolean): Int {
                if (depth > 4 || visited >= MAX_SAF_ITEMS) return 1
                var childCount = 0
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                appContext.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext() && visited < MAX_SAF_ITEMS) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                        val isHidden = inHiddenBranch || name.startsWith(".")

                        // Respect user's hidden files/folders toggle
                        if (isHidden && !includeHiddenFiles) {
                            childCount++
                            continue
                        }

                        visited++
                        childCount++
                        val docUriStr = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val subCount = walk(docId, name.ifBlank { parentLabel }, depth + 1, isHidden)
                            if (subCount == 0 && name.isNotBlank()) {
                                if (isHidden) hiddenCount++
                                val kindLabel = if (isHidden) "Thư mục ẩn rỗng" else "Thư mục rỗng"
                                junkUris.add(docUriStr)
                                junkItems.add(
                                    CleanItem(
                                        id = docUriStr,
                                        name = name,
                                        subtitle = if (parentLabel.isNotBlank()) "$kindLabel • $parentLabel" else kindLabel,
                                        sizeBytes = 0L,
                                        isDirectory = true,
                                        isHidden = isHidden
                                    )
                                )
                            }
                        } else {
                            val lower = name.lowercase()
                            when {
                                JUNK_EXTENSIONS.any { lower.endsWith(it) } ||
                                    lower.startsWith(".thumbdata") -> {
                                    if (isHidden) hiddenCount++
                                    val kindLabel = if (isHidden) "Tệp ẩn tạm" else "Tệp tạm"
                                    junkUris.add(docUriStr)
                                    junkBytes += size
                                    junkItems.add(
                                        CleanItem(
                                            id = docUriStr,
                                            name = name.ifBlank { "Tệp rác" },
                                            subtitle = if (parentLabel.isNotBlank()) "$kindLabel • $parentLabel" else kindLabel,
                                            sizeBytes = size,
                                            isHidden = isHidden
                                        )
                                    )
                                }
                                APK_EXTENSIONS.any { lower.endsWith(it) } -> {
                                    if (isHidden) hiddenCount++
                                    val kindLabel = if (isHidden) "APK ẩn" else "Gói cài đặt"
                                    apkUris.add(docUriStr)
                                    apkBytes += size
                                    apkItems.add(
                                        CleanItem(
                                            id = docUriStr,
                                            name = name.ifBlank { "Gói APK" },
                                            subtitle = if (parentLabel.isNotBlank()) "$kindLabel • $parentLabel" else kindLabel,
                                            sizeBytes = size,
                                            isHidden = isHidden
                                        )
                                    )
                                }
                                RESIDUAL_EXTENSIONS.any { lower.endsWith(it) } || size == 0L -> {
                                    if (isHidden) hiddenCount++
                                    val kindLabel = when {
                                        size == 0L && isHidden -> "Tệp ẩn rỗng 0B"
                                        size == 0L -> "Tệp rỗng 0B"
                                        isHidden -> "Tệp ẩn tải dở"
                                        else -> "Tệp tải dở"
                                    }
                                    residualUris.add(docUriStr)
                                    residualBytes += size
                                    residualItems.add(
                                        CleanItem(
                                            id = docUriStr,
                                            name = name.ifBlank { "Tệp tải dở" },
                                            subtitle = if (parentLabel.isNotBlank() && size > 0L) "$kindLabel • $parentLabel" else kindLabel,
                                            sizeBytes = size,
                                            isHidden = isHidden
                                        )
                                    )
                                }
                                size >= LARGE_FILE_THRESHOLD_BYTES -> {
                                    if (isHidden) hiddenCount++
                                    val kindLabel = if (isHidden) "Tệp ẩn lớn" else "Tệp lớn"
                                    largeItems.add(
                                        CleanItem(
                                            id = docUriStr,
                                            name = name.ifBlank { "Tệp lớn" },
                                            subtitle = if (parentLabel.isNotBlank()) "$kindLabel • $parentLabel" else kindLabel,
                                            sizeBytes = size,
                                            isHidden = isHidden
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                return childCount
            }

            walk(rootDocId, rootName, 0, inHiddenBranch = false)

            val sortedJunk = junkItems.sortedWith(compareByDescending<CleanItem> { it.sizeBytes }.thenBy { it.isDirectory })
            val sortedApk = apkItems.sortedByDescending { it.sizeBytes }
            val sortedResidual = residualItems.sortedByDescending { it.sizeBytes }
            val sortedLarge = largeItems.sortedByDescending { it.sizeBytes }.take(40)

            SafScanSummary(
                treeUri = treeUriString,
                folderName = rootName,
                junkBucket = SafCategoryBucket(
                    fileCount = junkUris.size,
                    totalBytes = junkBytes,
                    docUris = junkUris,
                    sampleNames = sortedJunk.take(5).map { it.name },
                    items = sortedJunk
                ),
                apkBucket = SafCategoryBucket(
                    fileCount = apkUris.size,
                    totalBytes = apkBytes,
                    docUris = apkUris,
                    sampleNames = sortedApk.take(5).map { it.name },
                    items = sortedApk
                ),
                residualBucket = SafCategoryBucket(
                    fileCount = residualUris.size,
                    totalBytes = residualBytes,
                    docUris = residualUris,
                    sampleNames = sortedResidual.take(5).map { it.name },
                    items = sortedResidual
                ),
                largeFilesBucket = SafCategoryBucket(
                    fileCount = sortedLarge.size,
                    totalBytes = sortedLarge.sumOf { it.sizeBytes },
                    docUris = sortedLarge.map { it.id },
                    sampleNames = sortedLarge.take(5).map { it.name },
                    items = sortedLarge
                ),
                includesHidden = includeHiddenFiles,
                hiddenItemCount = hiddenCount
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun deleteSafBucket(
        bucket: SafCategoryBucket,
        excludedItemIds: Set<String>
    ): Pair<Int, Long> {
        var deleted = 0
        var freed = 0L
        val itemSizeMap = bucket.items.associate { it.id to (if (it.isDirectory) 0L else it.sizeBytes) }
        for (docUriStr in bucket.docUris) {
            if (docUriStr in excludedItemIds) continue
            try {
                val uri = Uri.parse(docUriStr)
                var fileSize = itemSizeMap[docUriStr] ?: 0L
                appContext.contentResolver.query(
                    uri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE
                    ),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val mime = if (!c.isNull(0)) c.getString(0).orEmpty() else ""
                        fileSize = when {
                            mime == DocumentsContract.Document.MIME_TYPE_DIR -> 0L
                            !c.isNull(1) -> c.getLong(1).coerceAtLeast(0L)
                            else -> itemSizeMap[docUriStr] ?: 0L
                        }
                    }
                }
                if (DocumentsContract.deleteDocument(appContext.contentResolver, uri)) {
                    deleted++
                    freed += fileSize
                }
            } catch (_: Exception) {
                // Skip protected or already deleted file
            }
        }
        return deleted to freed
    }

    fun hasUsageStatsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    appContext.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    appContext.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun createUsageAccessIntent(): Intent {
        val packageSpecific = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${appContext.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (packageSpecific.resolveActivity(appContext.packageManager) != null) {
            packageSpecific
        } else {
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun createAppDetailsIntent(packageName: String): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Scans launcher-visible apps using targeted <queries> + StorageStatsManager (API 26+).
     * Never stores Bitmaps in state; Compose loads icons lazily per visible row.
     */
    suspend fun scanInstalledAppsCache(maxApps: Int = DEFAULT_MAX_CACHE_APPS): AppCacheScanState = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return@withContext AppCacheScanState(
                hasPermission = false,
                isScanning = false,
                isSupportedApi = false,
                items = emptyList(),
                lastScannedAtMs = System.currentTimeMillis()
            )
        }
        val granted = hasUsageStatsPermission()
        if (!granted) {
            return@withContext AppCacheScanState(
                hasPermission = false,
                isScanning = false,
                isSupportedApi = true,
                items = emptyList(),
                lastScannedAtMs = System.currentTimeMillis()
            )
        }

        val pm = appContext.packageManager
        val statsManager = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            ?: return@withContext AppCacheScanState(
                hasPermission = true,
                isScanning = false,
                isSupportedApi = false,
                items = emptyList(),
                lastScannedAtMs = System.currentTimeMillis()
            )

        val userHandle = Process.myUserHandle()
        val ownPkg = appContext.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val resolveInfos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val seenPackages = mutableSetOf<String>()
        val results = mutableListOf<AppCacheItem>()

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == ownPkg || !seenPackages.add(pkg)) continue
            val cacheBytes = try {
                val stats = statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, userHandle)
                stats.cacheBytes.coerceAtLeast(0L)
            } catch (_: Exception) {
                0L
            }
            if (cacheBytes <= 0L) continue
            val label = runCatching {
                info.loadLabel(pm).toString().ifBlank { pkg }
            }.getOrDefault(pkg)
            results.add(
                AppCacheItem(
                    packageName = pkg,
                    appLabel = label,
                    cacheBytes = cacheBytes
                )
            )
        }

        val sorted = results.sortedByDescending { it.cacheBytes }.take(maxApps)
        AppCacheScanState(
            hasPermission = true,
            isScanning = false,
            isSupportedApi = true,
            items = sorted,
            lastScannedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Lists recently active launcher apps via UsageStatsManager (no root, no Accessibility).
     * Android 5+/7+ blocks reading other apps' exact RAM PSS without root, so we NEVER fake MB values.
     */
    suspend fun scanRecentActiveApps(maxApps: Int = 20): TaskManagerState = withContext(Dispatchers.IO) {
        val ownRam = readOwnAppMemoryBytes()
        val granted = hasUsageStatsPermission()
        if (!granted) {
            return@withContext TaskManagerState(
                hasPermission = false,
                isScanning = false,
                ownRamBytes = ownRam,
                items = emptyList(),
                lastScannedAtMs = System.currentTimeMillis()
            )
        }

        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext TaskManagerState(
                hasPermission = true,
                isScanning = false,
                ownRamBytes = ownRam,
                items = emptyList(),
                lastScannedAtMs = System.currentTimeMillis()
            )

        val now = System.currentTimeMillis()
        val windowStart = now - 24L * 60L * 60L * 1000L
        val statsMap = runCatching {
            usm.queryAndAggregateUsageStats(windowStart, now)
        }.getOrDefault(emptyMap())

        val pm = appContext.packageManager
        val ownPkg = appContext.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherApps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = mutableSetOf<String>()
        val items = mutableListOf<RunningAppProcessItem>()

        for (info in launcherApps) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == ownPkg || !seen.add(pkg)) continue
            val usage = statsMap[pkg] ?: continue
            if (usage.lastTimeUsed <= windowStart) continue

            val label = runCatching {
                info.loadLabel(pm).toString().ifBlank { pkg }
            }.getOrDefault(pkg)

            items.add(
                RunningAppProcessItem(
                    packageName = pkg,
                    appLabel = label,
                    lastUsedTimeMs = usage.lastTimeUsed,
                    foregroundTimeMs = usage.totalTimeInForeground.coerceAtLeast(0L),
                    isRecent = (now - usage.lastTimeUsed) <= 15L * 60L * 1000L
                )
            )
        }

        TaskManagerState(
            hasPermission = true,
            isScanning = false,
            ownRamBytes = ownRam,
            items = items.sortedByDescending { it.lastUsedTimeMs }.take(maxApps),
            lastScannedAtMs = now
        )
    }

    /**
     * Calls killBackgroundProcesses for a single package and returns the real measured availMem delta.
     */
    suspend fun endAppBackgroundTask(packageName: String): Long = withContext(Dispatchers.IO) {
        val before = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }.availMem
        runCatching { activityManager.killBackgroundProcesses(packageName) }
        delay(120L)
        val after = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }.availMem
        (after - before).coerceAtLeast(0L)
    }

    /**
     * Calls killBackgroundProcesses for multiple packages and returns (countSent, realAvailMemDeltaBytes).
     */
    suspend fun endAllBackgroundTasks(packageNames: List<String>): Pair<Int, Long> = withContext(Dispatchers.IO) {
        if (packageNames.isEmpty()) return@withContext 0 to 0L
        val before = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }.availMem
        var count = 0
        for (pkg in packageNames) {
            runCatching {
                activityManager.killBackgroundProcesses(pkg)
                count++
            }
        }
        delay(180L)
        val after = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }.availMem
        count to (after - before).coerceAtLeast(0L)
    }

    private fun buildDeviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        return if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model".trim()
    }

    companion object {
        const val DEFAULT_MAX_CACHE_APPS = 25
        // Treat devices <= 2.2 GB RAM as low-RAM friendly devices (catches 1GB, 1.5GB, 2GB phones)
        private const val LOW_RAM_BYTES_CUTOFF = 2_350L * 1024L * 1024L
        private const val FULL_CAPACITY_CACHE_MS = 60_000L
        private const val MAX_SAF_ITEMS = 1200
        private const val LARGE_FILE_THRESHOLD_BYTES = 25L * 1024L * 1024L
        private val JUNK_EXTENSIONS = listOf(
            ".tmp", ".temp", ".log", ".bak", ".cache", ".old", ".crash", ".dmp", ".exo", ".chk", ".swp"
        )
        private val APK_EXTENSIONS = listOf(".apk", ".apks", ".xapk")
        private val RESIDUAL_EXTENSIONS = listOf(".part", ".crdownload", ".download", ".partial")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}

enum class SystemShortcutType {
    STORAGE,
    APPS,
    BATTERY_SAVER,
    DISPLAY
}
