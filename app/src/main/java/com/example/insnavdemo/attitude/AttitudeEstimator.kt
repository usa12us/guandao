package com.example.insnavdemo.attitude

import com.example.insnavdemo.model.EulerAngles
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 捷联姿态解算：陀螺仪角速度积分四元数，每个采样做归一化。
 *
 * 坐标系约定：
 *  - 载体系 b 为 FRD（前-右-下），导航系 n 为 NED（北-东-地）。
 *  - 静止时加速度计测得的是比力 f^b，方向指向“上”，即水平放置时 f^b ≈ (0, 0, -g)。
 *  - 初始横滚、俯仰由静止比力矢量估计，初始航向由用户装订（无法仅凭重力确定）。
 */
class AttitudeEstimator(private val gravity: Double = 9.80665) {

    var quaternion: Quaternion = Quaternion.IDENTITY
        private set

    /** 用静止比力（载体系）和装订航向完成初始对准。 */
    fun reset(accelBody: DoubleArray?, headingRad: Double) {
        val (roll, pitch) = if (accelBody != null) {
            rollPitchFromSpecificForce(accelBody)
        } else {
            0.0 to 0.0
        }
        quaternion = Quaternion.fromEulerZyx(roll, pitch, headingRad).normalized()
    }

    /**
     * 姿态更新：q_{k+1} = q_k ⊗ Δq(ω_b, dt)。
     * 这里 Δq 使用载体系角速度构造，符合 q 表示 C_b^n 的约定。
     */
    fun update(omegaBody: DoubleArray, dtSec: Double) {
        require(omegaBody.size == 3) { "角速度必须是三维向量" }
        if (!dtSec.isFinite() || dtSec <= 0.0) return
        val rate = sqrt(
            omegaBody[0] * omegaBody[0] + omegaBody[1] * omegaBody[1] + omegaBody[2] * omegaBody[2]
        )
        if (!rate.isFinite() || rate < 1e-9) return
        val delta = Quaternion.fromAxisAngle(omegaBody, rate * dtSec)
        quaternion = (quaternion * delta).normalized()
    }

    fun euler(): EulerAngles = eulerOf(quaternion)

    fun rotationMatrix(): Mat3 = quaternion.rotationMatrix()

    companion object {
        /**
         * 由静止比力估计横滚和俯仰：
         * f^b = (sinθ, -sinφcosθ, -cosφcosθ)，因此
         * pitch = asin(fx/|f|)，roll = atan2(-fy, -fz)。
         * 不使用航向信息，航向不可由重力观测。
         */
        fun rollPitchFromSpecificForce(accelBody: DoubleArray): Pair<Double, Double> {
            require(accelBody.size == 3) { "比力必须是三维向量" }
            val norm = sqrt(
                accelBody[0] * accelBody[0] +
                    accelBody[1] * accelBody[1] +
                    accelBody[2] * accelBody[2]
            )
            if (!norm.isFinite() || norm < 1e-6) return 0.0 to 0.0
            val fx = accelBody[0] / norm
            val fy = accelBody[1] / norm
            val fz = accelBody[2] / norm
            val roll = atan2(-fy, -fz)
            val pitch = asin(fx.coerceIn(-1.0, 1.0))
            return roll to pitch
        }

        /** 由姿态矩阵提取 ZYX 欧拉角，航向归一化到 [0, 2π)。 */
        fun eulerOf(q: Quaternion): EulerAngles {
            val c = q.rotationMatrix().m
            val pitch = asin((-c[6]).coerceIn(-1.0, 1.0))
            val roll = atan2(c[7], c[8])
            var heading = atan2(c[3], c[0])
            if (heading < 0.0) heading += 2.0 * PI
            return EulerAngles(roll, pitch, heading)
        }

        fun gravityFromStaticAccel(accelBody: DoubleArray): Double {
            val norm = sqrt(
                accelBody[0] * accelBody[0] +
                    accelBody[1] * accelBody[1] +
                    accelBody[2] * accelBody[2]
            )
            return norm
        }

        /** 将角度归一化到 (-180, 180]，用于计算航向变化量。 */
        fun normalizeDeltaDeg(deg: Double): Double {
            var d = deg % 360.0
            if (d > 180.0) d -= 360.0
            if (d <= -180.0) d += 360.0
            return d
        }
    }
}
