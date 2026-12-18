package com.example.insnavdemo.calibration

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 静止检测器：使用滑动窗口内的陀螺仪模值、加速度方差和重力模值偏差判断静止。
 * 三个条件同时满足并连续保持 requiredConsecutive 次后才认为静止，避免单点抖动误触发。
 * 本类只做判断，不修改原始数据。
 */
class StaticDetector(
    private val gravity: Double = 9.80665,
    private val windowSize: Int = 50,
    private val gyroMagThreshold: Double = 0.05,
    private val accelVarianceThreshold: Double = 0.08,
    private val gravityDeviationThreshold: Double = 0.35,
    private val requiredConsecutive: Int = 25
) {
    private val gyroBuffer = DoubleArray(windowSize)
    private val axBuffer = DoubleArray(windowSize)
    private val ayBuffer = DoubleArray(windowSize)
    private val azBuffer = DoubleArray(windowSize)

    private var writeIndex = 0
    private var filled = 0
    private var consecutiveStatic = 0

    val isStatic: Boolean
        get() = consecutiveStatic >= requiredConsecutive

    /** 返回当前是否判定为静止。 */
    fun add(gyroMagnitude: Double, ax: Double, ay: Double, az: Double): Boolean {
        gyroBuffer[writeIndex] = gyroMagnitude
        axBuffer[writeIndex] = ax
        ayBuffer[writeIndex] = ay
        azBuffer[writeIndex] = az
        writeIndex = (writeIndex + 1) % windowSize
        if (filled < windowSize) filled++

        if (filled < windowSize) {
            consecutiveStatic = 0
            return false
        }

        var gyroSum = 0.0
        var axSum = 0.0
        var aySum = 0.0
        var azSum = 0.0
        for (i in 0 until windowSize) {
            gyroSum += gyroBuffer[i]
            axSum += axBuffer[i]
            aySum += ayBuffer[i]
            azSum += azBuffer[i]
        }
        val inv = 1.0 / windowSize
        val gyroMean = gyroSum * inv
        val axMean = axSum * inv
        val ayMean = aySum * inv
        val azMean = azSum * inv

        var variance = 0.0
        for (i in 0 until windowSize) {
            val dx = axBuffer[i] - axMean
            val dy = ayBuffer[i] - ayMean
            val dz = azBuffer[i] - azMean
            variance += dx * dx + dy * dy + dz * dz
        }
        variance *= inv

        val accelNorm = sqrt(axMean * axMean + ayMean * ayMean + azMean * azMean)
        val gravityDeviation = abs(accelNorm - gravity)

        val staticNow = gyroMean < gyroMagThreshold &&
            variance < accelVarianceThreshold &&
            gravityDeviation < gravityDeviationThreshold

        consecutiveStatic = if (staticNow) consecutiveStatic + 1 else 0
        return isStatic
    }

    fun reset() {
        writeIndex = 0
        filled = 0
        consecutiveStatic = 0
        gyroBuffer.fill(0.0)
        axBuffer.fill(0.0)
        ayBuffer.fill(0.0)
        azBuffer.fill(0.0)
    }
}
