package com.example.data

import com.example.model.ActiveChargeSession
import com.example.model.BatteryChargeSession
import com.example.model.BatteryChargeStatus
import com.example.model.BatteryConfidence
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class BatteryCapacityEstimate(
    val fullMah: Int?,
    val healthPercent: Int?,
    val wearPercent: Int?,
    val sourceLabel: String,
    val confidence: BatteryConfidence,
    val dualCellSuspected: Boolean
)

/**
 * Pure, testable battery physics & statistical estimation helpers.
 * Avoids common Android OEM inaccuracies: µA/mA unit flips, instantaneous current spikes,
 * naive linear charge ETA, noisy low-percentage health estimates, and dual-cell mismatches.
 */
object BatteryAnalytics {

    private const val MIN_VALID_CAPACITY_MAH = 800
    private const val MAX_VALID_CAPACITY_MAH = 25_000
    private const val MAX_PLAUSIBLE_CHARGE_WATTS = 240f
    private const val MAX_PLAUSIBLE_DISCHARGE_WATTS = 35f

    /**
     * Normalizes raw `BATTERY_PROPERTY_CURRENT_*` to milliamperes (mA) with consistent sign:
     * charging = positive (+), discharging = negative (−).
     *
     * Returns `(normalizedMa, updatedUnitIsMicroAmps)`.
     * Fixes the common `< 10_000` bug where trickle charges (e.g., 8_500 µA = 8.5 mA) were
     * misread as 8.5 A, or 120 W dual-cell charging reported directly in mA was divided by 1000.
     */
    fun normalizeCurrentMa(
        raw: Int,
        status: BatteryChargeStatus,
        knownUnitIsMicroAmps: Boolean?,
        voltageMv: Int? = null
    ): Pair<Int?, Boolean?> {
        if (raw == Int.MIN_VALUE || raw == 0) return null to knownUnitIsMicroAmps
        val absRaw = abs(raw)

        // Lock onto µA as soon as a reading is unambiguously microamperes (> 25_000 = >25 A)
        var unitIsMicro = when {
            absRaw >= 25_000 -> true
            knownUnitIsMicroAmps != null -> knownUnitIsMicroAmps
            // Idle/discharging readings in 4_500..24_999 are almost always µA (4.5..25 mA) on Android
            status == BatteryChargeStatus.DISCHARGING && absRaw >= 4_500 -> true
            // Near-full / full trickle currents in 4_500..24_999 are also µA
            status == BatteryChargeStatus.FULL && absRaw >= 4_500 -> true
            // Cross-check plausibility against voltage when unit is still unknown
            voltageMv != null && voltageMv > 0 -> {
                val wattsIfMa = (voltageMv.toLong() * absRaw.toLong()) / 1_000_000f
                val maxW = if (status == BatteryChargeStatus.CHARGING) MAX_PLAUSIBLE_CHARGE_WATTS else MAX_PLAUSIBLE_DISCHARGE_WATTS
                if (wattsIfMa > maxW) true else null
            }
            else -> null
        }

        // Convert to mA
        var maAbs = if (unitIsMicro == true) {
            (absRaw / 1000f).roundToInt()
        } else {
            absRaw
        }

        // Safety re-check: if treating as mA gives an implausibly high power, it was µA
        if (unitIsMicro != true && voltageMv != null && voltageMv > 0) {
            val wattsIfMa = (voltageMv.toLong() * maAbs.toLong()) / 1_000_000f
            val maxW = if (status == BatteryChargeStatus.CHARGING) MAX_PLAUSIBLE_CHARGE_WATTS else MAX_PLAUSIBLE_DISCHARGE_WATTS
            if (wattsIfMa > maxW) {
                unitIsMicro = true
                maAbs = (absRaw / 1000f).roundToInt()
            }
        }

        if (maAbs <= 0) return null to unitIsMicro

        val signed = when (status) {
            BatteryChargeStatus.CHARGING -> maAbs
            BatteryChargeStatus.DISCHARGING -> -maAbs
            else -> if (raw >= 0) maAbs else -maAbs
        }
        return signed to unitIsMicro
    }

    /**
     * Computes signed battery power in Watts: positive (+) charging, negative (−) discharging.
     * Rejects physically impossible sensor glitches.
     */
    fun computeSignedPowerWatts(voltageMv: Int?, currentMa: Int?): Float? {
        if (voltageMv == null || voltageMv <= 0 || currentMa == null || currentMa == 0) return null
        val watts = (voltageMv.toFloat() * currentMa.toFloat()) / 1_000_000f
        return if (abs(watts) > MAX_PLAUSIBLE_CHARGE_WATTS) null else watts
    }

