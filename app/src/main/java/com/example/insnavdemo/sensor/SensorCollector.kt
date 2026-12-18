package com.example.insnavdemo.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.example.insnavdemo.model.ImuSample
import kotlin.math.roundToInt

/**
 * 传感器采集：在独立 HandlerThread 上注册加速度计和陀螺仪，回调中只做轻量配对与转发，
 * 不做解算和 UI 操作。
 *
 * 采样配对策略：以陀螺仪事件为触发时刻，搭配最近一次加速度计值。
 * dt 由相邻陀螺仪 event.timestamp 计算，不假设采样周期绝对固定。
 */
class SensorCollector(
    context: Context,
    private val onSample: (ImuSample) -> Unit
) {
    data class Status(
        val available: Boolean,
        val message: String,
        val accelName: String,
        val gyroName: String,
        val targetHz: Int
    )

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null
    private var registered = false

    @Volatile
    var actualHz: Double = 0.0
        private set

    @Volatile
    var lastSampleElapsedMs: Long = 0L
        private set

    private var latestAx = 0f
    private var latestAy = 0f
    private var latestAz = 0f
    private var latestAccelTimestampNs = 0L
    private var hasAccelValue = false

    private var rateWindowStartNs = 0L
    private var rateCount = 0

    private var currentStatus = Status(
        available = false,
        message = "传感器尚未启动",
        accelName = accelerometer?.name ?: "不存在",
        gyroName = gyroscope?.name ?: "不存在",
        targetHz = 0
    )

    fun status(): Status = currentStatus

    fun start(targetHz: Int): Status {
        stop()
        val sm = sensorManager
        if (sm == null) {
            currentStatus = Status(false, "无法获取 SensorManager", "不存在", "不存在", targetHz)
            return currentStatus
        }
        if (accelerometer == null || gyroscope == null) {
            val missing = buildString {
                if (accelerometer == null) append("加速度计")
                if (gyroscope == null) {
                    if (isNotEmpty()) append("、")
                    append("陀螺仪")
                }
            }
            currentStatus = Status(
                available = false,
                message = "设备缺少${missing}，无法进行惯导解算。原始数据将无法完整采集。",
                accelName = accelerometer?.name ?: "不存在",
                gyroName = gyroscope?.name ?: "不存在",
                targetHz = targetHz
            )
            return currentStatus
        }

        val thread = HandlerThread("imu-sensor").also { it.start() }
        sensorThread = thread
        val handler = Handler(thread.looper)
        sensorHandler = handler
        val periodUs = (1_000_000.0 / targetHz.coerceIn(10, 200)).roundToInt()
        registered = try {
            sm.registerListener(listener, accelerometer, periodUs, handler) &&
                sm.registerListener(listener, gyroscope, periodUs, handler)
        } catch (e: Exception) {
            false
        }
        if (!registered) {
            currentStatus = Status(false, "传感器注册失败：${e2s()}", accelerometer.name, gyroscope.name, targetHz)
            stop()
            return currentStatus
        }
        hasAccelValue = false
        rateWindowStartNs = 0L
        rateCount = 0
        actualHz = 0.0
        currentStatus = Status(
            available = true,
            message = "传感器运行中（目标 ${targetHz} Hz，实际频率以上方显示为准）",
            accelName = accelerometer.name,
            gyroName = gyroscope.name,
            targetHz = targetHz
        )
        return currentStatus
    }

    fun stop() {
        if (registered) {
            try {
                sensorManager?.unregisterListener(listener)
            } catch (_: Exception) {
            }
            registered = false
        }
        sensorThread?.quitSafely()
        sensorThread = null
        sensorHandler = null
        actualHz = 0.0
        currentStatus = currentStatus.copy(
            available = false,
            message = "传感器已停止"
        )
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    latestAx = event.values[0]
                    latestAy = event.values[1]
                    latestAz = event.values[2]
                    latestAccelTimestampNs = event.timestamp
                    hasAccelValue = true
                }

                Sensor.TYPE_GYROSCOPE -> {
                    if (!hasAccelValue) return
                    // 加速度计长时间未更新时不再拿旧值配对，避免产生错误样本
                    if (event.timestamp - latestAccelTimestampNs > 500_000_000L) return
                    val sample = ImuSample(
                        timestampNs = event.timestamp,
                        receivedTimeMs = System.currentTimeMillis(),
                        ax = latestAx,
                        ay = latestAy,
                        az = latestAz,
                        gx = event.values[0],
                        gy = event.values[1],
                        gz = event.values[2]
                    )
                    lastSampleElapsedMs = System.currentTimeMillis()
                    updateRate(event.timestamp)
                    onSample(sample)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            // 教学演示不处理精度等级变化
        }
    }

    private fun updateRate(timestampNs: Long) {
        if (rateWindowStartNs == 0L) {
            rateWindowStartNs = timestampNs
            rateCount = 0
            return
        }
        rateCount++
        val elapsed = (timestampNs - rateWindowStartNs) / 1_000_000_000.0
        if (elapsed >= 1.0) {
            actualHz = rateCount / elapsed
            rateWindowStartNs = timestampNs
            rateCount = 0
        }
    }

    private fun e2s(): String = "系统拒绝注册传感器"
}
