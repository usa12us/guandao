package com.example.insnavdemo.navigation

import com.example.insnavdemo.attitude.AttitudeEstimator
import com.example.insnavdemo.calibration.StaticDetector
import com.example.insnavdemo.model.ImuSample
import com.example.insnavdemo.model.InitialConditions
import com.example.insnavdemo.model.InsSnapshot
import com.example.insnavdemo.model.NavMode
import kotlin.math.sqrt

/**
 * 简化捷联惯导解算核心。
 *
 * 关键公式（均为简化教学模型）：
 *   姿态： q_{k+1} = q_k ⊗ Δq(ω_b - b_g, dt)，并归一化
 *   比力： f^b = 加速度计原始值（已由 SensorFrame 统一到 FRD 载体系）
 *   导航系线加速度： a^n = C_b^n · (f^b - b_a) + g^n，g^n = (0, 0, g)
 *   速度： v_{k+1} = v_k + 0.5 · (a_k + a_{k+1}) · dt
 *   位置： p_{k+1} = p_k + v_k · dt + 0.5 · a_{k+1} · dt²
 *
 * 简化条件（README 有完整说明）：
 *  - 忽略地球自转、哥氏加速度、重力随位置变化及地球曲率高阶项；
 *  - 仅适用于短时间、小范围教学实验，不能替代专业惯导设备；
 *  - 不使用 GNSS 在运行期间修正惯导结果。
 *
 * 本类不依赖 Android API，可在 JVM 单元测试中直接运行。
 */
