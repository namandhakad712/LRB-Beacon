package dev.lrb.beacon.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import dev.lrb.beacon.EngineHub

/**
 * Dependency-free live chart: RSSI time series (color per received PHY) +
 * 0..1 PRR strip. Redraws at ~4 Hz while a session runs.
 */
class ChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33888888"); strokeWidth = 1f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#888888"); textSize = 26f }
    private val path = Path()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f }
    private val prrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2E7D32"); strokeWidth = 3f; style = Paint.Style.STROKE }

    private var lastRedraw = 0L

    init {
        postInRect()
    }

    private fun postInRect() {
        postDelayed({
            val now = System.currentTimeMillis()
            if (now - lastRedraw > 250) {
                lastRedraw = now
                invalidate()
            }
            postInRect()
        }, 250)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val series = EngineHub.chartSeries.value
        val w = width.toFloat(); val h = height.toFloat()
        for (i in 0..4) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }
        canvas.drawText("RSSI dBm", 8f, 30f, textPaint)
        if (series.size < 2) {
            canvas.drawText("waiting for packets…", w / 2 - 130f, h / 2, textPaint)
            return
        }
        val t0 = series.first().first
        val t1 = maxOf(series.last().first, t0 + 1)
        val rssiMin = -127f
        val rssiMax = -40f
        val span = (rssiMax - rssiMin).coerceAtLeast(1f)
        val colors = intArrayOf(Color.parseColor("#1976D2"), Color.parseColor("#7B1FA2"))
        var prevPhy = series.first().third
        path.reset()
        var drawing = false
        for ((t, rssi, phy) in series) {
            val x = w * (t - t0).toFloat() / (t1 - t0).toFloat()
            val y = h * (rssiMax - rssi) / span
            if (phy != prevPhy) {
                if (drawing) canvas.drawPath(path, linePaint.apply { color = colorOf(prevPhy, colors) })
                path.reset(); drawing = false; prevPhy = phy
            }
            if (!drawing) { path.moveTo(x, y); drawing = true } else path.lineTo(x, y)
        }
        if (drawing) canvas.drawPath(path, linePaint.apply { color = colorOf(prevPhy, colors) })
        val prr = EngineHub.prr.value
        canvas.drawRect(8f, h - 34f, 8f + (w - 16f) * prr.toFloat(), h - 26f, prrPaint)
        canvas.drawText(
            "PRR(uniq/sent)=${String.format("%.2f", prr)}  n=${series.size}  " +
                "PHY: ${EngineHub.lastPhyActual.value ?: "-"}",
            8f, h - 4f, textPaint
        )
    }

    private fun colorOf(phy: Int, colors: IntArray): Int =
        if (phy == android.bluetooth.BluetoothDevice.PHY_LE_CODED) colors[1] else colors[0]
}
