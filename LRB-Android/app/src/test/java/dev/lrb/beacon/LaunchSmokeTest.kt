package dev.lrb.beacon

import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import dev.lrb.beacon.ui.ChartView
import dev.lrb.beacon.ui.MeterView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * LAUNCH SMOKE TEST — the regression guard for "app crashed instantly".
 * Inflates the real MainActivity (real theme, real layout, real custom views)
 * on JVM via Robolectric and runs onCreate to completion. Any InflateException,
 * theme violation, missing-id NPE or startup-path crash fails here before a
 * release is ever cut.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaunchSmokeTest {

    @Test
    fun launchMainActivityOnCreateCompletes() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val cap = activity.findViewById<TextView>(R.id.capText)
                val stats = activity.findViewById<TextView>(R.id.statsText)
                val log = activity.findViewById<TextView>(R.id.logText)
                val preset = activity.findViewById<TextView>(R.id.presetInfo)
                val selfCheck = activity.findViewById<TextView>(R.id.permCheckText)
                assertTrue(cap.text.isNotEmpty())
                assertTrue(stats.text.isNotEmpty())
                assertTrue(log.text.isNotEmpty())
                assertTrue(preset.text.isNotEmpty())
                // v1.1.3: the runtime self-check must render on every API level
                assertNotNull(selfCheck)
                assertTrue(selfCheck.text.contains("RUNTIME SELF-CHECK"))
                assertNotNull(activity.findViewById<TextView>(R.id.pillTx))
                assertNotNull(activity.findViewById<TextView>(R.id.pillRx))
            }
        }
    }

    @Test
    fun instrumentViewsAcceptLiveDataWithoutCrashing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val meter = activity.findViewById<MeterView>(R.id.meter)
                val chart = activity.findViewById<ChartView>(R.id.chart)
                val link = activity.findViewById<dev.lrb.beacon.ui.PacketLinkView>(R.id.packetLink)
                assertNotNull(meter)
                assertNotNull(chart)
                assertNotNull(link)
                meter.update(-87, 42.0, 2.6, 60.0)
                meter.notifyPacket(3)
                assertEquals(-87, meter.currentRssiForTest)
                meter.invalidate()
                chart.invalidate()
                link.invalidate()
            }
        }
    }
}
