package com.example.insnavdemo.ui.chart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.pow

/**
 * 水平二维轨迹视图：横轴东向（E，向右为正），纵轴北向（N，向上为正），
 * 标出起点、当前点，自动等比例缩放并绘制比例尺。
 */
class TrajectoryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: FloatArray = FloatArray(0) // [north0, east0, north1, east1, ...]

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#37474F")
        textSize = 24f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ECEFF1")
        strokeWidth = 1f
    }
    private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1565C0")
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val startPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2E7D32") }
    private val currentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D84315") }
    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#37474F")
        strokeWidth = 3f
    }

    fun setPoints(newPoints: FloatArray) {
        points = newPoints
        invalidate()
    }

    fun clear() {
        points = FloatArray(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.WHITE)

        val pad = 70f
        val plotW = w - pad * 2
        val plotH = h - pad * 2
        if (plotW <= 0 || plotH <= 0) return

        // 背景网格
        for (i in 0..4) {
            val x = pad + plotW * i / 4f
            val y = pad + plotH * i / 4f
            canvas.drawLine(x, pad, x, pad + plotH, gridPaint)
            canvas.drawLine(pad, y, pad + plotW, y, gridPaint)
        }
        canvas.drawRect(pad, pad, pad + plotW, pad + plotH, scalePaint)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("东向 E / m", w / 2f, h - 18f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("北向 N / m（向上）", pad, 36f, textPaint)

        val pointCount = points.size / 2
        if (pointCount == 0) {
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("暂无轨迹数据", w / 2f, h / 2f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }

        var minN = Double.MAX_VALUE
        var maxN = -Double.MAX_VALUE
        var minE = Double.MAX_VALUE
        var maxE = -Double.MAX_VALUE
        for (i in 0 until pointCount) {
            val n = points[i * 2].toDouble()
            val e = points[i * 2 + 1].toDouble()
            if (n < minN) minN = n
            if (n > maxN) maxN = n
            if (e < minE) minE = e
            if (e > maxE) maxE = e
        }
        // 确保起点 (0,0) 在显示范围内
        minN = minOf(minN, 0.0)
        maxN = maxOf(maxN, 0.0)
        minE = minOf(minE, 0.0)
        maxE = maxOf(maxE, 0.0)
        var spanN = max(maxN - minN, 1.0)
        var spanE = max(maxE - minE, 1.0)
        // 等比例缩放：取较大跨度统一比例，并在四周留 10% 边距
        val span = max(spanN, spanE) * 1.2
        val centerN = (minN + maxN) / 2.0
        val centerE = (minE + maxE) / 2.0
        val scale = minOf(plotW / span, plotH / span) // 像素/米
        val originX = pad + plotW / 2f
        val originY = pad + plotH / 2f

        fun sx(e: Double): Float = originX + ((e - centerE) * scale).toFloat()
        fun sy(n: Double): Float = originY - ((n - centerN) * scale).toFloat()

        // 轨迹路径
        val path = Path()
        for (i in 0 until pointCount) {
            val x = sx(points[i * 2 + 1].toDouble())
            val y = sy(points[i * 2].toDouble())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (pointCount > 1) canvas.drawPath(path, pathPaint)

        // 起点与当前点
        val startX = sx(points[1].toDouble())
        val startY = sy(points[0].toDouble())
        canvas.drawCircle(startX, startY, 9f, startPaint)
        val lastIdx = (pointCount - 1) * 2
        val curX = sx(points[lastIdx + 1].toDouble())
        val curY = sy(points[lastIdx].toDouble())
        canvas.drawCircle(curX, curY, 10f, currentPaint)
        textPaint.color = Color.parseColor("#2E7D32")
        canvas.drawText("起点", startX + 12f, startY - 10f, textPaint)
        textPaint.color = Color.parseColor("#D84315")
        canvas.drawText("当前", curX + 12f, curY - 10f, textPaint)
        textPaint.color = Color.parseColor("#37474F")

        // 比例尺：选择一个不超过图宽 1/4 的整齐长度
        val targetMeters = plotW / scale / 4.0
        val niceMeters = niceLength(targetMeters)
        val barPx = (niceMeters * scale).toFloat()
        val barX = pad + 16f
        val barY = pad + plotH - 18f
        canvas.drawLine(barX, barY, barX + barPx, barY, scalePaint)
        canvas.drawLine(barX, barY - 8f, barX, barY + 8f, scalePaint)
        canvas.drawLine(barX + barPx, barY - 8f, barX + barPx, barY + 8f, scalePaint)
        canvas.drawText("%.1f m".format(niceMeters), barX, barY - 12f, textPaint)

        // 坐标范围说明
        canvas.drawText("E范围 %.2f~%.2f m".format(minE, maxE), pad, h - 42f, textPaint.also { it.textSize = 20f })
        canvas.drawText("N范围 %.2f~%.2f m".format(minN, maxN), pad + 300f, h - 42f, textPaint)
        textPaint.textSize = 24f
    }

    private fun niceLength(raw: Double): Double {
        if (raw <= 0.0 || !raw.isFinite()) return 1.0
        val exp = kotlin.math.floor(kotlin.math.log10(raw))
        val base = raw / 10.0.pow(exp)
        val nice = when {
            base <= 1.0 -> 1.0
            base <= 2.0 -> 2.0
            base <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * 10.0.pow(exp)
    }
}
