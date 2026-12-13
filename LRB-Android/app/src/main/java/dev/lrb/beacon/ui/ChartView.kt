package dev.lrb.beacon.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import dev.lrb.beacon.EngineHub

/**
 * Dependency-free live chart: RSSI time series colored per received PHY
 * (LE 1M = #0077BB, Coded = #EE7733 — the same data-identity hues as the
 * paper figures), dashed sensitivity-floor guides at −96 / −103 dBm
 * (nRF52840-class silicon floors) so the operator sees packet margin
 * against real physics, a packet pulse ring on every new unique packet,
 * and the 0..1 PRR strip. Redraws at ~4 Hz while attached; the redraw loop
 * stops when the view detaches (no leaked handler chains, no idle burn).
 */
class ChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33888888"); strokeWidth = 1f }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55888888"); strokeWidth = 1f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#888888"); textSize = 10f * dp }
    private val path = Path()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val prrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2E7D32"); strokeWidth = 3f; style = Paint.Style.STROKE }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * dp; color = Color.parseColor("#EE7733") }

    /** Data-identity palette: index 0 = LE 1M, index 1 = LE Coded. */
    private val colors = intArrayOf(Color.parseColor("#0077BB"), Color.parseColor("#EE7733"))

    private var lastRedraw = 0L
    private var lastRxCount = 0L
    private var pulseT0 = 0L
    private var running = true

    init {
        postInRect()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    private fun postInRect() {
        if (!running) return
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
        val rssiMin = -127f
        val rssiMax = -40f
        val span = (rssiMax - rssiMin).coerceAtLeast(1f)

        // sensitivity-floor guides, same mapping as the series
        for (pair in arrayOf(-96 to "1M floor", -103 to "S8 floor")) {
            val y = h * (rssiMax - pair.first) / span
            canvas.drawLine(0f, y, w, y, guidePaint)
            canvas.drawText(pair.second, w - 66f * dp, y - 3f * dp, textPaint)
        }
        canvas.drawText("RSSI dBm", 8f * dp, 12f * dp, textPaint)

        // PHY legend chips
        chipPaint.color = colors[0]; canvas.drawRect(8f * dp, 16f * dp, 15f * dp, 20f * dp, chipPaint)
        canvas.drawText("1M", 17f * dp, 20f * dp, textPaint)
        chipPaint.color = colors[1]; canvas.drawRect(36f * dp, 16f * dp, 43f * dp, 20f * dp, chipPaint)
        canvas.drawText("CODED", 45f * dp, 20f * dp, textPaint)
        // dashed floor guides are part of the legend too — one gray chip
        chipPaint.color = Color.parseColor("#888888")
        canvas.drawRect(76f * dp, 16f * dp, 83f * dp, 20f * dp, chipPaint)
        canvas.drawText("floors -96/-103 dBm", 85f * dp, 20f * dp, textPaint)

        // packet pulse bookkeeping (counted before any early exit)
        val rx = EngineHub.rxCountNoDup.value
        if (rx > lastRxCount) { pulseT0 = SystemClock.elapsedRealtime(); lastRxCount = rx }

        if (series.isNotEmpty()) {
            val t0 = series.first().first
            val t1 = maxOf(series.last().first, t0 + 1)
            if (series.size >= 2) {
                var prevPhy = series.first().third
                path.reset()
                var drawing = false
                for ((t, rssi, phy) in series) {
                    val x = w * (t - t0).toFloat() / (t1 - t0).toFloat()
                    val y = h * (rssiMax - rssi) / span
                    if (phy != prevPhy) {
                        if (drawing) canvas.drawPath(path, linePaint.apply { color = colorOf(prevPhy) })
                        path.reset(); drawing = false; prevPhy = phy
                    }
                    if (!drawing) { path.moveTo(x, y); drawing = true } else path.lineTo(x, y)
                }
                if (drawing) canvas.drawPath(path, linePaint.apply { color = colorOf(prevPhy) })
            }

            // pulse ring on the newest packet (also the very first one)
            val age = SystemClock.elapsedRealtime() - pulseT0
            if (pulseT0 > 0 && age < 450) {
                val last = series.last()
                val x = w * (last.first - t0).toFloat() / (t1 - t0).toFloat()
                val y = h * (rssiMax - last.second) / span
                val f = age / 450f
                pulsePaint.alpha = ((1f - f) * 180).toInt().coerceIn(0, 255)
                canvas.drawCircle(x, y, (3f + 12f * f) * dp, pulsePaint)
            }
        } else {
            canvas.drawText("waiting for packets…", w / 2 - 52f * dp, h / 2, textPaint)
        }

        val prr = EngineHub.prr.value
        canvas.drawRect(8f * dp, h - 14f * dp, 8f * dp + (w - 16f * dp) * prr.toFloat(),
            h - 11f * dp, prrPaint)
        canvas.drawText(
            "PRR(uniq/sent)=${String.format("%.2f", prr)}  n=${series.size}  " +
                "PHY: ${EngineHub.lastPhyActual.value ?: "-"}",
            8f * dp, h - 2f * dp, textPaint
        )
    }

    private fun colorOf(phy: Int): Int =
        if (phy == android.bluetooth.BluetoothDevice.PHY_LE_CODED) colors[1] else colors[0]
}
