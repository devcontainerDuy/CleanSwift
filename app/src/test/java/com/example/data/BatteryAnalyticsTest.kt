package com.example.data

import com.example.model.BatteryChargeSession
import com.example.model.BatteryChargeStatus
import com.example.model.BatteryConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAnalyticsTest {

    @Test
    fun normalizeCurrentMa_detectsMicroAmpsForLowDischarge() {
        // 8500 µA during discharge is 8.5 mA (rounded 9 mA), NOT 8.5 A!
        val (ma, unitIsMicro) = BatteryAnalytics.normalizeCurrentMa(
            raw = -8500,
            status = BatteryChargeStatus.DISCHARGING,
            knownUnitIsMicroAmps = null,
            voltageMv = 3900
        )
        assertEquals(-9, ma)
        assertEquals(true, unitIsMicro)
    }

    @Test
    fun normalizeCurrentMa_locksUnitAcrossTicksAndHandlesHighCharge() {
        // First reading locks µA
        val (_, locked) = BatteryAnalytics.normalizeCurrentMa(
            raw = 2_400_000,
            status = BatteryChargeStatus.CHARGING,
            knownUnitIsMicroAmps = null,
            voltageMv = 4200
        )
        assertEquals(true, locked)

        // Trickle charge near 100% (6500 µA) stays ~7 mA instead of 6500 mA
        val (trickleMa, _) = BatteryAnalytics.normalizeCurrentMa(
            raw = 6500,
            status = BatteryChargeStatus.CHARGING,
            knownUnitIsMicroAmps = locked,
            voltageMv = 4380
        )
        assertEquals(7, trickleMa)
    }

    @Test
    fun normalizeCurrentMa_handlesOemSignInversion() {
        // Some OEMs report negative current when charging and positive when discharging
        val (chargingMa, _) = BatteryAnalytics.normalizeCurrentMa(
            raw = -1_800_000,
            status = BatteryChargeStatus.CHARGING,
            knownUnitIsMicroAmps = true,
            voltageMv = 4100
        )
        assertEquals(1800, chargingMa)

        val (dischargingMa, _) = BatteryAnalytics.normalizeCurrentMa(
            raw = 450_000,
            status = BatteryChargeStatus.DISCHARGING,
            knownUnitIsMicroAmps = true,
            voltageMv = 3950
        )
        assertEquals(-450, dischargingMa)
    }

    @Test
    fun computeSignedPowerWatts_distinguishesChargeAndDischarge() {
        val chargeW = BatteryAnalytics.computeSignedPowerWatts(4200, 3000)
        val dischargeW = BatteryAnalytics.computeSignedPowerWatts(3900, -500)
        assertNotNull(chargeW)
        assertNotNull(dischargeW)
        assertTrue(chargeW!! > 12f && chargeW < 13f)
        assertTrue(dischargeW!! < -1.9f && dischargeW > -2.0f)
    }

    @Test
    fun estimateMinutesToTargetCcCv_modelsTailTaperWithoutDoublePenalty() {
        // At 50% with 2000 mA on a 4000 mAh cell: CC 50..80% + tapered 80..100%
        val minsFrom50 = BatteryAnalytics.estimateMinutesToTargetCcCv(
            levelPercent = 50,
            targetPercent = 100,
            fullCapacityMah = 4000,
            chargeCurrentMa = 2000
        )
        // Linear would be 60 min; CC-CV taper pushes it notably higher (~86-98 min)
        assertNotNull(minsFrom50)
        assertTrue("Expected > 75 min, got $minsFrom50", minsFrom50!! > 75)

        // Reaching 80% from 50% at 2000 mA on 4000 mAh = 1200 mAh / 2000 mA = 36 min
        val minsTo80 = BatteryAnalytics.estimateMinutesToTargetCcCv(
            levelPercent = 50,
            targetPercent = 80,
            fullCapacityMah = 4000,
            chargeCurrentMa = 2000
        )
        assertEquals(36, minsTo80)

        // Already at 92% with tapered 800 mA should not double-penalize
        val minsFrom92 = BatteryAnalytics.estimateMinutesToTargetCcCv(
            levelPercent = 92,
            targetPercent = 100,
            fullCapacityMah = 4000,
            chargeCurrentMa = 800
        )
        assertNotNull(minsFrom92)
        assertTrue("Expected 20..45 min from 92%, got $minsFrom92", minsFrom92!! in 20..45)
    }

    @Test
    fun estimateMinutesRemaining_rejectsStaleChargeCounterOutlier() {
        // 5000 mAh battery at 50% -> expects ~2500 mAh; bogus counter says 800 mAh
        val mins = BatteryAnalytics.estimateMinutesRemaining(
            levelPercent = 50,
            fullCapacityMah = 5000,
            chargeCounterMah = 800,
            dischargeCurrentMa = -500
        )
        // Should fall back to 2500 / 500 = 5h = 300 min
        assertEquals(300, mins)
    }

    @Test
    fun resolveCapacityEstimate_detectsDualCellMismatch() {
        val est = BatteryAnalytics.resolveCapacityEstimate(
            designCapacityMah = 5000,
            sysfsFullMah = 2400,
            chargeCounterMah = null,
            levelPercent = 80,
            status = BatteryChargeStatus.DISCHARGING,
            calibratedSessions = emptyList()
        )
        assertTrue(est.dualCellSuspected)
        assertEquals(BatteryConfidence.LOW, est.confidence)
        assertNull(est.healthPercent)
    }

    @Test
    fun resolveCapacityEstimate_rejectsNoisyLowPercentageCounter() {
        // At 26%, instantaneous counter estimate is hidden (NONE) to prevent wild health swings
        val est = BatteryAnalytics.resolveCapacityEstimate(
            designCapacityMah = 5000,
            sysfsFullMah = null,
            chargeCounterMah = 1300,
            levelPercent = 26,
            status = BatteryChargeStatus.DISCHARGING,
            calibratedSessions = emptyList()
        )
        assertEquals(BatteryConfidence.NONE, est.confidence)
        assertNull(est.estimatedHealthOrNull())
    }

    @Test
    fun resolveCapacityEstimate_prefersMultiSessionCalibrationAndComputesWear() {
        val sessions = listOf(
            BatteryChargeSession(1L, 20, 80, 2700, 4500, usedChargeCounter = true),
            BatteryChargeSession(2L, 30, 90, 2760, 4600, usedChargeCounter = true)
        )
        val est = BatteryAnalytics.resolveCapacityEstimate(
            designCapacityMah = 5000,
            sysfsFullMah = null,
            chargeCounterMah = 2000,
            levelPercent = 50,
            status = BatteryChargeStatus.CHARGING,
            calibratedSessions = sessions
        )
        assertFalse(est.dualCellSuspected)
        assertEquals(BatteryConfidence.HIGH, est.confidence)
        assertNotNull(est.fullMah)
        assertNotNull(est.healthPercent)
        assertTrue(est.fullMah!! in 4500..4620)
        assertTrue(est.healthPercent!! in 90..93)
        assertEquals(100 - est.healthPercent!!, est.wearPercent)
    }

    @Test
    fun rollingCurrentSmoother_trimsTransientSpikes() {
        val smoother = RollingCurrentSmoother(maxWindowSize = 10)
        listOf(-400, -410, -390, -1800, -405).forEach {
            smoother.addAndSmooth(it, BatteryChargeStatus.DISCHARGING)
        }
        val smoothed = smoother.smoothedValue()!!
        // Dropping min (-1800) and max (-390) gives average(-400, -410, -405) = -405
        assertEquals(-405, smoothed)

        // Switching to charging clears discharge history immediately
        val chargeVal = smoother.addAndSmooth(2000, BatteryChargeStatus.CHARGING)
        assertEquals(2000, chargeVal)
    }

    @Test
    fun chargeSessionTracker_emitsSessionOnUnplugWhenDeltaIsAtLeast15() {
        val tracker = ChargeSessionTracker()
        val t0 = 1_000_000L
        tracker.update(t0, BatteryChargeStatus.CHARGING, 30, chargeCounterMah = 1500, chargeCurrentMa = 2000)
        tracker.update(t0 + 600_000L, BatteryChargeStatus.CHARGING, 45, chargeCounterMah = 2220, chargeCurrentMa = 2000)
        val result = tracker.update(t0 + 900_000L, BatteryChargeStatus.DISCHARGING, 50, chargeCounterMah = 2400, chargeCurrentMa = -400)
        assertNotNull(result.finalizedSession)
        assertEquals(20, result.finalizedSession!!.deltaPercent)
        assertEquals(900, result.finalizedSession!!.deliveredMah)
        assertEquals(4500, result.finalizedSession!!.estimatedFullMah)
        assertTrue(result.finalizedSession!!.usedChargeCounter)
    }

    private fun BatteryCapacityEstimate.estimatedHealthOrNull(): Int? = healthPercent
}