    /**
     * Relative charging rate factor in each SOC segment of a typical Li-ion CC-CV curve.
     * - 0..79%: Constant Current (~1.00×)
     * - 80..89%: Early taper (~0.66×)
     * - 90..95%: Mid taper (~0.40×)
     * - 96..100%: Trickle tail (~0.22×)
     */
    private fun ccCvFactorForPercent(percent: Int): Float = when {
        percent < 80 -> 1.00f
        percent < 90 -> 0.66f
        percent < 96 -> 0.40f
        else -> 0.22f
    }

    /**
     * Piecewise CC-CV integration from `levelPercent` to `targetPercent` (1..100).
     * Scales future segments relative to the *current* segment's factor so that when
     * the phone is already at e.g. 92% (already tapered), we do NOT double-penalize the current.
     */
    fun estimateMinutesToTargetCcCv(
        levelPercent: Int,
        targetPercent: Int,
        fullCapacityMah: Int?,
        chargeCurrentMa: Int?
    ): Int? {
        if (fullCapacityMah == null || fullCapacityMah !in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH) return null
        if (chargeCurrentMa == null || chargeCurrentMa < 80) return null
        val start = levelPercent.coerceIn(0, 99)
        val target = targetPercent.coerceIn(1, 100)
        if (start >= target) return null

        val currentFactor = ccCvFactorForPercent(start)
        // Implied base CC current from the observed current at the current SOC stage
        val impliedCcCurrentMa = (chargeCurrentMa.toFloat() / currentFactor).coerceAtLeast(chargeCurrentMa.toFloat())

        val segments = listOf(
            0 to 80 to 1.00f,
            80 to 90 to 0.66f,
            90 to 96 to 0.40f,
            96 to 100 to 0.22f
        )

        var totalHours = 0f
        for ((range, factor) in segments) {
            val segLo = max(range.first, start)
            val segHi = minOf(range.second, target)
            if (segHi <= segLo) continue
            val segMah = fullCapacityMah.toFloat() * (segHi - segLo) / 100f
            val segCurrentMa = (impliedCcCurrentMa * factor).coerceAtLeast(100f)
            totalHours += segMah / segCurrentMa
        }

        val minutes = (totalHours * 60f).roundToInt()
        return minutes.coerceIn(1, 960)
    }

    /**
     * Estimates remaining battery runtime (minutes) during discharging.
     * Cross-checks `chargeCounterMah` against `fullCapacityMah * levelPercent / 100` and discards
     * uncalibrated/stale counter readings that diverge by more than 35%.
     */
    fun estimateMinutesRemaining(
        levelPercent: Int,
        fullCapacityMah: Int?,
        chargeCounterMah: Int?,
        dischargeCurrentMa: Int?
    ): Int? {
        if (levelPercent <= 0 || dischargeCurrentMa == null) return null
        val absMa = abs(dischargeCurrentMa)
        if (absMa < 40) return null

        val expectedMah = fullCapacityMah?.takeIf { it in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH }
            ?.let { it * levelPercent / 100f }

        val remainingMah = when {
            chargeCounterMah != null && chargeCounterMah > 20 && expectedMah != null -> {
                val ratio = chargeCounterMah.toFloat() / expectedMah
                if (ratio in 0.65f..1.35f) chargeCounterMah.toFloat() else expectedMah
            }
            chargeCounterMah != null && chargeCounterMah > 20 && expectedMah == null -> {
                chargeCounterMah.toFloat()
            }
            else -> expectedMah
        } ?: return null

        if (remainingMah < 10f) return null
        val minutes = ((remainingMah / absMa.toFloat()) * 60f).roundToInt()
        return minutes.coerceIn(5, 7200)
    }

    fun estimateDrainPercentPerHour(fullCapacityMah: Int?, dischargeCurrentMa: Int?): Float? {
        if (fullCapacityMah == null || fullCapacityMah !in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH) return null
        if (dischargeCurrentMa == null) return null
        val absMa = abs(dischargeCurrentMa)
        if (absMa < 20) return null
        return ((absMa.toFloat() / fullCapacityMah.toFloat()) * 100f).coerceIn(0.1f, 200f)
    }

