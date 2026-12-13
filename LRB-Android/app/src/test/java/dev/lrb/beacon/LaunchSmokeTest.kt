package dev.lrb.beacon

import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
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
 * release is ever cut — the same failure class that shipped in v1.0.0.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaunchSmokeTest {

    @Test fun activityInflatesRealLayoutAndBindsEveryControl() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertNotNull(a.findViewById<MeterView>(R.id.meter))
            assertNotNull(a.findViewById<ChartView>(R.id.chart))
            assertNotNull(a.findViewById<TextView>(R.id.capText))
            assertNotNull(a.findViewById<TextView>(R.id.statsText))
            assertNotNull(a.findViewById<TextView>(R.id.logText))
            assertNotNull(a.findViewById<TextView>(R.id.presetInfo))
            assertNotNull(a.findViewById<Spinner>(R.id.spinnerPreset))
            assertNotNull(a.findViewById<Spinner>(R.id.spinnerPhy))
            assertNotNull(a.findViewById<Spinner>(R.id.spinnerTxPower))
            assertNotNull(a.findViewById<Spinner>(R.id.spinnerInterval))
            assertNotNull(a.findViewById<Spinner>(R.id.spinnerScanMode))
            assertNotNull(a.findViewById<EditText>(R.id.editMessage))
            assertNotNull(a.findViewById<EditText>(R.id.editMarker))
            assertNotNull(a.findViewById<EditText>(R.id.editPl0))
            assertNotNull(a.findViewById<EditText>(R.id.editN))
            assertNotNull(a.findViewById<Button>(R.id.btnStartTx))
            assertNotNull(a.findViewById<Button>(R.id.btnStartRx))
            assertNotNull(a.findViewById<Button>(R.id.btnStartTxLegacy))
            assertNotNull(a.findViewById<Button>(R.id.btnStop))
            assertNotNull(a.findViewById<Button>(R.id.btnMarker))
            assertNotNull(a.findViewById<Button>(R.id.btnExport))
            // 1 manual entry + 7 documented field presets
            assertEquals(8, a.findViewById<Spinner>(R.id.spinnerPreset).adapter.count)
            assertEquals(6, a.findViewById<Spinner>(R.id.spinnerTxPower).adapter.count)
            assertEquals("60", a.findViewById<EditText>(R.id.editPl0).text.toString())
            assertEquals("2.6", a.findViewById<EditText>(R.id.editN).text.toString())
        }
    }

    @Test fun instrumentViewsAcceptLiveDataWithoutCrashing() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val meter = a.findViewById<MeterView>(R.id.meter)
            val chart = a.findViewById<ChartView>(R.id.chart)
            meter.update(-89, 42.0, 2.6, 60.0)
            meter.notifyPacket(1L)
            chart.invalidate()
            EngineHub.appendLog("smoke: instrument fed -89 dBm @ 42 m")
            assertTrue(EngineHub.log.value.isNotEmpty())
        }
    }
}
