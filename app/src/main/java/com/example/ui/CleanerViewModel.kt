package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.FormatUtils
import com.example.data.SystemMetricsRepository
import com.example.data.SystemPreferences
import com.example.data.SystemShortcutType
import com.example.model.AppCacheFilter
import com.example.model.AppCacheScanState
import com.example.model.AppPreferences
import com.example.model.AppTab
import com.example.model.BatteryChargeSession
import com.example.model.BatteryConfidence
import com.example.model.BatteryHealthSample
import com.example.model.ChargeChartMode
import com.example.model.CleanHistoryEntry
import com.example.model.CleanItemCategory
import com.example.model.CleanResult
import com.example.model.CleanSelection
import com.example.model.MetricSample
import com.example.model.RefreshHudPosition
import com.example.model.SystemSnapshot
import com.example.model.TaskManagerState
import com.example.model.ThemeMode
import com.example.worker.HealthCheckWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class CleanerUiState(
    val activeTab: AppTab = AppTab.DASHBOARD,
    val snapshot: SystemSnapshot = SystemSnapshot(),
    val preferences: AppPreferences = AppPreferences(),
    val selection: CleanSelection = CleanSelection(),
    val isInitialLoading: Boolean = true,
    val isScanning: Boolean = false,
    val isCleaning: Boolean = false,
    val cleanProgressLabel: String = "",
    val latestResult: CleanResult? = null,
    val showResultDialog: Boolean = false,
    val snackMessage: String? = null,
    val telemetrySamples: List<MetricSample> = emptyList(),
    val chargeChartMode: ChargeChartMode = ChargeChartMode.CURRENT_MA,
    val appCacheState: AppCacheScanState = AppCacheScanState(),
    val appCacheFilter: AppCacheFilter = AppCacheFilter.ALL,
    val selectedAppCachePackages: Set<String> = emptySet(),
    val pendingAppQueue: List<String> = emptyList(),
    val sessionCacheFreedBytes: Long = 0L,
    val taskManagerState: TaskManagerState = TaskManagerState()
)

class CleanerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SystemMetricsRepository(application)
    private val preferencesStore = SystemPreferences(application)

    private val _uiState = MutableStateFlow(CleanerUiState())
    val uiState: StateFlow<CleanerUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var isForeground: Boolean = false
    private var snapshotGeneration: Long = 0L

    init {
        val defaultLowRam = repository.isLowRamHardware()
        val loadedPrefs = preferencesStore.load(defaultLowRam)
        _uiState.update { it.copy(preferences = loadedPrefs) }
        HealthCheckWorker.syncSchedule(
            context = application,
            smartAlertsEnabled = loadedPrefs.smartAlertsEnabled,
            chargeAlertEnabled = loadedPrefs.chargeAlertEnabled,
            weakChargerAlertEnabled = loadedPrefs.weakChargerAlertEnabled
        )

        viewModelScope.launch {
            if (loadedPrefs.autoTrimCacheOnLaunch) {
                repository.autoTrimCacheIfNeeded()
            }
            refreshSnapshot(showSpinner = false)
            _uiState.update { it.copy(isInitialLoading = false) }
        }
    }

    fun onStart() {
        isForeground = true
        if (_uiState.value.activeTab == AppTab.CLEAN) {
            refreshInstalledAppsCache()
            refreshTaskManager()
        }
        restartPolling()
    }

    fun onStop() {
        isForeground = false
        pollingJob?.cancel()
        pollingJob = null
    }

    fun selectTab(tab: AppTab) {
        val previous = _uiState.value.activeTab
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.CLEAN && previous != AppTab.CLEAN) {
            // Refresh storage, SAF, installed app caches & Mini Task Manager once when entering Clean tab
            refreshSnapshot(showSpinner = false, includeStorageScan = true, includeSafScan = true)
            refreshInstalledAppsCache()
            refreshTaskManager()
        }
        restartPolling()
    }

    fun setChargeChartMode(mode: ChargeChartMode) {
        _uiState.update { it.copy(chargeChartMode = mode) }
    }

    fun refreshSnapshot(
        showSpinner: Boolean = true,
        includeStorageScan: Boolean = true,
        includeSafScan: Boolean = true
    ) {
        viewModelScope.launch {
            if (showSpinner) {
                _uiState.update { it.copy(isScanning = true) }
            }
            val reqGen = ++snapshotGeneration
            val current = _uiState.value
            val snap = collectSnapshotWithPrefs(
                prefs = current.preferences,
                includeStorageScan = includeStorageScan,
                includeSafScan = includeSafScan,
                previousSnapshot = current.snapshot
            )
            val batterySideEffects = persistBatterySideEffects(snap)
            val latestPrefs = _uiState.value.preferences
            HealthCheckWorker.checkAndPostChargeAlerts(
                context = getApplication(),
                prefs = preferencesStore,
                chargeAlertEnabled = latestPrefs.chargeAlertEnabled,
                chargeTargetPercent = latestPrefs.chargeAlertTargetPercent,
                weakChargerAlertEnabled = latestPrefs.weakChargerAlertEnabled,
                levelPercent = snap.battery.levelPercent,
                status = snap.battery.status,
                powerSource = snap.battery.powerSource,
                powerWatts = snap.battery.powerWatts
            )
            _uiState.update { state ->
                if (reqGen < snapshotGeneration || state.isCleaning) {
                    // Ignore stale snapshot if a newer refresh or clean finished in the meantime
                    return@update state.copy(
                        preferences = applyBatterySideEffects(state.preferences, batterySideEffects),
                        isScanning = false,
                        isInitialLoading = false
                    )
                }
                val nextSelection = if (includeStorageScan || includeSafScan) {
                    buildAutoSelection(snap, state.snapshot, state.selection)
                } else {
                    state.selection
                }
                state.copy(
                    snapshot = snap,
                    preferences = applyBatterySideEffects(state.preferences, batterySideEffects),
                    selection = nextSelection,
                    isScanning = false,
                    isInitialLoading = false,
                    telemetrySamples = appendSample(
                        existing = state.telemetrySamples,
                        snap = snap,
                        ultraLiteMode = state.preferences.ultraLiteMode
                    )
                )
            }
        }
    }

    private data class BatterySideEffects(
        val updatedHealthHistory: List<BatteryHealthSample>? = null,
        val updatedSessions: List<BatteryChargeSession>? = null,
        val detectedUnitIsMicroAmps: Boolean? = null
    )

    private suspend fun collectSnapshotWithPrefs(
        prefs: AppPreferences,
        includeStorageScan: Boolean,
        includeSafScan: Boolean,
        previousSnapshot: SystemSnapshot?
    ): SystemSnapshot = repository.collectSnapshot(
        safTreeUri = prefs.selectedSafUri,
        includeStorageScan = includeStorageScan,
        includeSafScan = includeSafScan,
        includeHiddenFiles = prefs.showHiddenFiles,
        customDesignCapacityMah = prefs.customDesignCapacityMah,
        calibratedSessions = prefs.batteryChargeSessions,
        knownCurrentUnitIsMicroAmps = prefs.currentUnitIsMicroAmps,
        previousSnapshot = previousSnapshot
    )

    private fun persistBatterySideEffects(snap: SystemSnapshot): BatterySideEffects {
        val detectedUnit = repository.getDetectedCurrentUnitIsMicroAmps()
        val persistedUnit = _uiState.value.preferences.currentUnitIsMicroAmps
        val unitToSave = if (detectedUnit != null && detectedUnit != persistedUnit) {
            preferencesStore.setCurrentUnitIsMicroAmps(detectedUnit)
            detectedUnit
        } else {
            null
        }

        val finalizedSession = repository.consumeFinalizedChargeSession()
        val updatedSessions = finalizedSession?.let { preferencesStore.addBatteryChargeSession(it) }

        // Only log daily battery health trend points from MEDIUM or HIGH confidence sources
        val isReliableHealth = snap.battery.healthConfidence == BatteryConfidence.HIGH ||
            snap.battery.healthConfidence == BatteryConfidence.MEDIUM
        val updatedHistory = if (isReliableHealth && snap.battery.estimatedFullCapacityMah != null) {
            preferencesStore.recordBatteryHealthSample(
                snap.battery.estimatedFullCapacityMah,
                snap.battery.estimatedHealthPercent
            )
        } else {
            null
        }

        return BatterySideEffects(
            updatedHealthHistory = updatedHistory,
            updatedSessions = updatedSessions,
            detectedUnitIsMicroAmps = unitToSave
        )
    }

    private fun applyBatterySideEffects(prefs: AppPreferences, effects: BatterySideEffects): AppPreferences {
        if (effects.updatedHealthHistory == null &&
            effects.updatedSessions == null &&
            effects.detectedUnitIsMicroAmps == null
        ) {
            return prefs
        }
        return prefs.copy(
            batteryHealthHistory = effects.updatedHealthHistory ?: prefs.batteryHealthHistory,
            batteryChargeSessions = effects.updatedSessions ?: prefs.batteryChargeSessions,
            currentUnitIsMicroAmps = effects.detectedUnitIsMicroAmps ?: prefs.currentUnitIsMicroAmps
        )
    }

    fun setCustomDesignCapacityMah(capacityMah: Int?) {
        val clean = capacityMah?.takeIf { it in 800..25_000 }
        preferencesStore.setCustomDesignCapacityMah(clean)
        _uiState.update { state ->
            state.copy(
                preferences = state.preferences.copy(customDesignCapacityMah = clean),
                snackMessage = if (clean != null) {
                    "Đã đặt dung lượng thiết kế: $clean mAh"
                } else {
                    "Đã quay về dung lượng tự nhận diện"
                }
            )
        }
        refreshSnapshot(showSpinner = false, includeStorageScan = false, includeSafScan = false)
    }

    fun resetBatteryCalibration() {
        preferencesStore.clearBatteryCalibration()
        repository.resetBatteryCalibrationState()
        _uiState.update { state ->
            state.copy(
                preferences = state.preferences.copy(
                    batteryChargeSessions = emptyList(),
                    batteryHealthHistory = emptyList()
                ),
                snackMessage = "Đã đặt lại dữ liệu hiệu chuẩn pin"
            )
        }
        refreshSnapshot(showSpinner = false, includeStorageScan = false, includeSafScan = false)
    }

    private fun buildAutoSelection(
        snap: SystemSnapshot,
        previousSnap: SystemSnapshot,
        current: CleanSelection
    ): CleanSelection {
        val saf = snap.safSummary
        val prevSaf = previousSnap.safSummary
        val isNewSafFolder = saf?.treeUri != prevSaf?.treeUri
        val validIds = buildSet {
            snap.cacheItems.forEach { add(it.id) }
            saf?.junkBucket?.items?.forEach { add(it.id) }
            saf?.apkBucket?.items?.forEach { add(it.id) }
            saf?.residualBucket?.items?.forEach { add(it.id) }
            saf?.largeFilesBucket?.items?.forEach { add(it.id) }
        }

        val newCache = snap.appCacheBytes > 0L
        val prevCache = previousSnap.appCacheBytes > 0L
        val newJunk = (saf?.junkBucket?.fileCount ?: 0) > 0
        val prevJunk = (prevSaf?.junkBucket?.fileCount ?: 0) > 0
        val newApk = (saf?.apkBucket?.fileCount ?: 0) > 0
        val prevApk = (prevSaf?.apkBucket?.fileCount ?: 0) > 0
        val newResidual = (saf?.residualBucket?.fileCount ?: 0) > 0
        val prevResidual = (prevSaf?.residualBucket?.fileCount ?: 0) > 0

        // Only auto-check categories that transition 0 -> >0 (or on a newly picked SAF folder)
        // so categories the user manually unchecked stay unchecked across tab switches / rescans.
        return current.copy(
            includeAppCache = newCache && (current.includeAppCache || !prevCache),
            includeSafJunk = newJunk && (current.includeSafJunk || !prevJunk || isNewSafFolder),
            includeSafApk = newApk && (current.includeSafApk || !prevApk || isNewSafFolder),
            includeSafResidual = newResidual && (current.includeSafResidual || !prevResidual || isNewSafFolder),
            // Never auto-select large files; user reviews & explicitly checks them
            includeSafLarge = current.includeSafLarge && (saf?.largeFilesBucket?.fileCount ?: 0) > 0,
            excludedItemIds = current.excludedItemIds.intersect(validIds)
        )
    }

    fun clearTelemetrySamples() {
        val currentSnap = _uiState.value.snapshot
        _uiState.update {
            it.copy(
                telemetrySamples = if (currentSnap.timestampMs > 0L) {
                    listOf(snapshotToSample(currentSnap))
                } else {
                    emptyList()
                },
                snackMessage = "Đã đặt lại biểu đồ theo dõi"
            )
        }
    }

    private fun snapshotToSample(snap: SystemSnapshot): MetricSample = MetricSample(
        timestampMs = snap.timestampMs,
        ramPercent = snap.ramUsedFraction * 100f,
        tempCelsius = snap.battery.temperatureCelsius,
        currentMa = snap.battery.currentNowMa,
        voltageMv = snap.battery.voltageMv,
        powerWatts = snap.battery.powerSignedWatts,
        isCharging = snap.battery.isCharging
    )

    private fun maxTelemetrySamples(ultraLiteMode: Boolean): Int =
        if (ultraLiteMode) MAX_TELEMETRY_SAMPLES_LITE else MAX_TELEMETRY_SAMPLES

    private fun appendSample(
        existing: List<MetricSample>,
        snap: SystemSnapshot,
        ultraLiteMode: Boolean
    ): List<MetricSample> {
        if (snap.timestampMs <= 0L) return existing
        val limit = maxTelemetrySamples(ultraLiteMode)
        val next = snapshotToSample(snap)
        val combined = existing + next
        return if (combined.size > limit) {
            combined.takeLast(limit)
        } else {
            combined
        }
    }

    fun runQuickClean() {
        val hasSaf = !_uiState.value.preferences.selectedSafUri.isNullOrBlank()
        val saf = _uiState.value.snapshot.safSummary
        val selection = CleanSelection(
            includeAppCache = true,
            includeSafJunk = hasSaf && (saf?.junkBucket?.fileCount ?: 0) > 0,
            includeSafApk = false, // Never auto-delete APK installers in 1-tap quick clean without user review
            includeSafResidual = hasSaf && (saf?.residualBucket?.fileCount ?: 0) > 0,
            includeRamBoost = true,
            includeCpuOptimize = true
        )
        executeClean(selection, label = "Dọn nhanh tổng hợp")
    }

    /** Cleans ONLY checked storage categories — never touches RAM or CPU. */
    fun runStorageClean() {
        val raw = _uiState.value.selection
        val selection = raw.copy(includeRamBoost = false, includeCpuOptimize = false)
        if (!selection.anyStorageSelected) {
            _uiState.update { it.copy(snackMessage = "Vui lòng chọn ít nhất một mục bộ nhớ để dọn") }
            return
        }
        val parts = mutableListOf<String>()
        if (selection.includeAppCache) parts.add("Cache")
        if (selection.includeSafJunk) parts.add("Rác tạm")
        if (selection.includeSafApk) parts.add("APK")
        if (selection.includeSafResidual) parts.add("Rác thừa")
        if (selection.includeSafLarge) parts.add("Tệp lớn")
        executeClean(selection, label = "Bộ nhớ (${parts.joinToString(" + ")})")
    }

    fun runTargetedClean(includeCache: Boolean = false, includeRam: Boolean = false, includeCpu: Boolean = false) {
        val label = when {
            includeRam -> "Giải phóng RAM"
            includeCpu -> "Tối ưu CPU & Nhiệt"
            else -> "Dọn bộ nhớ"
        }
        executeClean(
            CleanSelection(
                includeAppCache = includeCache,
                includeSafJunk = includeCache && !_uiState.value.preferences.selectedSafUri.isNullOrBlank(),
                includeSafApk = false,
                includeSafResidual = false,
                includeRamBoost = includeRam,
                includeCpuOptimize = includeCpu
            ),
            label = label
        )
    }

    private fun executeClean(selection: CleanSelection, label: String) {
        if (_uiState.value.isCleaning) return
        viewModelScope.launch {
            val initialProgress = when {
                selection.anyStorageSelected && selection.includeRamBoost -> "Đang dọn bộ nhớ…"
                selection.anyStorageSelected -> "Đang dọn tệp rác & bộ nhớ đệm…"
                selection.includeRamBoost -> "Đang giải phóng RAM nền…"
                else -> "Đang tối ưu CPU & nhiệt độ…"
            }
            _uiState.update {
                it.copy(
                    isCleaning = true,
                    cleanProgressLabel = initialProgress
                )
            }

            if (selection.anyStorageSelected && selection.includeRamBoost) {
                delay(180L)
                _uiState.update { it.copy(cleanProgressLabel = "Đang giải phóng RAM & tối ưu CPU…") }
            }

            val prefs = _uiState.value.preferences
            val result = repository.performClean(
                selection = selection,
                safTreeUri = prefs.selectedSafUri,
                safSummary = _uiState.value.snapshot.safSummary,
                includeHiddenFiles = prefs.showHiddenFiles
            )

            val entry = CleanHistoryEntry(
                timestampMs = result.timestampMs,
                typeLabel = label,
                bytesFreed = result.bytesFreed,
                ramDeltaBytes = result.ramDeltaBytes
            )
            val (newTotal, newHistory) = preferencesStore.recordClean(entry, prefs.totalFreedBytes)
            val freshSnapshot = collectSnapshotWithPrefs(
                prefs = prefs,
                includeStorageScan = selection.anyStorageSelected,
                includeSafScan = selection.anySafSelected,
                previousSnapshot = _uiState.value.snapshot
            )
            snapshotGeneration++
            val batterySideEffects = persistBatterySideEffects(freshSnapshot)

            _uiState.update { state ->
                val updatedPrefs = applyBatterySideEffects(state.preferences, batterySideEffects).copy(
                    lastCleanTimestampMs = result.timestampMs,
                    totalFreedBytes = newTotal,
                    history = newHistory
                )
                state.copy(
                    isCleaning = false,
                    cleanProgressLabel = "",
                    snapshot = freshSnapshot,
                    selection = buildAutoSelection(freshSnapshot, state.snapshot, state.selection),
                    telemetrySamples = appendSample(
                        existing = state.telemetrySamples,
                        snap = freshSnapshot,
                        ultraLiteMode = updatedPrefs.ultraLiteMode
                    ),
                    latestResult = result,
                    showResultDialog = true,
                    preferences = updatedPrefs
                )
            }
        }
    }

    fun dismissResultDialog() {
        _uiState.update { it.copy(showResultDialog = false) }
    }

    fun clearSnackMessage() {
        _uiState.update { it.copy(snackMessage = null) }
    }

    fun toggleAppCacheSelection() {
        _uiState.update { state ->
            val ids = state.snapshot.cacheItems.map { it.id }.toSet()
            state.copy(
                selection = state.selection.copy(
                    includeAppCache = !state.selection.includeAppCache,
                    excludedItemIds = state.selection.excludedItemIds - ids
                )
            )
        }
    }

    fun toggleSafJunkSelection() {
        _uiState.update { state ->
            val ids = state.snapshot.safSummary?.junkBucket?.items?.map { it.id }?.toSet().orEmpty()
            state.copy(
                selection = state.selection.copy(
                    includeSafJunk = !state.selection.includeSafJunk,
                    excludedItemIds = state.selection.excludedItemIds - ids
                )
            )
        }
    }

    fun toggleSafApkSelection() {
        _uiState.update { state ->
            val ids = state.snapshot.safSummary?.apkBucket?.items?.map { it.id }?.toSet().orEmpty()
            state.copy(
                selection = state.selection.copy(
                    includeSafApk = !state.selection.includeSafApk,
                    excludedItemIds = state.selection.excludedItemIds - ids
                )
            )
        }
    }

    fun toggleSafResidualSelection() {
        _uiState.update { state ->
            val ids = state.snapshot.safSummary?.residualBucket?.items?.map { it.id }?.toSet().orEmpty()
            state.copy(
                selection = state.selection.copy(
                    includeSafResidual = !state.selection.includeSafResidual,
                    excludedItemIds = state.selection.excludedItemIds - ids
                )
            )
        }
    }

    fun toggleSafLargeSelection() {
        _uiState.update { state ->
            val ids = state.snapshot.safSummary?.largeFilesBucket?.items?.map { it.id }?.toSet().orEmpty()
            state.copy(
                selection = state.selection.copy(
                    includeSafLarge = !state.selection.includeSafLarge,
                    excludedItemIds = state.selection.excludedItemIds - ids
                )
            )
        }
    }

    fun toggleCleanItem(category: CleanItemCategory, itemId: String) {
        _uiState.update { state ->
            val sel = state.selection
            val categoryItems = when (category) {
                CleanItemCategory.CACHE -> state.snapshot.cacheItems
                CleanItemCategory.JUNK -> state.snapshot.safSummary?.junkBucket?.items.orEmpty()
                CleanItemCategory.APK -> state.snapshot.safSummary?.apkBucket?.items.orEmpty()
                CleanItemCategory.RESIDUAL -> state.snapshot.safSummary?.residualBucket?.items.orEmpty()
                CleanItemCategory.LARGE -> state.snapshot.safSummary?.largeFilesBucket?.items.orEmpty()
            }
            val categoryIds = categoryItems.map { it.id }.toSet()
            val isCatChecked = when (category) {
                CleanItemCategory.CACHE -> sel.includeAppCache
                CleanItemCategory.JUNK -> sel.includeSafJunk
                CleanItemCategory.APK -> sel.includeSafApk
                CleanItemCategory.RESIDUAL -> sel.includeSafResidual
                CleanItemCategory.LARGE -> sel.includeSafLarge
            }

            val nextChecked: Boolean
            val nextExcluded: Set<String>
            if (!isCatChecked) {
                // Turning one item ON from an unchecked category selects only that item
                nextChecked = true
                nextExcluded = (sel.excludedItemIds - itemId) + (categoryIds - itemId)
            } else if (itemId in sel.excludedItemIds) {
                nextChecked = true
                nextExcluded = sel.excludedItemIds - itemId
            } else {
                val updated = sel.excludedItemIds + itemId
                if (categoryIds.isNotEmpty() && categoryIds.all { it in updated }) {
                    nextChecked = false
                    nextExcluded = updated - categoryIds
                } else {
                    nextChecked = true
                    nextExcluded = updated
                }
            }

            val nextSel = when (category) {
                CleanItemCategory.CACHE -> sel.copy(includeAppCache = nextChecked, excludedItemIds = nextExcluded)
                CleanItemCategory.JUNK -> sel.copy(includeSafJunk = nextChecked, excludedItemIds = nextExcluded)
                CleanItemCategory.APK -> sel.copy(includeSafApk = nextChecked, excludedItemIds = nextExcluded)
                CleanItemCategory.RESIDUAL -> sel.copy(includeSafResidual = nextChecked, excludedItemIds = nextExcluded)
                CleanItemCategory.LARGE -> sel.copy(includeSafLarge = nextChecked, excludedItemIds = nextExcluded)
            }
            state.copy(selection = nextSel)
        }
    }

    fun toggleRamSelection() {
        _uiState.update { it.copy(selection = it.selection.copy(includeRamBoost = !it.selection.includeRamBoost)) }
    }

    fun toggleCpuSelection() {
        _uiState.update { it.copy(selection = it.selection.copy(includeCpuOptimize = !it.selection.includeCpuOptimize)) }
    }

    fun onSafFolderPicked(uri: Uri?) {
        if (uri == null) return
        repository.persistSafFolderPermission(uri)
        val uriStr = uri.toString()
        preferencesStore.setSafUri(uriStr)
        _uiState.update {
            it.copy(
                preferences = it.preferences.copy(selectedSafUri = uriStr),
                snackMessage = "Đã thêm thư mục quét tệp tạm an toàn"
            )
        }
        refreshSnapshot(showSpinner = true, includeStorageScan = true, includeSafScan = true)
    }

    fun clearSafFolder() {
        val current = _uiState.value.preferences.selectedSafUri ?: return
        repository.releaseSafFolderPermission(current)
        preferencesStore.setSafUri(null)
        _uiState.update { state ->
            val cacheIds = state.snapshot.cacheItems.map { it.id }.toSet()
            state.copy(
                preferences = state.preferences.copy(selectedSafUri = null),
                snapshot = state.snapshot.copy(safSummary = null),
                selection = state.selection.copy(
                    includeSafJunk = false,
                    includeSafApk = false,
                    includeSafResidual = false,
                    includeSafLarge = false,
                    excludedItemIds = state.selection.excludedItemIds.intersect(cacheIds)
                )
            )
        }
    }

    fun setUltraLiteMode(enabled: Boolean) {
        preferencesStore.setUltraLiteMode(enabled)
        _uiState.update { state ->
            val trimmedSamples = if (enabled && state.telemetrySamples.size > MAX_TELEMETRY_SAMPLES_LITE) {
                state.telemetrySamples.takeLast(MAX_TELEMETRY_SAMPLES_LITE)
            } else {
                state.telemetrySamples
            }
            state.copy(
                preferences = state.preferences.copy(ultraLiteMode = enabled),
                telemetrySamples = trimmedSamples
            )
        }
        restartPolling()
        if (enabled) {
            viewModelScope.launch {
                // Allow the toggle recomposition to settle before running a single cooperative GC pass
                delay(120L)
                val freshAppRam = repository.trimOwnHeapLight()
                _uiState.update { state ->
                    if (!state.preferences.ultraLiteMode) state
                    else state.copy(snapshot = state.snapshot.copy(appRamBytes = freshAppRam))
                }
            }
        }
    }

    fun setShowRefreshRateHud(enabled: Boolean) {
        preferencesStore.setShowRefreshRateHud(enabled)
        _uiState.update {
            it.copy(preferences = it.preferences.copy(showRefreshRateHud = enabled))
        }
    }

    fun setRefreshRateHudPosition(position: RefreshHudPosition) {
        preferencesStore.setRefreshRateHudPosition(position)
        _uiState.update {
            it.copy(preferences = it.preferences.copy(refreshRateHudPosition = position))
        }
    }

    fun setAutoTrimOnLaunch(enabled: Boolean) {
        preferencesStore.setAutoTrimOnLaunch(enabled)
        _uiState.update { it.copy(preferences = it.preferences.copy(autoTrimCacheOnLaunch = enabled)) }
    }

    fun setShowHiddenFiles(enabled: Boolean) {
        preferencesStore.setShowHiddenFiles(enabled)
        _uiState.update {
            it.copy(
                preferences = it.preferences.copy(showHiddenFiles = enabled),
                snackMessage = if (enabled) {
                    "Đã bật hiển thị tệp & thư mục ẩn khi quét"
                } else {
                    "Đã ẩn tệp & thư mục bắt đầu bằng dấu chấm"
                }
            )
        }
        if (!_uiState.value.preferences.selectedSafUri.isNullOrBlank()) {
            refreshSnapshot(showSpinner = true, includeStorageScan = false, includeSafScan = true)
        }
    }

    fun setSmartAlertsEnabled(enabled: Boolean) {
        preferencesStore.setSmartAlertsEnabled(enabled)
        _uiState.update {
            val updated = it.preferences.copy(smartAlertsEnabled = enabled)
            HealthCheckWorker.syncSchedule(
                context = getApplication(),
                smartAlertsEnabled = updated.smartAlertsEnabled,
                chargeAlertEnabled = updated.chargeAlertEnabled,
                weakChargerAlertEnabled = updated.weakChargerAlertEnabled
            )
            it.copy(
                preferences = updated,
                snackMessage = if (enabled) {
                    "Đã bật nhắc nhở kiểm tra định kỳ mỗi 3 giờ"
                } else {
                    null
                }
            )
        }
    }

    fun setChargeAlertEnabled(enabled: Boolean) {
        preferencesStore.setChargeAlertEnabled(enabled)
        _uiState.update {
            val updated = it.preferences.copy(chargeAlertEnabled = enabled)
            HealthCheckWorker.syncSchedule(
                context = getApplication(),
                smartAlertsEnabled = updated.smartAlertsEnabled,
                chargeAlertEnabled = updated.chargeAlertEnabled,
                weakChargerAlertEnabled = updated.weakChargerAlertEnabled
            )
            it.copy(
                preferences = updated,
                snackMessage = if (enabled) {
                    "Sẽ nhắc rút sạc khi pin đạt ${updated.chargeAlertTargetPercent}%"
                } else {
                    null
                }
            )
        }
    }

    fun setChargeAlertTarget(targetPercent: Int) {
        preferencesStore.setChargeAlertTargetPercent(targetPercent)
        _uiState.update {
            it.copy(
                preferences = it.preferences.copy(chargeAlertTargetPercent = targetPercent)
            )
        }
    }

    fun setWeakChargerAlertEnabled(enabled: Boolean) {
        preferencesStore.setWeakChargerAlertEnabled(enabled)
        _uiState.update {
            val updated = it.preferences.copy(weakChargerAlertEnabled = enabled)
            HealthCheckWorker.syncSchedule(
                context = getApplication(),
                smartAlertsEnabled = updated.smartAlertsEnabled,
                chargeAlertEnabled = updated.chargeAlertEnabled,
                weakChargerAlertEnabled = updated.weakChargerAlertEnabled
            )
            it.copy(
                preferences = updated,
                snackMessage = if (enabled) {
                    "Đã bật cảnh báo khi sạc AC/USB dưới 2,5 W"
                } else {
                    null
                }
            )
        }
    }

    fun refreshInstalledAppsCache() {
        if (_uiState.value.appCacheState.isScanning) return
        viewModelScope.launch {
            val previousItemsMap = _uiState.value.appCacheState.items.associate { it.packageName to it.cacheBytes }
            val hadPreviousScan = _uiState.value.appCacheState.lastScannedAtMs > 0L
            _uiState.update {
                it.copy(appCacheState = it.appCacheState.copy(isScanning = true))
            }
            val result = repository.scanInstalledAppsCache()
            _uiState.update { state ->
                val newItemsMap = result.items.associate { it.packageName to it.cacheBytes }
                // Measure real cache drop when returning from Android App Info screen.
                // If result hit the top-N cap, ignore packages missing from the new list
                // so an app pushed below rank #N isn't falsely counted as cleared.
                val resultHitCap = result.items.size >= SystemMetricsRepository.DEFAULT_MAX_CACHE_APPS
                val deltaFreed = if (hadPreviousScan && result.hasPermission) {
                    var sum = 0L
                    for ((pkg, prevBytes) in previousItemsMap) {
                        if (resultHitCap && pkg !in newItemsMap) continue
                        val afterBytes = newItemsMap[pkg] ?: 0L
                        if (prevBytes > afterBytes && (prevBytes - afterBytes) >= 64L * 1024L) {
                            sum += (prevBytes - afterBytes)
                        }
                    }
                    sum
                } else {
                    0L
                }
                val validPkgs = result.items.map { it.packageName }.toSet()
                val shouldAutoCheck = state.selectedAppCachePackages.isEmpty() &&
                    (!state.appCacheState.hasPermission && result.hasPermission || state.appCacheState.lastScannedAtMs == 0L)
                val nextSelected = if (shouldAutoCheck) {
                    validPkgs
                } else {
                    state.selectedAppCachePackages.intersect(validPkgs)
                }
                // Auto-skip apps whose cache is now practically empty (< 128 KB)
                val nextQueue = state.pendingAppQueue.filter { pkg ->
                    val b = newItemsMap[pkg] ?: 0L
                    b >= 128L * 1024L
                }
                state.copy(
                    appCacheState = result,
                    selectedAppCachePackages = nextSelected,
                    pendingAppQueue = nextQueue,
                    sessionCacheFreedBytes = state.sessionCacheFreedBytes + deltaFreed
                )
            }
        }
    }

    fun setAppCacheFilter(filter: AppCacheFilter) {
        _uiState.update { it.copy(appCacheFilter = filter) }
    }

    fun toggleSelectAllAppCache() {
        _uiState.update { state ->
            val visible = state.appCacheState.items
                .filter { it.cacheBytes >= state.appCacheFilter.minBytes }
                .map { it.packageName }
                .toSet()
            val allSelected = visible.isNotEmpty() && visible.all { it in state.selectedAppCachePackages }
            val next = if (allSelected) {
                state.selectedAppCachePackages - visible
            } else {
                state.selectedAppCachePackages + visible
            }
            state.copy(selectedAppCachePackages = next)
        }
    }

    fun toggleAppCachePackage(packageName: String) {
        _uiState.update { state ->
            val current = state.selectedAppCachePackages
            val next = if (packageName in current) current - packageName else current + packageName
            state.copy(selectedAppCachePackages = next)
        }
    }

    fun startAppCacheQueue(): String? {
        val state = _uiState.value
        val ordered = state.appCacheState.items
            .filter { it.cacheBytes >= state.appCacheFilter.minBytes && it.packageName in state.selectedAppCachePackages }
            .map { it.packageName }
        if (ordered.isEmpty()) return null
        val first = ordered.first()
        val remaining = ordered.drop(1)
        _uiState.update { it.copy(pendingAppQueue = remaining) }
        return first
    }

    fun popNextQueuedApp(): String? {
        val queue = _uiState.value.pendingAppQueue
        if (queue.isEmpty()) return null
        val next = queue.first()
        _uiState.update { it.copy(pendingAppQueue = queue.drop(1)) }
        return next
    }

    fun cancelAppCacheQueue() {
        _uiState.update { it.copy(pendingAppQueue = emptyList()) }
    }

    fun refreshTaskManager() {
        if (_uiState.value.taskManagerState.isScanning) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(taskManagerState = it.taskManagerState.copy(isScanning = true))
            }
            val result = repository.scanRecentActiveApps()
            _uiState.update { state ->
                val stoppedSet = state.taskManagerState.items
                    .filter { it.isStoppedByUser }
                    .map { it.packageName }
                    .toSet()
                val merged = result.copy(
                    sessionFreedRamBytes = state.taskManagerState.sessionFreedRamBytes,
                    items = result.items.map { item ->
                        if (item.packageName in stoppedSet && !item.isRecent) {
                            item.copy(isStoppedByUser = true)
                        } else {
                            item
                        }
                    }
                )
                state.copy(taskManagerState = merged)
            }
        }
    }

    fun endTask(packageName: String, appLabel: String) {
        if (_uiState.value.taskManagerState.isEndingTasks) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    taskManagerState = it.taskManagerState.copy(
                        isEndingTasks = true,
                        endingPackageName = packageName
                    )
                )
            }
            val delta = repository.endAppBackgroundTask(packageName)
            val snap = collectSnapshotWithPrefs(
                prefs = _uiState.value.preferences,
                includeStorageScan = false,
                includeSafScan = false,
                previousSnapshot = _uiState.value.snapshot
            )
            val msg = if (delta > 128L * 1024L) {
                "Đã dừng nền $appLabel (RAM +${FormatUtils.formatBytes(delta)})"
            } else {
                "Đã gửi lệnh dừng nền $appLabel"
            }
            _uiState.update { state ->
                state.copy(
                    snapshot = snap,
                    taskManagerState = state.taskManagerState.copy(
                        isEndingTasks = false,
                        endingPackageName = null,
                        sessionFreedRamBytes = state.taskManagerState.sessionFreedRamBytes + delta,
                        items = state.taskManagerState.items.map { item ->
                            if (item.packageName == packageName) item.copy(isStoppedByUser = true) else item
                        }
                    ),
                    snackMessage = msg
                )
            }
        }
    }

    fun endAllTasks() {
        if (_uiState.value.taskManagerState.isEndingTasks) return
        val pendingPkgs = _uiState.value.taskManagerState.items
            .filter { !it.isStoppedByUser }
            .map { it.packageName }
        if (pendingPkgs.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    taskManagerState = it.taskManagerState.copy(
                        isEndingTasks = true,
                        endingPackageName = null
                    )
                )
            }
            val (count, delta) = repository.endAllBackgroundTasks(pendingPkgs)
            val snap = collectSnapshotWithPrefs(
                prefs = _uiState.value.preferences,
                includeStorageScan = false,
                includeSafScan = false,
                previousSnapshot = _uiState.value.snapshot
            )
            val msg = if (delta > 128L * 1024L) {
                "Đã dừng nền $count ứng dụng (RAM +${FormatUtils.formatBytes(delta)})"
            } else {
                "Đã gửi lệnh dừng nền cho $count ứng dụng"
            }
            _uiState.update { state ->
                state.copy(
                    snapshot = snap,
                    taskManagerState = state.taskManagerState.copy(
                        isEndingTasks = false,
                        endingPackageName = null,
                        sessionFreedRamBytes = state.taskManagerState.sessionFreedRamBytes + delta,
                        items = state.taskManagerState.items.map { item ->
                            if (item.packageName in pendingPkgs) item.copy(isStoppedByUser = true) else item
                        }
                    ),
                    snackMessage = msg
                )
            }
        }
    }

    fun buildUsageAccessIntent(): Intent = repository.createUsageAccessIntent()

    fun buildAppDetailsIntent(packageName: String): Intent = repository.createAppDetailsIntent(packageName)

    fun showSnackMessage(message: String) {
        _uiState.update { it.copy(snackMessage = message) }
    }

    fun setThemeMode(mode: ThemeMode) {
        preferencesStore.setThemeMode(mode)
        _uiState.update { it.copy(preferences = it.preferences.copy(themeMode = mode)) }
    }

    fun clearHistory() {
        preferencesStore.clearHistory()
        _uiState.update {
            it.copy(
                preferences = it.preferences.copy(history = emptyList()),
                snackMessage = "Đã xóa lịch sử dọn dẹp"
            )
        }
    }

    fun buildShortcutIntent(type: SystemShortcutType): Intent {
        return repository.createSettingsIntent(type)
    }

    private fun restartPolling() {
        pollingJob?.cancel()
        val tab = _uiState.value.activeTab
        // Pause continuous polling completely on Clean & Settings tabs to save CPU/RAM/battery
        if (!isForeground || (tab != AppTab.DASHBOARD && tab != AppTab.MONITOR)) return
        pollingJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val intervalMs = if (_uiState.value.preferences.ultraLiteMode) 4500L else 2500L
                delay(intervalMs)
                tick++
                val current = _uiState.value
                if (!current.isCleaning && !current.isScanning) {
                    // Only re-scan internal storage & cache every 5th tick; NEVER walk SAF in timer loop
                    val doStorageRefresh = (tick % 5 == 0)
                    val reqGen = ++snapshotGeneration
                    val snap = collectSnapshotWithPrefs(
                        prefs = current.preferences,
                        includeStorageScan = doStorageRefresh,
                        includeSafScan = false,
                        previousSnapshot = current.snapshot
                    )
                    val batterySideEffects = persistBatterySideEffects(snap)
                    val latestPrefs = _uiState.value.preferences
                    HealthCheckWorker.checkAndPostChargeAlerts(
                        context = getApplication(),
                        prefs = preferencesStore,
                        chargeAlertEnabled = latestPrefs.chargeAlertEnabled,
                        chargeTargetPercent = latestPrefs.chargeAlertTargetPercent,
                        weakChargerAlertEnabled = latestPrefs.weakChargerAlertEnabled,
                        levelPercent = snap.battery.levelPercent,
                        status = snap.battery.status,
                        powerSource = snap.battery.powerSource,
                        powerWatts = snap.battery.powerWatts
                    )
                    _uiState.update { state ->
                        if (reqGen < snapshotGeneration || state.isCleaning) {
                            return@update state.copy(
                                preferences = applyBatterySideEffects(state.preferences, batterySideEffects)
                            )
                        }
                        state.copy(
                            snapshot = snap,
                            preferences = applyBatterySideEffects(state.preferences, batterySideEffects),
                            telemetrySamples = appendSample(
                                existing = state.telemetrySamples,
                                snap = snap,
                                ultraLiteMode = state.preferences.ultraLiteMode
                            )
                        )
                    }
                }
            }
        }
    }

    override fun onCleared() {
        pollingJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val MAX_TELEMETRY_SAMPLES = 36
        private const val MAX_TELEMETRY_SAMPLES_LITE = 18
    }
}