    /**
     * Detects likely dual-cell (2S) reporting mismatch where one source reports a single cell
     * (~half of total rated capacity) while the design capacity reports both cells combined.
     */
    fun detectDualCellMismatch(designMah: Int?, referenceMah: Int?): Boolean {
        if (designMah == null || referenceMah == null || designMah <= 0 || referenceMah <= 0) return false
        val ratio = referenceMah.toFloat() / designMah.toFloat()
        return ratio in 0.40f..0.56f || ratio in 1.78f..2.45f
    }

    /**
     * Computes weighted average full capacity across valid calibrated charge sessions.
     * Drops statistical outliers (>25% from median) once 3+ sessions exist.
     */
    fun computeWeightedFullCapacity(sessions: List<BatteryChargeSession>): Int? {
        val valid = sessions.filter {
            it.deltaPercent >= 15 && it.estimatedFullMah in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH
        }
        if (valid.isEmpty()) return null

        val filtered = if (valid.size >= 3) {
            val sorted = valid.map { it.estimatedFullMah }.sorted()
            val median = sorted[sorted.size / 2].toFloat()
            valid.filter { it.estimatedFullMah.toFloat() in (median * 0.75f)..(median * 1.25f) }
                .ifEmpty { valid }
        } else {
            valid
        }

        var weightedSum = 0.0
        var totalWeight = 0.0
        filtered.forEachIndexed { idx, s ->
            // Prefer larger Δ% sessions and slightly higher weight for recent sessions & hardware counter
            val recencyBoost = 1.0 + (idx.toDouble() / filtered.size.coerceAtLeast(1)) * 0.35
            val counterBoost = if (s.usedChargeCounter) 1.25 else 0.9
            val weight = s.deltaPercent.toDouble() * recencyBoost * counterBoost
            weightedSum += s.estimatedFullMah * weight
            totalWeight += weight
        }
        return if (totalWeight > 0.0) (weightedSum / totalWeight).roundToInt() else null
    }

    /**
     * Resolves full capacity, health %, wear %, source label, and confidence using strict priority:
     * 1. HIGH: Calibrated multi-session average (≥ 2 valid sessions) OR readable kernel `charge_full`
     * 2. MEDIUM: Single calibrated session (Δ% ≥ 15%) OR direct `chargeCounter` reading at FULL / ≥ 98%
     * 3. LOW: Mid-high `chargeCounter / (level% / 100)` ONLY when level >= 60% (avoids ±4% swings at 25%!)
     */
    fun resolveCapacityEstimate(
        designCapacityMah: Int?,
        sysfsFullMah: Int?,
        chargeCounterMah: Int?,
        levelPercent: Int,
        status: BatteryChargeStatus,
        calibratedSessions: List<BatteryChargeSession>
    ): BatteryCapacityEstimate {
        val sessionCount = calibratedSessions.count { it.deltaPercent >= 15 }
        val sessionAvgMah = computeWeightedFullCapacity(calibratedSessions)

        val candidate = when {
            sysfsFullMah != null && sysfsFullMah in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH -> {
                val conf = if (detectDualCellMismatch(designCapacityMah, sysfsFullMah)) {
                    BatteryConfidence.LOW
                } else {
                    BatteryConfidence.HIGH
                }
                Triple(sysfsFullMah, "Cảm biến nhân hệ thống", conf)
            }
            sessionAvgMah != null && sessionCount >= 2 -> {
                Triple(sessionAvgMah, "Hiệu chuẩn từ $sessionCount phiên sạc", BatteryConfidence.HIGH)
            }
            sessionAvgMah != null && sessionCount == 1 -> {
                Triple(sessionAvgMah, "Hiệu chuẩn từ 1 phiên sạc", BatteryConfidence.MEDIUM)
            }
            chargeCounterMah != null &&
                (status == BatteryChargeStatus.FULL || levelPercent >= 98) &&
                chargeCounterMah in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH -> {
                Triple(chargeCounterMah, "Đo trực tiếp khi pin đầy", BatteryConfidence.MEDIUM)
            }
            chargeCounterMah != null && levelPercent >= 60 -> {
                val est = (chargeCounterMah.toFloat() / (levelPercent / 100f)).roundToInt()
                if (est in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH) {
                    Triple(est, "Tham khảo nhanh từ mAh/$levelPercent%", BatteryConfidence.LOW)
                } else {
                    Triple(null, "", BatteryConfidence.NONE)
                }
            }
            else -> Triple(null, "", BatteryConfidence.NONE)
        }

        val fullMah = candidate.first
        var sourceLabel = candidate.second
        var confidence = candidate.third

        if (fullMah == null) {
            return BatteryCapacityEstimate(
                fullMah = null,
                healthPercent = null,
                wearPercent = null,
                sourceLabel = if (designCapacityMah != null) "Cần sạc ≥15% để hiệu chuẩn" else "Chưa đủ dữ liệu cảm biến",
                confidence = BatteryConfidence.NONE,
                dualCellSuspected = false
            )
        }

        val dualCellSuspected = detectDualCellMismatch(designCapacityMah, fullMah)
        if (dualCellSuspected) {
            confidence = BatteryConfidence.LOW
            sourceLabel = "$sourceLabel (nghi pin 2 cell)"
        }

        val healthAndWear = if (designCapacityMah != null && designCapacityMah > 0 && !dualCellSuspected) {
            val rawPct = ((fullMah.toFloat() / designCapacityMah.toFloat()) * 100f).roundToInt()
            if (rawPct in 35..112) {
                val clampedHealth = rawPct.coerceIn(35, 100)
                clampedHealth to (100 - clampedHealth).coerceAtLeast(0)
            } else {
                // Out of realistic range — likely mismatched design capacity
                confidence = BatteryConfidence.LOW
                null to null
            }
        } else {
            null to null
        }

        return BatteryCapacityEstimate(
            fullMah = fullMah,
            healthPercent = healthAndWear.first,
            wearPercent = healthAndWear.second,
            sourceLabel = sourceLabel,
            confidence = confidence,
            dualCellSuspected = dualCellSuspected
        )
    }
}

