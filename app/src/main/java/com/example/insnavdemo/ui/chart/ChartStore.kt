package com.example.insnavdemo.ui.chart

import kotlin.math.ceil

/** 曲线通道定义，同一图表内只放单位一致的物理量。 */
enum class ChartChannel(val displayName: String, val unit: String) {
    ACC_X("加速度计 ax", "m/s²"),
    ACC_Y("加速度计 ay", "m/s²"),
    ACC_Z("加速度计 az", "m/s²"),
    GYRO_X("陀螺仪 gx", "rad/s"),
    GYRO_Y("陀螺仪 gy", "rad/s"),
    GYRO_Z("陀螺仪 gz", "rad/s"),
    NAV_ACC_N("导航系 aN", "m/s²"),
    NAV_ACC_E("导航系 aE", "m/s²"),
    NAV_ACC_D("导航系 aD", "m/s²"),
    VEL_N("北向速度 vN", "m/s"),
    VEL_E("东向速度 vE", "m/s"),
    VEL_D("地向速度 vD", "m/s"),
    SPEED("合速度", "m/s"),
    POS_N("北向位移", "m"),
    POS_E("东向位移", "m"),
    POS_D("地向位移", "m"),
    ROLL("横滚角", "°"),
    PITCH("俯仰角", "°"),
    HEADING("航向角", "°")
}

/** 曲线分组：同组通道单位一致，可共用一个纵轴。 */
data class ChartGroup(val name: String, val channels: List<ChartChannel>) {
    companion object {
        val ALL = listOf(
            ChartGroup("加速度计三轴 (m/s²)", listOf(ChartChannel.ACC_X, ChartChannel.ACC_Y, ChartChannel.ACC_Z)),
            ChartGroup("陀螺仪三轴 (rad/s)", listOf(ChartChannel.GYRO_X, ChartChannel.GYRO_Y, ChartChannel.GYRO_Z)),
            ChartGroup("导航系线加速度 (m/s²)", listOf(ChartChannel.NAV_ACC_N, ChartChannel.NAV_ACC_E, ChartChannel.NAV_ACC_D)),
            ChartGroup("导航系三轴速度 (m/s)", listOf(ChartChannel.VEL_N, ChartChannel.VEL_E, ChartChannel.VEL_D)),
            ChartGroup("合速度 (m/s)", listOf(ChartChannel.SPEED)),
            ChartGroup("导航系三轴位移 (m)", listOf(ChartChannel.POS_N, ChartChannel.POS_E, ChartChannel.POS_D)),
            ChartGroup("姿态角 (°)", listOf(ChartChannel.ROLL, ChartChannel.PITCH, ChartChannel.HEADING))
        )
    }
}

data class ChartWindow(
    val times: FloatArray,
    val series: List<FloatArray>,
    val channelNames: List<String>,
    val unit: String
)

/**
 * 有界环形曲线缓存：容量固定，写满后覆盖最旧数据，避免长时间采集导致内存无限增长。
 */
class ChartStore(val capacity: Int = 12_000) {

    private val times = FloatArray(capacity)
    private val values = Array(ChartChannel.values().size) { FloatArray(capacity) }
    private var start = 0
    private var count = 0

    @Synchronized
    fun append(timeSec: Float, channelValues: FloatArray) {
        require(channelValues.size == ChartChannel.values().size) { "通道数量不匹配" }
        val index = (start + count) % capacity
        times[index] = timeSec
        for (i in channelValues.indices) {
            values[i][index] = channelValues[i]
        }
        if (count < capacity) {
            count++
        } else {
            start = (start + 1) % capacity
        }
    }

    @Synchronized
    fun clear() {
        start = 0
        count = 0
    }

    @Synchronized
    fun size(): Int = count

    /**
     * 读取指定通道的最近数据，并按 maxPoints 做等间隔抽稀。
     * 数据量较小时不做抽稀，保证曲线细节。
     */
    @Synchronized
    fun readWindow(channels: List<ChartChannel>, maxPoints: Int = 1500): ChartWindow {
        if (channels.isEmpty() || count == 0) {
            return ChartWindow(FloatArray(0), emptyList(), emptyList(), "")
        }
        val stride = maxOf(1, ceil(count.toDouble() / maxPoints.toDouble()).toInt())
        val indices = ArrayList<Int>(count / stride + 2)
        var i = 0
        while (i < count) {
            indices += (start + i) % capacity
            i += stride
        }
        val lastIndex = (start + count - 1) % capacity
        if (indices.isEmpty() || indices.last() != lastIndex) indices += lastIndex

        val t = FloatArray(indices.size) { times[indices[it]] }
        val series = channels.map { ch ->
            val src = values[ch.ordinal]
            FloatArray(indices.size) { src[indices[it]] }
        }
        return ChartWindow(
            times = t,
            series = series,
            channelNames = channels.map { it.displayName },
            unit = channels.first().unit
        )
    }
}

/** 水平轨迹点缓存，同样采用固定容量环形数组。 */
class TrajectoryStore(val capacity: Int = 5000) {

    private val north = FloatArray(capacity)
    private val east = FloatArray(capacity)
    private var start = 0
    private var count = 0

    @Synchronized
    fun append(n: Float, e: Float) {
        val index = (start + count) % capacity
        north[index] = n
        east[index] = e
        if (count < capacity) {
            count++
        } else {
            start = (start + 1) % capacity
        }
    }

    @Synchronized
    fun clear() {
        start = 0
        count = 0
    }

    @Synchronized
    fun size(): Int = count

    /** 返回按时间顺序排列的 (north, east) 交错数组，最多取最近 maxPoints 个点。 */
    @Synchronized
    fun snapshot(maxPoints: Int = 3000): FloatArray {
        if (count == 0) return FloatArray(0)
        val stride = maxOf(1, ceil(count.toDouble() / maxPoints.toDouble()).toInt())
        val out = ArrayList<Float>(count / stride * 2 + 2)
        var i = 0
        while (i < count) {
            val idx = (start + i) % capacity
            out += north[idx]
            out += east[idx]
            i += stride
        }
        val last = (start + count - 1) % capacity
        if (out.size < 2 || out[out.size - 2] != north[last] || out[out.size - 1] != east[last]) {
            out += north[last]
            out += east[last]
        }
        return out.toFloatArray()
    }
}
