package dev.lrb.beacon

import org.junit.Assert.*
import org.junit.Test

/**
 * v1.2.2 regression tests — TX-restart semantics for receiver-side dedup.
 *
 * Field evidence 2026-12-24 (Tecno KE5k RX of Redmi 11 Prime TX): 9 START
 * presses during one receiver session produced 194 false "dup" rows out of
 * 412 (47%!) because the dedup key was devId:seq and the sender resets seq
 * to 0 on every start. Seq is monotone WITHIN a run, so the discriminator
 * is seq motion:
 *
 *   forward distance (cur-last)&0xFFFF <= 32768 -> same run (loss, or the
 *     65535→0 wrap step) — dup detection keeps working;
 *   backward motion outside the wrap zone (last>0xF000 && cur<0x1000)
 *     with a drop > 16 -> a fresh TX run: the re-sent seq values are FRESH
 *     frames. Steps <= 16 stay with the dup logic (controller repeats).
 */
class RestartDetectionTest {

    /** Mirrors ScannerEngine.handle()'s restart predicate exactly. */
    private fun isRestart(lastSeq: Int, curSeq: Int): Boolean {
        if (lastSeq < 0) return false
        if (curSeq == lastSeq) return false
        val fwdDist = (curSeq - lastSeq) and 0xFFFF
        if (fwdDist <= 32768) return false
        if (lastSeq > 0xF000 && curSeq < 0x1000) return false
        return ((lastSeq - curSeq) and 0xFFFF) > 16
    }

    @Test fun fieldCase_HighSeqToZero_IsRestart() {
        // 2026-12-24 Redmi run07 ended at seq 238; next run started at 0.
        assertTrue(isRestart(238, 0))
    }

    @Test fun fieldCase_InterleavedRuns_AreRestarts() {
        // run04 (coded) ended seq 64 → run05 (S2) began at 0 — field row pair.
        assertTrue(isRestart(64, 0))
        // 263 → 5: run00 → run01 in the same session.
        assertTrue(isRestart(263, 5))
        // 200 → 3: restart already a few frames in when first seen.
        assertTrue(isRestart(200, 3))
    }

    @Test fun forwardWrap_IsNotRestart() {
        // Same run crossing the 16-bit boundary: 65535 → 0.
        assertFalse(isRestart(65535, 0))
        // 65534 → 1 (one packet lost at the wrap).
        assertFalse(isRestart(65534, 1))
        // 64000 → 3 (wrap plus losses) stays in the wrap zone.
        assertFalse(isRestart(64000, 3))
    }

    @Test fun inRunLossBurst_IsNotRestart() {
        // Big but plausible in-run gaps read as forward — never restarts.
        assertFalse(isRestart(100, 400))
        assertFalse(isRestart(0, 4095))
    }

    @Test fun firstEverFrame_IsNotRestart() {
        assertFalse(isRestart(-1, 0))
        assertFalse(isRestart(-1, 258))
    }

    @Test fun smallBackwardJitter_IsControllerRepeatNotRestart() {
        // The controller may repeat the last frame briefly before new data
        // lands; those must go to the dup logic, not reset the run.
        assertFalse(isRestart(200, 199))
        assertFalse(isRestart(200, 184))
    }
}
