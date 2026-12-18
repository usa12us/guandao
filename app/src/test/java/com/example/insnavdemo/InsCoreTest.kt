package com.example.insnavdemo

import com.example.insnavdemo.attitude.AttitudeEstimator
import com.example.insnavdemo.attitude.Quaternion
import com.example.insnavdemo.model.ImuSample
import com.example.insnavdemo.model.InitialConditions
import com.example.insnavdemo.model.NavMode
import com.example.insnavdemo.navigation.GeoConverter
import com.example.insnavdemo.navigation.InitialConditionValidator
import com.example.insnavdemo.navigation.NavigationEngine
import com.example.insnavdemo.ui.chart.ChartChannel
import com.example.insnavdemo.ui.chart.ChartStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class InsCoreTest {

    private val g = NavigationEngine.DEFAULT_GRAVITY

    /** 构造 Android 坐标样本，使载体系比力为 body(FRD)。 */
    private fun sampleAt(tNs: Long, bodyAcc: DoubleArray, bodyGyro: DoubleArray = DoubleArray(3)): ImuSample {
        // body(x,y,z) = (ay, ax, -az)  =>  ax = bodyY, ay = bodyX, az = -bodyZ
        return ImuSample(
            timestampNs = tNs,
            receivedTimeMs = tNs / 1_000_000,
            ax = bodyAcc[1].toFloat(),
            ay = bodyAcc[0].toFloat(),
            az = (-bodyAcc[2]).toFloat(),
            gx = bodyGyro[1].toFloat(),
            gy = bodyGyro[0].toFloat(),
            gz = (-bodyGyro[2]).toFloat()
        )
    }

    private fun defaultConditions(heading: Double = 0.0) = InitialConditions(
        latitudeDeg = 30.0,
        longitudeDeg = 120.0,
        altitudeM = 10.0,
        headingDeg = heading,
        headingAbsolute = heading != 0.0
    )

    @Test
    fun quaternionNormalization() {
        val q = Quaternion(2.0, 3.0, -4.0, 5.0).normalized()
        assertEquals(1.0, q.norm(), 1e-12)
        assertEquals(Quaternion.IDENTITY, Quaternion(0.0, 0.0, 0.0, 0.0).normalized())
    }

    @Test
    fun attitudeUpdateWithKnownAngularRate() {
        val estimator = AttitudeEstimator(g)
        estimator.reset(null, 0.0)
        // 绕载体系 z 轴（地向轴）以 1 rad/s 旋转 1 秒，航向应增加约 57.2958°
        for (i in 1..100) {
            estimator.update(doubleArrayOf(0.0, 0.0, 1.0), 0.01)
        }
        val euler = estimator.euler()
        val headingDeg = Math.toDegrees(euler.headingRad)
        assertEquals(57.29578, headingDeg, 0.05)
        assertEquals(1.0, estimator.quaternion.norm(), 1e-12)
    }

    @Test
    fun gravityCompensationGivesNearZeroAccelWhenStatic() {
        val engine = NavigationEngine(g)
        // 静止校准均值：水平放置时载体系比力约为 (0, 0, -g)
        engine.initialize(defaultConditions(), doubleArrayOf(0.0, 0.0, -g), null)
        var snap = engine.latestSnapshot
        var t = 0L
        repeat(200) {
            t += 10_000_000L
            snap = engine.step(sampleAt(t, doubleArrayOf(0.0, 0.0, -g)))
        }
        assertEquals(0.0, snap.navAccN, 1e-6)
        assertEquals(0.0, snap.navAccE, 1e-6)
        assertEquals(0.0, snap.navAccD, 1e-6)
        assertEquals(0.0, snap.speed, 1e-6)
        assertEquals(0.0, snap.posN, 1e-6)
        assertEquals(0.0, snap.posE, 1e-6)
        assertEquals(30.0, snap.latitudeDeg, 1e-9)
        assertEquals(120.0, snap.longitudeDeg, 1e-9)
    }

    @Test
    fun velocityAndPositionIntegrationWithConstantAccel() {
        val engine = NavigationEngine(g)
        engine.initialize(defaultConditions(), null, null)
        val a = 2.0
        val dt = 0.01
        var t = 1_000_000L
        engine.step(sampleAt(t, doubleArrayOf(a, 0.0, -g))) // 首个样本只建立时间基准
        var snap = engine.latestSnapshot
        // 恒定导航系北向加速度 2 m/s²，持续 1 秒
        repeat(100) {
            t += (dt * 1e9).toLong()
            snap = engine.step(sampleAt(t, doubleArrayOf(a, 0.0, -g)))
        }
        assertEquals(a * 1.0, snap.velN, 0.01)
        assertEquals(0.5 * a * 1.0, snap.posN, 0.02)
        val mPerDeg = 111319.49
        assertEquals(30.0 + snap.posN / mPerDeg, snap.latitudeDeg, 1e-4)
    }

    @Test
    fun integrationUsesActualIrregularDt() {
        val engine = NavigationEngine(g)
        engine.initialize(defaultConditions(), null, null)
        val a = 1.5
        val dts = doubleArrayOf(0.005, 0.02, 0.01, 0.007, 0.033, 0.015, 0.012)
        var tNs = 1_000_000.0
        engine.step(sampleAt(tNs.toLong(), doubleArrayOf(a, 0.0, -g))) // 首个样本只建立时间基准
        var snap = engine.latestSnapshot
        for (d in dts) {
            tNs += d * 1e9
            snap = engine.step(sampleAt(tNs.toLong(), doubleArrayOf(a, 0.0, -g)))
        }
        val totalT = dts.sum()
        assertEquals(a * totalT, snap.velN, 1e-3)
        assertEquals(0.5 * a * totalT * totalT, snap.posN, 5e-3)
    }

    @Test
    fun abnormalDtIsSkippedWithoutJump() {
        val engine = NavigationEngine(g)
        engine.initialize(defaultConditions(), null, null)
        var t = 10_000_000_000L
        engine.step(sampleAt(t, doubleArrayOf(5.0, 0.0, -g))) // 首个样本只建立时间基准
        // 先给一个很大的线加速度制造非零速度
        repeat(10) {
            t += 10_000_000L
            engine.step(sampleAt(t, doubleArrayOf(5.0, 0.0, -g)))
        }
        val before = engine.latestSnapshot
        // 时间戳倒退
        val regressed = engine.step(sampleAt(t - 500_000_000L, doubleArrayOf(5.0, 0.0, -g)))
        assertTrue(regressed.integrationSkipped)
        assertEquals(before.velN, regressed.velN, 1e-9)
        assertEquals(1, regressed.timestampRegressionCount.toInt())
        // 长时间无数据（2 秒间隔）
        val gapped = engine.step(sampleAt(t + 2_000_000_000L, doubleArrayOf(5.0, 0.0, -g)))
        assertTrue(gapped.integrationSkipped)
        assertEquals(before.velN, gapped.velN, 1e-9)
        assertEquals(before.posN, gapped.posN, 1e-9)
        assertEquals(1, gapped.gapCount.toInt())
    }

    @Test
    fun zuptAssistedModeStopsVelocityWhenStatic() {
        val engine = NavigationEngine(g, mode = NavMode.ZUPT_ASSISTED)
        engine.initialize(defaultConditions(), doubleArrayOf(0.0, 0.0, -g), null)
        var t = 0L
        var snap = engine.latestSnapshot
        // 静止但带有微小比力偏差，纯惯导会漂移，零速修正应把速度拉回 0
        repeat(300) {
            t += 10_000_000L
            snap = engine.step(sampleAt(t, doubleArrayOf(0.02, 0.0, -g)))
        }
        assertTrue(snap.staticDetected)
        assertTrue(snap.zuptActive)
        assertEquals(0.0, snap.speed, 1e-9)
    }

    @Test
    fun geoConverterRoundTripNearOrigin() {
        val origin = GeoConverter.GeoPoint(30.0, 120.0, 5.0)
        val p = GeoConverter.nedToGeo(origin, 100.0, -50.0, 2.0)
        assertTrue(p.latitudeDeg > 30.0)
        assertTrue(p.longitudeDeg < 120.0)
        assertEquals(3.0, p.altitudeM, 1e-9)
        val (mLat, mLon) = GeoConverter.metersPerDegree(30.0)
        assertEquals(30.0 + 100.0 / mLat, p.latitudeDeg, 1e-6)
        assertEquals(120.0 - 50.0 / mLon, p.longitudeDeg, 1e-6)
    }

    @Test
    fun inputValidation() {
        assertTrue(InitialConditionValidator.validate("30", "120", "0", "45").ok)
        assertFalse(InitialConditionValidator.validate("91", "120", "0", "45").ok)
        assertFalse(InitialConditionValidator.validate("-90.1", "120", "0", "45").ok)
        assertFalse(InitialConditionValidator.validate("30", "181", "0", "45").ok)
        assertFalse(InitialConditionValidator.validate("30", "-180.1", "0", "45").ok)
        assertFalse(InitialConditionValidator.validate("30", "120", "abc", "45").ok)
        assertFalse(InitialConditionValidator.validate("30", "120", "0", "361").ok)
        assertFalse(InitialConditionValidator.validate("30", "120", "0", "-1").ok)
        assertFalse(InitialConditionValidator.validate("30", "120", "0", "45", "x", "0", "0").ok)
        assertFalse(InitialConditionValidator.validate("30", "120", "0", "45", "0", "0", "0", "5").ok)
        val r = InitialConditionValidator.validate("30", "120", "0", "360")
        assertTrue(r.ok)
        assertEquals(360.0, r.values!!.headingDeg, 0.0)
    }

    @Test
    fun chartStoreIsBoundedAndDecimates() {
        val store = ChartStore(capacity = 100)
        val channels = ChartChannel.values()
        val values = FloatArray(channels.size) { it.toFloat() }
        for (i in 0 until 1000) {
            store.append(i.toFloat(), values)
        }
        assertEquals(100, store.size())
        val window = store.readWindow(listOf(ChartChannel.ACC_X, ChartChannel.ACC_Y), maxPoints = 20)
        assertTrue(window.times.size <= 22)
        assertEquals(20.0f, window.times[window.times.size - 1], 0.001f)
        assertEquals(1.0f, window.series[1][window.series[1].size - 1], 0.001f)
        assertEquals(2, window.series.size)
        store.clear()
        assertEquals(0, store.size())
        assertTrue(window.unit == "m/s²")
        assertEquals(0, store.readWindow(emptyList()).times.size)
    }

    @Test
    fun headingDeltaUsesShortestAngle() {
        val engine = NavigationEngine(g)
        engine.initialize(defaultConditions(heading = 350.0), null, null)
        // 从 350° 出发，陀螺静止则航向仍为 350°，变化量应为 0
        var snap = engine.latestSnapshot
        var t = 0L
        repeat(20) {
            t += 10_000_000L
            snap = engine.step(sampleAt(t, doubleArrayOf(0.0, 0.0, -g)))
        }
        assertTrue(abs(snap.headingDeltaDeg) < 1e-6)
        assertEquals(350.0, snap.headingDeg, 1e-3)
    }
}
