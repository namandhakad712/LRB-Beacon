package dev.lrb.beacon.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import dev.lrb.beacon.R
import kotlin.math.roundToInt

/**
 * Scientific signal-strength meter.
 *
 * The fill maps RSSI from −110 dBm (empty) to −40 dBm (full). Zone colors are
 * anchored to VERIFIED sensitivity floors, not arbitrary bars:
 *   ≥ −60 dBm  excellent (green)
 *   ≥ −75 dBm  good (blue)
 *   ≥ −85 dBm  degraded (amber)
 *   ≥ −96 dBm  near LE 1M silicon floor (orange) — nRF52840-class −96 dBm @ 1 Mbps
 *   <  −96 dBm only LE Coded S=8 (red) reaches (−103 dBm silicon floor)
 * Threshold ticks are drawn at −96 (1M floor) and −103 (S8 floor) so the
 * operator sees exactly how much margin remains before each PHY drops out.
 * A packet pulse (expanding, fading ring at the fill edge) fires on every new
 * unique packet — the UI translation of "a packet just made it".
 *
 * Chrome colors come from the token resources (light+dark aware); the zone
 * colors and the pulse hue are data semantics (they mirror lrb_phy_coded
 * #EE7733) and stay constant across themes by design.
 */
class MeterView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_track); style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_faint); strokeWidth = 1.5f * dp }
    private val tickLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_faint); textSize = 9f * dp }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_secondary)
        textSize = 10f * dp; letterSpacing = 0.06f }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_primary)
        textSize = 15f * dp; isFakeBoldText = true }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_faint); textSize = 10f * dp }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * dp; color = 0xEE7733 }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lrb_text_faint); textSize = 8.5f * dp }

    private var rssi: Int? = null
    private var distanceM: Double? = null
    private var modelN = 2.6
    private var modelPl0 = 60.0

    private var fillLevel = 0f          // target
    private var shownLevel = 0f         // animated toward target
    private var pulseT0 = 0L            // SystemClock.elapsedRealtime() of last packet
    private var lastRxCount = -1L

    /** Push the latest receiver state; safe to call at any cadence. */
    fun update(r: Int?, distM: Double?, n: Double, pl0: Double) {
        modelN = n; modelPl0 = pl0
        distanceM = distM
        if (r != rssi) {
            rssi = r
            fillLevel = r?.let { ((it + 110f) / 70f).coerceIn(0f, 1f) } ?: 0f
        }
        kick()
    }

    /** Called with the current unique-packet counter; emits a pulse on change. */
    fun notifyPacket(rxUniqueCount: Long) {
        if (rxUniqueCount > 0 && rxUniqueCount != lastRxCount) {
            pulseT0 = SystemClock.elapsedRealtime()
            lastRxCount = rxUniqueCount
            kick()
        }
    }

    /** Test hook: the last pushed RSSI value. */
    val currentRssiForTest: Int? get() = rssi

    private fun kick() { postInvalidateDelayed(16) }

    private fun zoneColor(dbm: Int): Int = when {
        dbm >= -60 -> 0xFF2E7D32.toInt()
        dbm >= -75 -> 0xFF1976D2.toInt()
        dbm >= -85 -> 0xFFF9A825.toInt()
        dbm >= -96 -> 0xFFEF6C00.toInt()
        else -> 0xFFC62828.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val pad = 14f * dp
        val trackTop = 34f * dp
        val trackH = 14f * dp
        val trackW = w - 2 * pad

        // header row
        canvas.drawText("SIGNAL STRENGTH", pad, 15f * dp, labelPaint)
        val r = rssi
        val valueText = if (r != null) "$r dBm" else "— dBm  (no packets)"
        canvas.drawText(valueText, w - pad - valuePaint.measureText(valueText), 16f * dp, valuePaint)

        // track + animated fill
        canvas.drawRoundRect(
            RectF(pad, trackTop, pad + trackW, trackTop + trackH),
            trackH / 2, trackH / 2, trackPaint
        )
        val target = if (r != null) fillLevel else 0f
        shownLevel += (target - shownLevel) * 0.30f
        if (kotlin.math.abs(target - shownLevel) < 0.002f) shownLevel = target
        if (shownLevel > 0.005f) {
            val col = if (r != null) zoneColor(r) else 0xFF888888.toInt()
            fillPaint.color = col
            canvas.drawRoundRect(
                RectF(pad, trackTop, pad + trackW * shownLevel, trackTop + trackH),
                trackH / 2, trackH / 2, fillPaint
            )
        }

        // sensitivity-floor ticks (position in the same mapping as the fill)
        for (pair in arrayOf(-96 to "1M", -103 to "S8")) {
            val x = pad + trackW * ((pair.first + 110f) / 70f)
            canvas.drawLine(x, trackTop - 4f * dp, x, trackTop + trackH + 4f * dp, tickPaint)
            canvas.drawText(pair.second, x + 3f * dp, trackTop + trackH + 12f * dp, tickLabelPaint)
        }

        // packet pulse at the fill edge
        val age = SystemClock.elapsedRealtime() - pulseT0
        val pulseActive = pulseT0 > 0 && age < 450
        if (pulseActive) {
            val f = age / 450f
            pulsePaint.alpha = ((1f - f) * 160).roundToInt().coerceIn(0, 255)
            val cx = pad + trackW * shownLevel
            val cy = trackTop + trackH / 2
            canvas.drawCircle(cx, cy, (6 + 22 * f) * dp, pulsePaint)
        }

        // zone legend — five chips decode the fill color at a glance
        val legendY = height - 30f * dp
        val legend = arrayOf(
            0xFF2E7D32.toInt() to "excellent ≥-60",
            0xFF1976D2.toInt() to "good ≥-75",
            0xFFF9A825.toInt() to "degraded ≥-85",
            0xFFEF6C00.toInt() to "1M edge ≥-96",
            0xFFC62828.toInt() to "S8-only"
        )
        var lx = pad
        for ((col, lab) in legend) {
            chipPaint.color = col
            canvas.drawRoundRect(
                RectF(lx, legendY - 5f * dp, lx + 6f * dp, legendY + 5f * dp),
                2f * dp, 2f * dp, chipPaint)
            canvas.drawText(lab, lx + 9f * dp, legendY + 3f * dp, legendPaint)
            lx += 9f * dp + legendPaint.measureText(lab) + 6f * dp
        }

        // distance line (model estimate, clearly labeled as model)
        val d = distanceM
        val distLine = if (d != null) {
            "est. distance %.0f m  ·  log-dist model PL0=%.0f dB, n=%.2f".format(d, modelPl0, modelN)
        } else {
            "est. distance —  (needs RX fix + TX payload GPS)"
        }
        canvas.drawText(distLine, pad, height - 8f * dp, subPaint)

        // keep animating while a transition or pulse is live
        if (pulseActive || shownLevel != target) postInvalidateDelayed(16)
    }
}
