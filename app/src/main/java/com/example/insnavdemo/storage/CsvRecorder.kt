package com.example.insnavdemo.storage

import android.content.Context
import android.net.Uri
import com.example.insnavdemo.model.ImuSample
import com.example.insnavdemo.model.InsSnapshot
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CSV 记录器：解算期间把原始传感器数据和解算结果逐行写入应用内部存储，
 * 内存中不累积数据；导出时通过系统文件选择器提供的 Uri 复制文件。
 */
class CsvRecorder(private val context: Context) {

    companion object {
        const val HEADER = "timestamp,raw_ax,raw_ay,raw_az,raw_gx,raw_gy,raw_gz," +
            "roll,pitch,heading,nav_an,nav_ae,nav_ad," +
            "velocity_n,velocity_e,velocity_d,speed," +
            "position_n,position_e,position_d,latitude,longitude,altitude,zupt_status," +
            "received_time_ms,elapsed_s,dt_s,mode,heading_delta,timestamp_regression_count,gap_count"
        const val MAX_FILE_BYTES = 100L * 1024L * 1024L
    }

    private var writer: BufferedWriter? = null
    private var file: File? = null
    private var rows = 0L
    private var limitReached = false

    @Synchronized
    fun start(): Boolean {
        stop()
        val dir = File(context.filesDir, "records")
        if (!dir.exists() && !dir.mkdirs()) return false
        val name = "ins_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
        val f = File(dir, name)
        return try {
            writer = BufferedWriter(FileWriter(f, false), 32 * 1024)
            writer?.write(HEADER)
            writer?.newLine()
            file = f
            rows = 0
            limitReached = false
            true
        } catch (e: IOException) {
            writer = null
            file = null
            false
        }
    }

    @Synchronized
    fun append(sample: ImuSample, snap: InsSnapshot) {
        val w = writer ?: return
        if (limitReached) return
        if (file != null && file!!.length() > MAX_FILE_BYTES) {
            limitReached = true
            return
        }
        try {
            w.write(
                String.format(
                    Locale.US,
                    "%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.4f,%.4f,%.4f," +
                        "%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f," +
                        "%.8f,%.8f,%.4f,%d,%d,%.3f,%.6f,%s,%.4f,%d,%d",
                    sample.timestampNs,
                    sample.ax, sample.ay, sample.az,
                    sample.gx, sample.gy, sample.gz,
                    snap.rollDeg, snap.pitchDeg, snap.headingDeg,
                    snap.navAccN, snap.navAccE, snap.navAccD,
                    snap.velN, snap.velE, snap.velD, snap.speed,
                    snap.posN, snap.posE, snap.posD,
                    snap.latitudeDeg, snap.longitudeDeg, snap.altitudeM,
                    if (snap.zuptActive) 1 else 0,
                    sample.receivedTimeMs,
                    snap.timeSec,
                    snap.dtSec,
                    snap.mode.name,
                    snap.headingDeltaDeg,
                    snap.timestampRegressionCount,
                    snap.gapCount
                )
            )
            w.newLine()
            rows++
            if (rows % 100L == 0L) w.flush()
        } catch (_: IOException) {
        }
    }

    @Synchronized
    fun flush() {
        try {
            writer?.flush()
        } catch (_: IOException) {
        }
    }

    @Synchronized
    fun stop(): File? {
        val f = file
        try {
            writer?.flush()
            writer?.close()
        } catch (_: IOException) {
        }
        writer = null
        file = null
        return f
    }

    @Synchronized
    fun currentFile(): File? = file

    @Synchronized
    fun rowsWritten(): Long = rows

    @Synchronized
    fun isRecording(): Boolean = writer != null

    @Synchronized
    fun isLimitReached(): Boolean = limitReached

    /** 将最近一次记录文件复制到用户选择的 Uri，返回导出说明；失败抛出异常。 */
    @Synchronized
    fun exportTo(uri: Uri): String {
        writer?.flush()
        val f = file ?: findLatestRecord() ?: throw IllegalStateException("还没有可导出的记录文件，请先开始解算")
        if (!f.exists() || f.length() == 0L) throw IllegalStateException("记录文件为空，无法导出")
        val out = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("无法打开目标文件")
        out.use { os ->
            FileInputStream(f).use { input ->
                input.copyTo(os, 64 * 1024)
            }
        }
        return "CSV 导出成功：共 ${rows} 行，文件 ${f.name}"
    }

    private fun findLatestRecord(): File? {
        val dir = File(context.filesDir, "records")
        if (!dir.isDirectory) return null
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".csv") }?.maxByOrNull { it.lastModified() }
    }
}
