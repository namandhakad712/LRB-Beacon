package dev.lrb.beacon.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import dev.lrb.beacon.EngineHub
import dev.lrb.beacon.R
import kotlin.math.sin

/**
 * Live packet-flow scene — the link made visible.
 *
 * Left station = THIS phone in transmitter role, right station = receiver
 * role. Every dot is one REAL packet: dots stream out of the TX station when
 * [EngineHub.txCount] advances (one dot per advertised packet), and arrivals
 * burst at the RX station when [EngineHub.rxCountNoDup] advances (one burst
 * per unique packet received, colored by the PHY the stack actually used).
 * Nothing is simulated: when no packets flow, the scene shows IDLE /
 * LISTENING — never a fake animation.
 *
 * Chrome colors come from the theme tokens; data colors mirror the paper
 * palette (LE 1M = #0077BB, LE Coded = #EE7733) exactly like ChartView.
 */
class PacketLinkView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density

    // chrome (theme-aware)
    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_surface_alt) }
    private val chromePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_faint); textSize = 9.5f * dp }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_secondary); textSize = 10.5f * dp }
    private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_primary); textSize = 11f * dp }

    // scene
    private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * dp
        color = Color.parseColor("#44888888")
        pathEffect = DashPathEffect(floatArrayOf(7f * dp, 7f * dp), 0f) }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val burstPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dp }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.6f * dp }

    // data-identity hues (same as paper figures / ChartView)
    private val hue1M = Color.parseColor("#0077BB")
    private val hueCoded = Color.parseColor("#EE7733")

    private class Dot(var t0: Long, val hue: Int)
    private class Burst(var t0: Long, val hue: Int)

    private val dots = mutableListOf<Dot>()
    private val bursts = mutableListOf<Burst>()

    private var lastTx = 0L
    private var lastRx = 0L
    private var lastRxUnix = 0L
    private var lastFrame = 0L
    private var attached = false

    private val frameLoop = object : Runnable {
        override fun run() {
            if (!attached) return
            postInvalidateDelayed(33)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        lastFrame = System.currentTimeMillis()
        postInvalidateDelayed(33)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(frameLoop)
        super.onDetachedFromWindow()
    }

    private fun hueForPhy(phy: String?): Int = when (phy) {
        "LE_1M" -> hue1M
        "LE_2M" -> Color.parseColor("#3C9EEA")
        "CODED_S2", "CODED_S8" -> hueCoded
        else -> Color.parseColor("#8A929D")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val dt = (now - lastFrame).coerceAtMost(100L); lastFrame = now

        val pad = 16f * dp
        val midY = (height - 26f * dp) / 2f
        val stationW = 26f * dp
        val stationH = 46f * dp
        val txX = pad + stationW / 2
        val rxX = width - pad - stationW / 2

        val tx = EngineHub.txRunning.value
        val rx = EngineHub.rxRunning.value
        val txCount = EngineHub.txCount.value
        val rxCount = EngineHub.rxCountNoDup.value
        val rssi = EngineHub.lastRssi.value
        val phy = EngineHub.lastPhyActual.value

        // real packet events -> scene objects (event-driven, never simulated)
        if (txCount > lastTx) {
            repeat((txCount - lastTx).coerceAtMost(6).toInt()) { i ->
                dots.add(Dot(now - i * 40, hue1M))
            }
            lastTx = txCount
        }
        if (rxCount > lastRx) {
            bursts.add(Burst(now, hueForPhy(phy)))
            lastRx = rxCount
            lastRxUnix = now
        }

        // background panel
        val panel = RectF(0f, 0f, width.toFloat(), (height - 24f * dp))
        canvas.drawRoundRect(panel, 10f * dp, 10f * dp, surfacePaint)

        // air path
        val pathY = midY + 6f * dp
        canvas.drawLine(txX + stationW / 2 + 6f * dp, pathY,
                        rxX - stationW / 2 - 6f * dp, pathY, pathPaint)

        // traveling dots (spawned at TX edge; die at RX edge)
        val travelMs = 900f
        val startX = txX + stationW / 2 + 8f * dp
        val endX = rxX - stationW / 2 - 8f * dp
        val it = dots.iterator()
        while (it.hasNext()) {
            val d = it.next()
            val f = (now - d.t0) / travelMs
            if (f >= 1f) { it.remove(); continue }
            val x = startX + (endX - startX) * f
            val y = pathY - sin(f * Math.PI).toFloat() * 9f * dp
            dotPaint.color = d.hue
            dotPaint.alpha = ((1f - f) * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, (3.2f * dp) * (1f + 0.4f * f), dotPaint)
            dotPaint.alpha = 255
        }

        // arrival bursts at RX station
        val bit = bursts.iterator()
        while (bit.hasNext()) {
            val b = bit.next()
            val f = (now - b.t0) / 550f
            if (f >= 1f) { bit.remove(); continue }
            burstPaint.color = b.hue
            burstPaint.alpha = ((1f - f) * 220f).toInt().coerceIn(0, 255)
            burstPaint.strokeWidth = (2f * dp) * (1f - f) + 0.6f * dp
            canvas.drawCircle(rxX, midY, (10f + 22f * f) * dp, burstPaint)
        }

        // stations
        drawStation(canvas, txX, midY, stationW, stationH, "TX", tx, hue1M)
        drawStation(canvas, rxX, midY, stationW, stationH, "RX", rx, hueCoded)

        // status line — TX-stall turns it red: the advertiser looks "running"
        // but the packet counter is frozen (seen on Xiaomi/MTK in the field)
        val stalled = tx && EngineHub.txStalled.value
        val status = when {
            stalled -> "TX STALLED — advertiser silent 20s+ (OEM throttle? try LEGACY or another PHY)"
            tx && rx -> "REPEATER MODE — this phone is both sides"
            tx -> "TX LIVE — one dot per advertised packet"
            rx -> "LISTENING" + if (lastRxUnix == 0L || now - lastRxUnix > 4000)
                " — no packets yet" else ""
            else -> "IDLE — start TX (beacon) or RX (rescuer) below"
        }
        labelPaint.color = if (stalled) Color.parseColor("#C62828")
            else ContextCompat.getColor(context, R.color.lrb_text_secondary)
        canvas.drawText(status, pad, 15f * dp, labelPaint)

        // live counters (mono — machine truth)
        val rssiTxt = rssi?.let { " · RSSI $it dBm" } ?: ""
        val counters = "TX $txCount pkts · RX uniq $rxCount$rssiTxt"
        canvas.drawText(counters, pad, height - 8f * dp, monoPaint)
        canvas.drawText("one dot = one real packet · CSV is ground truth",
                        width - pad - chromePaint.measureText("one dot = one real packet · CSV is ground truth"),
                        height - 8f * dp, chromePaint)

        postInvalidateDelayed(33)
    }

    /** Station glyph: rounded phone body + antenna arcs when active + role label. */
    private fun drawStation(
        canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float,
        role: String, active: Boolean, hue: Int
    ) {
        val body = RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.lrb_track) }
        canvas.drawRoundRect(body, 6f * dp, 6f * dp, fill)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.4f * dp
            color = if (active) hue else ContextCompat.getColor(context, R.color.lrb_text_faint) }
        canvas.drawRoundRect(body, 6f * dp, 6f * dp, stroke)

        // screen slit
        val slit = RectF(cx - w / 5, cy - h / 6, cx + w / 5, cy + h / 6)
        fill.color = stroke.color
        fill.alpha = if (active) 230 else 90
        canvas.drawRoundRect(slit, 2f * dp, 2f * dp, fill)

        // antenna arcs radiate only while the radio is actually running
        if (active) {
            val t = (System.currentTimeMillis() % 1400L) / 1400f
            for (i in 0..1) {
                val f = ((t + i * 0.5f) % 1f)
                wavePaint.color = hue
                wavePaint.alpha = ((1f - f) * 170f).toInt().coerceIn(0, 255)
                val r = (7f + 11f * f) * dp
                canvas.drawArc(cx - r, cy - h / 2 - r, cx + r, cy - h / 2 + r,
                               215f, 110f, false, wavePaint)
            }
        }

        labelPaint.color = if (active) hue else ContextCompat.getColor(context, R.color.lrb_text_faint)
        val lx = cx - labelPaint.measureText(role) / 2
        canvas.drawText(role, lx, cy + h / 2 + 14f * dp, labelPaint)
    }
}