class NavigationEngine(
    private val gravity: Double = DEFAULT_GRAVITY,
    var mode: NavMode = NavMode.PURE_INERTIAL,
    private val maxDtSec: Double = 0.2
) {
    companion object {
        const val DEFAULT_GRAVITY = 9.80665
    }

    private val attitude = AttitudeEstimator(gravity)
    private val staticDetector = StaticDetector(gravity = gravity)

    private var initial: InitialConditions? = null
    private var origin = GeoConverter.GeoPoint(0.0, 0.0, 0.0)
    private var initialHeadingDeg = 0.0

    private val gyroBias = DoubleArray(3)
    private val accelBias = DoubleArray(3)
    private val velocity = DoubleArray(3)
    private val position = DoubleArray(3)
    private var prevAccelNav = DoubleArray(3)

    private var lastTimestampNs = 0L
    private var hasLastTimestamp = false
    private var runtimeSec = 0.0
    private var sampleCount = 0L
    private var regressionCount = 0L
    private var gapCount = 0L
    private var initialized = false

    var latestSnapshot: InsSnapshot = InsSnapshot.empty()
        private set

    val isInitialized: Boolean get() = initialized

    /**
     * 开始一次新实验前调用。meanAccelBody 为静止校准得到的加速度计均值（含重力），
     * 用于初始横滚/俯仰对准；传入 null 时按水平安装处理。
     */
    fun initialize(
        conditions: InitialConditions,
        meanAccelBody: DoubleArray?,
        gyroBiasBody: DoubleArray?,
        accelBiasBody: DoubleArray? = null
    ) {
        initial = conditions
        origin = GeoConverter.GeoPoint(
            conditions.latitudeDeg,
            conditions.longitudeDeg,
            conditions.altitudeM
        )
        initialHeadingDeg = conditions.headingDeg
        attitude.reset(meanAccelBody, Math.toRadians(conditions.headingDeg))
        gyroBiasBody?.let { copyInto(gyroBias, it) } ?: gyroBias.fill(0.0)
        accelBiasBody?.let { copyInto(accelBias, it) } ?: accelBias.fill(0.0)

        velocity[0] = conditions.vNorth
        velocity[1] = conditions.vEast
        velocity[2] = conditions.vDown
        position.fill(0.0)
        prevAccelNav.fill(0.0)
        runtimeSec = 0.0
        sampleCount = 0
        regressionCount = 0
        gapCount = 0
        lastTimestampNs = 0
        hasLastTimestamp = false
        staticDetector.reset()
        initialized = true

        val euler = attitude.euler()
        latestSnapshot = buildSnapshot(
            dtRaw = 0.0,
            integrationSkipped = false,
            rolling = euler.rollRad,
            pitching = euler.pitchRad,
            heading = euler.headingRad,
            navAcc = DoubleArray(3),
            zupt = false,
            static = false,
            geo = origin
        )
    }

    fun reset() {
        initialized = false
        initial = null
        velocity.fill(0.0)
        position.fill(0.0)
        prevAccelNav.fill(0.0)
        gyroBias.fill(0.0)
        accelBias.fill(0.0)
        runtimeSec = 0.0
        sampleCount = 0
        regressionCount = 0
        gapCount = 0
        lastTimestampNs = 0
        hasLastTimestamp = false
        staticDetector.reset()
        attitude.reset(null, 0.0)
        latestSnapshot = InsSnapshot.empty(mode)
    }

    /** 处理一个真实传感器样本，返回最新解算快照。 */
    fun step(sample: ImuSample): InsSnapshot {
        check(initialized) { "解算尚未初始化，请先装订初始条件" }

        var integrationSkipped = false
        var dt = 0.0
        if (hasLastTimestamp) {
            val rawDt = (sample.timestampNs - lastTimestampNs) / 1_000_000_000.0
            when {
                !rawDt.isFinite() || rawDt <= 0.0 -> {
                    // 时间戳倒退或重复：不更新参考时间戳，也不积分，避免产生负 dt 或突变
                    regressionCount++
                    integrationSkipped = true
                }
                rawDt > maxDtSec -> {
                    // 传感器暂停、系统卡顿或应用切后台造成的长时间无数据：跳过一次积分
                    gapCount++
                    integrationSkipped = true
                    lastTimestampNs = sample.timestampNs
                    prevAccelNav.fill(0.0)
                    staticDetector.reset()
                }
                else -> {
                    dt = rawDt
                    lastTimestampNs = sample.timestampNs
                }
            }
        } else {
            lastTimestampNs = sample.timestampNs
            hasLastTimestamp = true
        }

        val accelBody = SensorFrame.accelToBody(sample)
        val gyroBody = SensorFrame.gyroToBody(sample)
        val omega = doubleArrayOf(
            gyroBody[0] - gyroBias[0],
            gyroBody[1] - gyroBias[1],
            gyroBody[2] - gyroBias[2]
        )

        attitude.update(omega, dt)
        val rotation = attitude.rotationMatrix()
        val specificForce = doubleArrayOf(
            accelBody[0] - accelBias[0],
            accelBody[1] - accelBias[1],
            accelBody[2] - accelBias[2]
        )
        val accelNavRaw = rotation * specificForce
        // 重力在 NED 中为 (0,0,+g)，与比力相加完成重力补偿；静止且姿态正确时结果接近零
        val navAcc = doubleArrayOf(
            accelNavRaw[0],
            accelNavRaw[1],
            accelNavRaw[2] + gravity
        )

        val gyroMagnitude = sqrt(omega[0] * omega[0] + omega[1] * omega[1] + omega[2] * omega[2])
        staticDetector.add(gyroMagnitude, accelBody[0], accelBody[1], accelBody[2])
        val staticNow = staticDetector.isStatic

        var zuptActive = false
        if (dt > 0.0) {
            if (mode == NavMode.ZUPT_ASSISTED && staticNow) {
                // 零速修正：速度置零并冻结位置，避免静止噪声被二次积分
                velocity.fill(0.0)
                zuptActive = true
            } else {
                val vNorthPrev = velocity[0]
                val vEastPrev = velocity[1]
                val vDownPrev = velocity[2]
                for (i in 0 until 3) {
                    velocity[i] += 0.5 * (prevAccelNav[i] + navAcc[i]) * dt
                }
                position[0] += vNorthPrev * dt + 0.5 * navAcc[0] * dt * dt
                position[1] += vEastPrev * dt + 0.5 * navAcc[1] * dt * dt
                position[2] += vDownPrev * dt + 0.5 * navAcc[2] * dt * dt
            }
            runtimeSec += dt
        }
        prevAccelNav = navAcc.copyOf()
        sampleCount++

        val euler = attitude.euler()
        val geo = GeoConverter.nedToGeo(origin, position[0], position[1], position[2])
        latestSnapshot = buildSnapshot(
            dtRaw = dt,
            integrationSkipped = integrationSkipped,
            rolling = euler.rollRad,
            pitching = euler.pitchRad,
            heading = euler.headingRad,
            navAcc = navAcc,
            zupt = zuptActive,
            static = staticNow,
            geo = geo
        )
        return latestSnapshot
    }

    private fun buildSnapshot(
        dtRaw: Double,
        integrationSkipped: Boolean,
        rolling: Double,
        pitching: Double,
        heading: Double,
        navAcc: DoubleArray,
        zupt: Boolean,
        static: Boolean,
        geo: GeoConverter.GeoPoint
    ): InsSnapshot {
        val headingDeg = Math.toDegrees(heading)
        val headingDelta = AttitudeEstimator.normalizeDeltaDeg(headingDeg - initialHeadingDeg)
        val speed = sqrt(
            velocity[0] * velocity[0] + velocity[1] * velocity[1] + velocity[2] * velocity[2]
        )
        return InsSnapshot(
            timeSec = runtimeSec,
            dtSec = dtRaw,
            rollDeg = Math.toDegrees(rolling),
            pitchDeg = Math.toDegrees(pitching),
            headingDeg = headingDeg,
            headingDeltaDeg = headingDelta,
            navAccN = navAcc[0],
            navAccE = navAcc[1],
            navAccD = navAcc[2],
            navAccMagnitude = sqrt(navAcc[0] * navAcc[0] + navAcc[1] * navAcc[1] + navAcc[2] * navAcc[2]),
            velN = velocity[0],
            velE = velocity[1],
            velD = velocity[2],
            speed = speed,
            posN = position[0],
            posE = position[1],
            posD = position[2],
            horizontalDistance = sqrt(position[0] * position[0] + position[1] * position[1]),
            latitudeDeg = geo.latitudeDeg,
            longitudeDeg = geo.longitudeDeg,
            altitudeM = geo.altitudeM,
            zuptActive = zupt,
            staticDetected = static,
            sampleCount = sampleCount,
            timestampRegressionCount = regressionCount,
            gapCount = gapCount,
            integrationSkipped = integrationSkipped,
            mode = mode,
            gyroBiasX = gyroBias[0],
            gyroBiasY = gyroBias[1],
            gyroBiasZ = gyroBias[2]
        )
    }

    private fun copyInto(dst: DoubleArray, src: DoubleArray) {
        require(src.size == 3) { "向量必须是三维" }
        for (i in 0 until 3) dst[i] = src[i]
    }

    /** 仅供界面显示：当前陀螺零偏（载体系，rad/s）。 */
    fun gyroBiasBody(): DoubleArray = gyroBias.copyOf()

    /** 当前静态检测结果，用于界面提示。 */
    fun isStaticDetected(): Boolean = staticDetector.isStatic
}
