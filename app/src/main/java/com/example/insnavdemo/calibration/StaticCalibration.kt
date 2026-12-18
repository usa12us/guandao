package com.example.insnavdemo.calibration

import com.example.insnavdemo.model.ImuSample
import com.example.insnavdemo.navigation.SensorFrame
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 静止校准：持续约 5 秒采集静止数据，估计陀螺仪零偏，并用加速度计均值提取重力方向，
 * 供初始横滚/俯仰对准使用。
 *
 * 重要说明：
 *  1. 静止时加速度计测量的是比力 f^b，其中包含重力反作用（水平放置时约为 (0,0,-g)）。
 *     因此绝对不能在解算前把加速度计均值当作零偏全部扣除，否则会同时扣掉重力。
 *  2. 本实现只用加速度计均值做初始对准，加速度计零偏默认取 0，不进行静默修正。
 *  3. 陀螺仪零偏取静止窗口内的均值（真实零输入时输出应接近 0 rad/s）。
 */
class StaticCalibration(
    private val durationSec: Double = 5.0,
    private val gravity: Double = 9.80665
) {
    data class Result(
        val success: Boolean,
        val message: String,
        val gyroBiasBody: DoubleArray?,
        val meanAccelBody: DoubleArray?,
        val sampleCount: Int,
        val maxGyroStd: Double,
        val gravityDeviation: Double
    )

    private var active = false
    private var startTimestampNs = 0L
    private var count = 0
    private val sumGyro = DoubleArray(3)
    private val sumSqGyro = DoubleArray(3)
    private val sumAccel = DoubleArray(3)

    val isActive: Boolean get() = active

    fun start(startTimestampNs: Long) {
        active = true
        this.startTimestampNs = startTimestampNs
        count = 0
        sumGyro.fill(0.0)
        sumSqGyro.fill(0.0)
        sumAccel.fill(0.0)
    }

    /** 加入一个样本，返回 0~1 的校准进度。未在采集时返回 0。 */
    fun add(sample: ImuSample): Double {
        if (!active) return 0.0
        val g = SensorFrame.gyroToBody(sample)
        val a = SensorFrame.accelToBody(sample)
        for (i in 0 until 3) {
            sumGyro[i] += g[i]
            sumSqGyro[i] += g[i] * g[i]
            sumAccel[i] += a[i]
        }
        count++
        val elapsed = (sample.timestampNs - startTimestampNs) / 1_000_000_000.0
        if (!elapsed.isFinite()) return 0.0
        return (elapsed / durationSec).coerceIn(0.0, 1.0)
    }

    fun finish(): Result {
        val n = count
        active = false
        if (n < 30) {
            return Result(
                success = false,
                message = "校准失败：有效样本不足（$n 个），请保持静止后重试",
                gyroBiasBody = null,
                meanAccelBody = null,
                sampleCount = n,
                maxGyroStd = 0.0,
                gravityDeviation = 0.0
            )
        }
        val inv = 1.0 / n
        val meanGyro = DoubleArray(3) { sumGyro[it] * inv }
        val meanAccel = DoubleArray(3) { sumAccel[it] * inv }

        var maxStd = 0.0
        for (i in 0 until 3) {
            val mean = meanGyro[i]
            val variance = (sumSqGyro[i] * inv - mean * mean).coerceAtLeast(0.0)
            maxStd = maxOf(maxStd, sqrt(variance))
        }
        val meanAccelNorm = sqrt(
            meanAccel[0] * meanAccel[0] + meanAccel[1] * meanAccel[1] + meanAccel[2] * meanAccel[2]
        )
        val gravityDeviation = abs(meanAccelNorm - gravity)

        val success = maxStd <= 0.12 && gravityDeviation <= 0.6
        val message = if (success) {
            "校准完成：陀螺零偏 (%.4f, %.4f, %.4f) rad/s，样本 %d 个；加速度计均值仅用于初始对准"
                .format(meanGyro[0], meanGyro[1], meanGyro[2], n)
        } else if (maxStd > 0.12) {
            "校准失败：检测到明显运动（陀螺角速度标准差 %.3f rad/s），请保持手机静止" .format(maxStd)
        } else {
            "校准失败：加速度模值与重力偏差 %.2f m/s²，请检查手机是否稳定放置".format(gravityDeviation)
        }

        return Result(
            success = success,
            message = message,
            gyroBiasBody = if (success) meanGyro else null,
            meanAccelBody = if (success) meanAccel else null,
            sampleCount = n,
            maxGyroStd = maxStd,
            gravityDeviation = gravityDeviation
        )
    }

    fun cancel() {
        active = false
        count = 0
        sumGyro.fill(0.0)
        sumSqGyro.fill(0.0)
        sumAccel.fill(0.0)
    }
}