/**
 * Maintains separate rolling windows for charging and discharging current (mA)
 * using a trimmed mean (drops min & max when ≥5 samples) so transient CPU spikes
 * don't corrupt displayed watts or ETA estimates.
 */
class RollingCurrentSmoother(private val maxWindowSize: Int = 10) {
    private val window = ArrayDeque<Int>()
    private var lastMode: BatteryChargeStatus? = null

    fun addAndSmooth(currentMa: Int?, status: BatteryChargeStatus): Int? {
        val mode = when (status) {
            BatteryChargeStatus.CHARGING -> BatteryChargeStatus.CHARGING
            BatteryChargeStatus.DISCHARGING -> BatteryChargeStatus.DISCHARGING
            else -> BatteryChargeStatus.UNKNOWN
        }
        if (mode != lastMode) {
            window.clear()
            lastMode = mode
        }
        if (currentMa == null || currentMa == 0) {
            return smoothedValue()
        }
        window.addLast(currentMa)
        while (window.size > maxWindowSize) {
            window.removeFirst()
        }
        return smoothedValue()
    }

    fun sampleCount(): Int = window.size

    fun smoothedValue(): Int? {
        if (window.isEmpty()) return null
        if (window.size <= 2) return window.average().roundToInt()
        val sorted = window.sorted()
        return if (sorted.size >= 5) {
            // Trim single highest & lowest outlier
            sorted.subList(1, sorted.size - 1).average().roundToInt()
        } else {
            // Median for 3..4 samples resists single spikes strongly
            sorted[sorted.size / 2]
        }
    }

    fun reset() {
        window.clear()
        lastMode = null
    }
}

/**
 * Tracks a live foreground charging session using both Android's `chargeCounter` delta
 * (when reliable) and trapezoidal current integration (`∫ I(t) dt`) as backup.
 * Emits a finalized `BatteryChargeSession` whenever Δ% ≥ 15% and the session ends or hits FULL.
 */
class ChargeSessionTracker {
    private var active: Boolean = false
    private var startTimeMs: Long = 0L
    private var lastTimeMs: Long = 0L
    private var startPercent: Int = 0
    private var lastPercent: Int = 0
    private var startCounterMah: Int? = null
    private var lastCounterMah: Int? = null
    private var lastCurrentMa: Int? = null
    private var integratedMah: Double = 0.0
    private var emittedForCurrentCycle: Boolean = false

    data class UpdateResult(
        val activeSession: ActiveChargeSession?,
        val finalizedSession: BatteryChargeSession?
    )

