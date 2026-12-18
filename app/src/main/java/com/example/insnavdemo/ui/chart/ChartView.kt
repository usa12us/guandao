package com.example.insnavdemo.ui.chart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * 自绘多通道曲线视图：带图例、单位、时间轴和自动刻度，一次最多显示同单位的 3 条曲线。
 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var window: ChartWindow = ChartWindow(FloatArray(0), emptyList(), emptyList(), "")
    private val colors = intArrayOf(Color.parseColor("#1565C0"), Color.parseColor("#D84315"), Color.parseColor("#2E7D32"))

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#607D8B")
        strokeWidth = 2f
        textSize = 24f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0E0E0")
        strokeWidth = 1f
    }
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeJoin = Paint.Join.ROUND
    }

    fun setData(newWindow: ChartWindow) {
        window = newWindow
        invalidate()
    }

    fun clear() {
        window = ChartWindow(FloatArray(0), emptyList(), emptyList(), "")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.WHITE)

        val padLeft = 110f
        val padRight = 24f
        val padTop = 70f
        val padBottom = 64f
        val plotW = w - padLeft - padRight
        val plotH = h - padTop - padBottom
        if (plotW <= 0 || plotH <= 0) return

        // 坐标轴
        canvas.drawLine(padLeft, padTop, padLeft, padTop + plotH, axisPaint)
        canvas.drawLine(padLeft, padTop + plotH, padLeft + plotW, padTop + plotH, axisPaint)
        canvas.drawLine(padLeft, padTop, padLeft + plotW, padTop, gridPaint)
        canvas.drawLine(padLeft + plotW, padTop, padLeft + plotW, padTop + plotH, gridPaint)

        val times = window.times
        if (times.isEmpty() || window.series.isEmpty()) {
            axisPaint.textSize = 28f
            canvas.drawText("暂无数据", padLeft + 40f, padTop + plotH / 2f, axisPaint)
            axisPaint.textSize = 24f
            return
        }

        var minV = Double.MAX_VALUE
        var maxV = -Double.MAX_VALUE
        for (s in window.series) {
            for (v in s) {
                if (v.isFinite()) {
                    if (v < minV) minV = v.toDouble()
                    if (v > maxV) maxV = v.toDouble()
                }
            }
        }
        if (minV > maxV) {
            minV = -1.0
            maxV = 1.0
        }
        if (abs(maxV - minV) < 1e-9) {
            minV -= 1.0
            maxV += 1.0
        }
        val margin = (maxV - minV) * 0.1
        minV -= margin
        maxV += margin
        val step = niceStep((maxV - minV) / 4.0)

        // 横向网格与纵轴刻度
        var v = ceil(minV / step) * step
        while (v <= maxV + 1e-9) {
            val y = padTop + plotH - ((v - minV) / (maxV - minV) * plotH).toFloat()
            canvas.drawLine(padLeft, y, padLeft + plotW, y, gridPaint)
            axisPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatValue(v), padLeft - 8f, y + 8f, axisPaint)
            v += step
        }

        // 时间轴刻度
        val tStart = times.first()
        val tEnd = times.last()
        val tSpan = maxOf(tEnd - tStart, 0.1f)
        axisPaint.textAlign = Paint.Align.CENTER
        for (i in 0..4) {
            val frac = i / 4f
            val t = tStart + tSpan * frac
            val x = padLeft + plotW * frac
            canvas.drawLine(x, padTop + plotH, x, padTop + plotH + 8f, axisPaint)
            canvas.drawText("%.1f".format(t), x, padTop + plotH + 34f, axisPaint)
        }
        axisPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("时间 / s", padLeft, h - 10f, axisPaint)

        // 曲线
        for ((idx, s) in window.series.withIndex()) {
            linePaint.color = colors[idx % colors.size]
            var prevX = Float.NaN
            var prevY = Float.NaN
            for (i in times.indices) {
                val value = s[i]
                if (!value.isFinite()) {
                    prevX = Float.NaN
                    continue
                }
                val x = padLeft + (times[i] - tStart) / tSpan * plotW
                val y = padTop + plotH - ((value - minV) / (maxV - minV) * plotH).toFloat()
                if (!prevX.isNaN()) canvas.drawLine(prevX, prevY, x, y, linePaint)
                prevX = x
                prevY = y
            }
        }

        // 图例与单位
        var lx = padLeft
        val ly = 36f
        for ((idx, name) in window.channelNames.withIndex()) {
            legendPaint.color = colors[idx % colors.size]
            canvas.drawRect(lx, ly - 20f, lx + 26f, ly + 4f, legendPaint)
            legendPaint.color = Color.parseColor("#212121")
            canvas.drawText(name, lx + 34f, ly, legendPaint)
            lx += 34f + legendPaint.measureText(name) + 28f
        }
        legendPaint.color = Color.parseColor("#455A64")
        canvas.drawText("单位：${window.unit}", w - 200f, ly, legendPaint)
    }

    private fun niceStep(raw: Double): Double {
        if (raw <= 0.0 || !raw.isFinite()) return 1.0
        val exp = floor(log10(raw))
        val base = raw / 10.0.pow(exp)
        val nice = when {
            base <= 1.0 -> 1.0
            base <= 2.0 -> 2.0
            base <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * 10.0.pow(exp)
    }

    private fun formatValue(v: Double): String =
        if (abs(v) >= 1000) "%.0f".format(v) else if (abs(v) >= 1) "%.2f".format(v) else "%.3f".format(v)
}
