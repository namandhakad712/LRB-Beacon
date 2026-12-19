package dev.lrb.beacon

import dev.lrb.beacon.presets.FieldPreset
import dev.lrb.beacon.presets.Presets
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.2.1 regression tests — the field-verified PHY-reach matrix.
 *
 * Field evidence 2026-12-19 (Tecno KE5k API 29 ↔ Redmi 11 Prime API 34):
 *  - LE 1M phone→phone: 12/12 unique packets received, seq 0..182.
 *  - Coded S2/S8: 728 advertisements sent, ZERO received by the MT6762 side
 *    (its isLeCodedPhySupported() bit claims support — reception never
 *    happens; OpenDroneID tested-phone data shows the same MT6762 class
 *    failing Long Range reception).
 *  - Windows station: extended advertisements never surfaced on stock
 *    Win 11 22H2/23H2 + Intel radio (extended reception is opt-in via
 *    AllowExtendedAdvertisements and unreliable there); legacy ≤31 B is
 *    the reliable path.
 *
 * These tests keep the preset metadata honest against those facts.
 */
class PresetReachTest {

    private fun preset(id: String): FieldPreset {
        val p = Presets.byId(id)
        assertNotNull("preset $id must exist", p)
        return p!!
    }

    @Test fun everyPresetDeclaresReach() {
        Presets.ALL.forEach { p ->
            assertTrue(
                "preset ${p.id} must declare one of PHONE2PHONE/WINLEGACY/RESEARCH",
                p.reach in setOf("PHONE2PHONE", "WINLEGACY", "RESEARCH"))
        }
    }

    @Test fun phoneToPhoneTemplatePresetIsReachableOnOrdinaryPhones() {
        // The quick-start "SEND · PHONE→PHONE" template applies this preset:
        // it must be 1M PHY — the only PHY ordinary phones actually receive.
        val p: FieldPreset = preset("walk")
        assertEquals("PHONE2PHONE", p.reach)
        assertEquals(dev.lrb.beacon.core.LrbPayload.PHY_LE_1M, p.phy)
    }

    @Test fun windowsTemplatePresetIsLegacyReachable() {
        // The "SEND · PHONE→WINDOWS" template applies this preset and its
        // steps must tell the user to press LEGACY.
        val p: FieldPreset = preset("laptop")
        assertEquals("WINLEGACY", p.reach)
        assertEquals(dev.lrb.beacon.core.LrbPayload.PHY_LE_1M, p.phy)
        assertTrue(
            "the laptop preset rationale must state the legacy requirement",
            p.rationale.contains("LEGACY"))
    }

    @Test fun codedLegsAreMarkedResearchNotReachable() {
        Presets.ALL.filter {
            it.phy != dev.lrb.beacon.core.LrbPayload.PHY_LE_1M
        }.forEach {
            assertEquals(
                "coded preset ${it.id} must be labeled RESEARCH (not reachable on ordinary phones)",
                "RESEARCH", it.reach)
        }
    }

    @Test fun atLeastOneWorkingPhoneLinkPresetExists() {
        assertTrue(
            "the campaign must ship at least one preset that works phone→phone",
            Presets.ALL.any { it.reach == "PHONE2PHONE" })
    }
}
