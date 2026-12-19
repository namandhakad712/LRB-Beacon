package dev.lrb.beacon.presets

import dev.lrb.beacon.core.LrbPayload

/**
 * Field-campaign presets — the documented experiment designs.
 *
 * Each preset configures PHY, interval, TX power, scan posture, and the
 * log-distance model priors (PL0 @ 1 m, path-loss exponent n) the receiver
 * uses for distance estimates. THE PRIORS ARE STARTING POINTS, NOT GROUND
 * TRUTH: the campaign's regression (LRB-Analysis/analyze_session.py) fits
 * per-site n and PL0 from measured data, and both sides log the model used
 * with every distance estimate. That honesty is the whole scientific point.
 *
 * TX power values are REQUESTED dBm — the controller clamps to what the
 * radio can do, and the stack-reported value is logged per packet
 * (adv_events.csv: tx_setting_dbm vs reported_tx_dbm).
 *
 * Scan postures (indices match MainActivity's RX spinner):
 *   0 = LOW_LATENCY dual-PHY (rescue sweep)
 *   1 = LOW_POWER dual-PHY   (passerby / endurance)
 *   2 = LOW_LATENCY 1M-only  (Find-My-like baseline)
 */
data class FieldPreset(
    val id: String,
    val name: String,
    val scenario: String,
    val phy: Int,
    val intervalMs: Int,
    val txDbm: Int,
    val mode: Int,
    val scanIdx: Int,
    val pl0Db: Double,
    val pathLossN: Double,
    val message: String,
    val rationale: String,
    /** Honest reception expectation, from field evidence + platform docs:
     * PHONE2PHONE = received on ordinary Android phones (1M primary PHY);
     * WINLEGACY = Windows radios receive only the legacy ≤31B advertisement;
     * RESEARCH = coded-PHY range legs — sent, but reception requires a coded-
     *   capable receiver (most phones claim the flag but never receive it). */
    val reach: String = "PHONE2PHONE"
)

object Presets {

    private const val PHY_1M = LrbPayload.PHY_LE_1M
    private const val PHY_S8 = LrbPayload.PHY_CODED_S8
    private const val TX_DEFAULT = 1 // AdvertisingSetParameters.TX_POWER_HIGH = +1 dBm

    val ALL = listOf(
        FieldPreset(
            "open_sky", "Open-Sky Baseline (LOS)",
            "Flat terrain, clear line of sight — the reference campaign leg.",
            PHY_S8, 1000, TX_DEFAULT, LrbPayload.MODE_RANGE_TEST, 0, 60.0, 2.0,
            "LRB BASELINE",
            "Free-space-like prior (n=2.0). Coded PHY carries the Core 6.1 " +
            "sensitivity advantage (−82 vs −70 dBm spec floor; −103 vs −96 dBm " +
            "silicon). 1 s interval balances PRR statistics against ≈0.6% duty " +
            "cycle for the 79 B frame at S=8.",
            "RESEARCH"
        ),
        FieldPreset(
            "urban", "Urban Canyon (NLOS)",
            "Street canyons, vehicles, concrete — the realistic distress case.",
            PHY_S8, 500, TX_DEFAULT, LrbPayload.MODE_RANGE_TEST, 0, 65.0, 3.2,
            "LRB URBAN",
            "Urban microcell path-loss prior (n=3.2, PL0 65 dB) reflecting " +
            "reflection/clutter losses; 500 ms interval doubles samples per " +
            "leg to keep the Wilson CI tight at short ranges.",
            "RESEARCH"
        ),
        FieldPreset(
            "forest", "Forest / Foliage (canopy)",
            "Tree canopy, wet foliage — foliage attenuation dominates.",
            PHY_S8, 500, TX_DEFAULT, LrbPayload.MODE_RANGE_TEST, 0, 70.0, 3.5,
            "LRB FOREST",
            "Foliage prior (n=3.5, PL0 70 dB): 2.4 GHz canopy loss is highly " +
            "variable with moisture — this leg exists to MEASURE it, the prior " +
            "is only the starting point. Coded S=8 FEC matters most where " +
            "multipath from trunks corrupts uncoded packets.",
            "RESEARCH"
        ),
        FieldPreset(
            "indoor", "Indoor Multi-Wall (NLOS)",
            "Rooms, walls, elevators — last-known-position beacons.",
            PHY_S8, 300, TX_DEFAULT, LrbPayload.MODE_RANGE_TEST, 0, 75.0, 4.0,
            "LRB INDOOR",
            "Multi-wall prior (n=4.0, PL0 75 dB). 300 ms interval keeps the " +
            "seq-gap loss metric resolvable across wall crossings; expect " +
            "high per-wall attenuation steps in the RSSI trace.",
            "RESEARCH"
        ),
        FieldPreset(
            "walk", "Walk-Away Range Test (LE 1M)",
            "Mobile regression leg — dense samples to fit n and PL0.",
            PHY_1M, 100, TX_DEFAULT, LrbPayload.MODE_RANGE_TEST, 0, 60.0, 2.6,
            "WALK TEST",
            "LE 1M baseline at the 100 ms minimum interval maximizes samples " +
            "per minute for the path-loss regression; expect a detection edge " +
            "in the tens of meters near ground (silicon floor −96 dBm @ 1M).",
            "PHONE2PHONE"
        ),
        FieldPreset(
            "sos", "SOS Endurance (stranded profile)",
            "The mission case: SOS flag, 10 s beacon, hours on fumes.",
            PHY_S8, 10000, TX_DEFAULT, LrbPayload.MODE_SOS, 1, 60.0, 2.6,
            "SOS",
            "10 s interval → ≈0.04–0.06 % duty depending on payload length " +
            "(≈5 µAh/h worst case) — the fuel-gauge leg " +
            "that measures the paper's reserve-runtime claim. LOW_POWER scan " +
            "on the receiver side models the passerby phone.",
            "RESEARCH"
        ),
        FieldPreset(
            "laptop", "Laptop Ground-Station Link",
            "Phone TX → Windows ground station (legacy advertisement — the " +
            "only form stock Windows radios reliably receive).",
            PHY_1M, 1000, TX_DEFAULT, LrbPayload.MODE_ANNOUNCE, 2, 60.0, 2.6,
            "WIN LINK",
            "Windows ≤23H2 has no public Coded-PHY scan API, and extended " +
            "advertising is opt-in on the watcher side (AllowExtendedAdver" +
            "tisements) plus unreliable on Intel radios — the guaranteed path " +
            "is the LEGACY 31-byte advertisement. This preset therefore runs " +
            "LEGACY TX; the full 45 B payload drops to the legacy subset " +
            "(id, seq, batt, PHY, mode, GPS, interval).",
            "WINLEGACY"
        )
    )

    fun byId(id: String): FieldPreset? = ALL.firstOrNull { it.id == id }
}
