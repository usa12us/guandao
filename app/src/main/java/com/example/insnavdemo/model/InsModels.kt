package com.example.insnavdemo.model

/** 一次惯性测量单元采样。加速度为 Android 传感器原始坐标，单位 m/s²；陀螺仪单位 rad/s。 */
data class ImuSample(
    val timestampNs: Long,
    val receivedTimeMs: Long,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gx: Float,
    val gy: Float,
    val gz: Float
)

/** 姿态角，内部统一使用弧度；界面显示时再转换为度。 */
data class EulerAngles(
    val rollRad: Double,
    val pitchRad: Double,
    val headingRad: Double,
    val headingDeltaRad: Double = 0.0
)

/** 解算模式：纯惯导 / 零速修正辅助。 */
enum class NavMode(val displayName: String) {
    PURE_INERTIAL("纯惯导演示"),
    ZUPT_ASSISTED("零速修正辅助")
}

/** 用户装订的初始条件。角度单位：度；速度单位：m/s（NED）。 */
data class InitialConditions(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val altitudeM: Double,
    val headingDeg: Double,
    val headingAbsolute: Boolean,
    val vNorth: Double = 0.0,
    val vEast: Double = 0.0,
    val vDown: Double = 0.0,
    val positionSource: String = "手动输入"
)

/** 惯导解算输出快照，由解算线程生成、界面线程只读。 */
data class InsSnapshot(
    val timeSec: Double,
    val dtSec: Double,
    val rollDeg: Double,
    val pitchDeg: Double,
    val headingDeg: Double,
    val headingDeltaDeg: Double,
    val navAccN: Double,
    val navAccE: Double,
    val navAccD: Double,
    val navAccMagnitude: Double,
    val velN: Double,
    val velE: Double,
    val velD: Double,
    val speed: Double,
    val posN: Double,
    val posE: Double,
    val posD: Double,
    val horizontalDistance: Double,
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val altitudeM: Double,
    val zuptActive: Boolean,
    val staticDetected: Boolean,
    val sampleCount: Long,
    val timestampRegressionCount: Long,
    val gapCount: Long,
    val integrationSkipped: Boolean,
    val mode: NavMode,
    val gyroBiasX: Double,
    val gyroBiasY: Double,
    val gyroBiasZ: Double
) {
    companion object {
        /** 解算尚未开始时的空快照，避免界面层出现大量 null 判断。 */
        fun empty(mode: NavMode = NavMode.PURE_INERTIAL) = InsSnapshot(
            timeSec = 0.0, dtSec = 0.0,
            rollDeg = 0.0, pitchDeg = 0.0, headingDeg = 0.0, headingDeltaDeg = 0.0,
            navAccN = 0.0, navAccE = 0.0, navAccD = 0.0, navAccMagnitude = 0.0,
            velN = 0.0, velE = 0.0, velD = 0.0, speed = 0.0,
            posN = 0.0, posE = 0.0, posD = 0.0, horizontalDistance = 0.0,
            latitudeDeg = 0.0, longitudeDeg = 0.0, altitudeM = 0.0,
            zuptActive = false, staticDetected = false,
            sampleCount = 0, timestampRegressionCount = 0, gapCount = 0,
            integrationSkipped = false, mode = mode,
            gyroBiasX = 0.0, gyroBiasY = 0.0, gyroBiasZ = 0.0
        )
    }
}
