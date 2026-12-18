package com.example.insnavdemo.attitude

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 姿态四元数 q = (w, x, y, z)，表示从载体系 b 到导航系 n 的旋转 C_b^n。
 * 载体系 b：x 向前、y 向右、z 向下（FRD）。
 * 导航系 n：北-东-地（NED）。
 */
data class Quaternion(val w: Double, val x: Double, val y: Double, val z: Double) {

    fun norm(): Double = sqrt(w * w + x * x + y * y + z * z)

    /** 归一化，防止长时间积分后数值漂移。零四元数退化为单位四元数。 */
    fun normalized(): Quaternion {
        val n = norm()
        if (!n.isFinite() || n < 1e-12) return IDENTITY
        return Quaternion(w / n, x / n, y / n, z / n)
    }

    /** 四元数乘法：q1 * q2 表示先执行 q2 旋转、再执行 q1 旋转（同一坐标系下）。 */
    operator fun times(other: Quaternion): Quaternion = Quaternion(
        w * other.w - x * other.x - y * other.y - z * other.z,
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w
    )

    /** 转换为载体系到导航系的旋转矩阵（行优先 3x3）。 */
    fun rotationMatrix(): Mat3 {
        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z
        return Mat3(
            doubleArrayOf(
                1 - 2 * (yy + zz), 2 * (xy - wz), 2 * (xz + wy),
                2 * (xy + wz), 1 - 2 * (xx + zz), 2 * (yz - wx),
                2 * (xz - wy), 2 * (yz + wx), 1 - 2 * (xx + yy)
            )
        )
    }

    companion object {
        val IDENTITY = Quaternion(1.0, 0.0, 0.0, 0.0)

        /** 由旋转轴（可非单位向量）和转角构造增量四元数。 */
        fun fromAxisAngle(axis: DoubleArray, angleRad: Double): Quaternion {
            require(axis.size == 3) { "旋转轴必须是三维向量" }
            val axisNorm = sqrt(axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2])
            if (!angleRad.isFinite() || abs(angleRad) < 1e-15 || axisNorm < 1e-12) return IDENTITY
            val half = angleRad / 2.0
            val s = sin(half) / axisNorm
            return Quaternion(cos(half), axis[0] * s, axis[1] * s, axis[2] * s)
        }

        /** 由 ZYX 欧拉角（横滚、俯仰、航向）构造四元数，顺序 Rz * Ry * Rx。 */
        fun fromEulerZyx(rollRad: Double, pitchRad: Double, headingRad: Double): Quaternion {
            val cr = cos(rollRad / 2)
            val sr = sin(rollRad / 2)
            val cp = cos(pitchRad / 2)
            val sp = sin(pitchRad / 2)
            val cy = cos(headingRad / 2)
            val sy = sin(headingRad / 2)
            val qx = Quaternion(cr, sr, 0.0, 0.0)
            val qy = Quaternion(cp, 0.0, sp, 0.0)
            val qz = Quaternion(cy, 0.0, 0.0, sy)
            return (qz * qy * qx).normalized()
        }
    }
}

/** 三维旋转矩阵，行优先存储，仅实现本工程需要的乘法与转置。 */
class Mat3(val m: DoubleArray) {
    init {
        require(m.size == 9) { "旋转矩阵必须是 3x3" }
    }

    operator fun times(v: DoubleArray): DoubleArray {
        require(v.size == 3) { "向量必须是三维" }
        return doubleArrayOf(
            m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
            m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
            m[6] * v[0] + m[7] * v[1] + m[8] * v[2]
        )
    }

    fun transpose(): Mat3 = Mat3(
        doubleArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8])
    )
}