    fun update(
        nowMs: Long,
        status: BatteryChargeStatus,
        levelPercent: Int,
        chargeCounterMah: Int?,
        chargeCurrentMa: Int?
    ): UpdateResult {
        val isCharging = status == BatteryChargeStatus.CHARGING
        val isFull = status == BatteryChargeStatus.FULL

        if (isCharging && !active) {
            active = true
            startTimeMs = nowMs
            lastTimeMs = nowMs
            startPercent = levelPercent
            lastPercent = levelPercent
            startCounterMah = chargeCounterMah
            lastCounterMah = chargeCounterMah
            lastCurrentMa = chargeCurrentMa?.takeIf { it > 0 }
            integratedMah = 0.0
            emittedForCurrentCycle = false
            return UpdateResult(
                activeSession = ActiveChargeSession(
                    startPercent = startPercent,
                    currentPercent = levelPercent,
                    deliveredMah = 0,
                    avgCurrentMa = lastCurrentMa ?: 0,
                    elapsedMinutes = 0
                ),
                finalizedSession = null
            )
        }

        if (isCharging && active) {
            val dtMs = (nowMs - lastTimeMs).coerceIn(0L, 10L * 60L * 1000L)
            val validCur = chargeCurrentMa?.takeIf { it in 30..25_000 }
            if (dtMs > 0L && validCur != null) {
                val prev = lastCurrentMa ?: validCur
                val avgCur = (prev + validCur) / 2.0
                integratedMah += avgCur * (dtMs.toDouble() / 3_600_000.0)
            }
            if (validCur != null) lastCurrentMa = validCur
            if (chargeCounterMah != null && chargeCounterMah > 0) {
                if (startCounterMah == null) startCounterMah = chargeCounterMah
                lastCounterMah = chargeCounterMah
            }
            lastTimeMs = nowMs
            lastPercent = levelPercent

            val elapsedMin = ((nowMs - startTimeMs) / 60_000L).toInt().coerceAtLeast(0)
            val startC = startCounterMah
            val lastC = lastCounterMah
            val deliveredCounter = if (startC != null && lastC != null) {
                (lastC - startC).coerceAtLeast(0)
            } else {
                0
            }
            val deliveredMah = if (deliveredCounter >= 30) deliveredCounter else integratedMah.roundToInt()
            val avgMa = if (elapsedMin >= 1 && deliveredMah > 0) {
                ((deliveredMah.toFloat() / elapsedMin.toFloat()) * 60f).roundToInt()
            } else {
                lastCurrentMa ?: 0
            }

            return UpdateResult(
                activeSession = ActiveChargeSession(
                    startPercent = startPercent,
                    currentPercent = levelPercent,
                    deliveredMah = deliveredMah.coerceAtLeast(0),
                    avgCurrentMa = avgMa.coerceAtLeast(0),
                    elapsedMinutes = elapsedMin
                ),
                finalizedSession = null
            )
        }

        // Charging finished (FULL) or unplugged -> emit session if Δ% >= 15%
        if (active && (!isCharging)) {
            if (chargeCounterMah != null && chargeCounterMah > (lastCounterMah ?: 0)) {
                lastCounterMah = chargeCounterMah
            }
            if (levelPercent > lastPercent) {
                lastPercent = levelPercent
            }

            val finalized = if (!emittedForCurrentCycle) {
                buildFinalizedSession(nowMs)
            } else {
                null
            }

            if (isFull) {
                // Keep marked emitted until unplugged so we don't duplicate on every polling tick at 100%
                emittedForCurrentCycle = true
                return UpdateResult(activeSession = null, finalizedSession = finalized)
            } else {
                reset()
                return UpdateResult(activeSession = null, finalizedSession = finalized)
            }
        }

        return UpdateResult(activeSession = null, finalizedSession = null)
    }

    private fun buildFinalizedSession(nowMs: Long): BatteryChargeSession? {
        val deltaPct = lastPercent - startPercent
        if (deltaPct < 15) return null

        val startC = startCounterMah
        val lastC = lastCounterMah
        val counterDelta = if (startC != null && lastC != null) {
            lastC - startC
        } else {
            -1
        }
        val useCounter = counterDelta >= (deltaPct * 12) // At least ~1200 mAh full scale
        val delivered = when {
            useCounter -> counterDelta
            integratedMah >= 150.0 -> integratedMah.roundToInt()
            else -> return null
        }
        val estFull = (delivered.toFloat() / (deltaPct / 100f)).roundToInt()
        if (estFull !in 800..25_000) return null

        return BatteryChargeSession(
            timestampMs = nowMs,
            startPercent = startPercent,
            endPercent = lastPercent,
            deliveredMah = delivered,
            estimatedFullMah = estFull,
            usedChargeCounter = useCounter
        )
    }

    fun reset() {
        active = false
        startTimeMs = 0L
        lastTimeMs = 0L
        startPercent = 0
        lastPercent = 0
        startCounterMah = null
        lastCounterMah = null
        lastCurrentMa = null
        integratedMah = 0.0
        emittedForCurrentCycle = false
    }
}
