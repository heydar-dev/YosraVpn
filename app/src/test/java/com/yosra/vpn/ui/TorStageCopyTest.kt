package com.yosra.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorStageCopyTest {
    @Test fun poolDetailShowsTransportChoiceAndCounts() {
        val (en, fa) = TorStageCopy.detail("transport obfs4 · 6 bridges · obfs4=6")
        assertTrue(en.contains("obfs4"))
        assertTrue(fa.contains("نوع پل"))
        assertTrue(fa.contains("6 پل"))
    }

    @Test fun poolFallbackIsExplicit() {
        val (en, fa) = TorStageCopy.detail(
            "transport snowflake -> auto (no usable snowflake) · 96 bridges · webtunnel=90, obfs4=6",
        )
        assertTrue(en.contains("automatic"))
        assertTrue(fa.contains("خودکار"))
    }

    @Test fun bootstrapDetailShowsPercentAndPhaseOnly() {
        // Stall budget is diagnostic detail (facts/raw log), not a step line.
        val (en, fa) = TorStageCopy.detail(
            "71% · Loading relay descriptors · stall budget 120s",
        )
        assertEquals("71% · Loading relay descriptors", en)
        assertTrue(fa.contains("71٪"))
        assertTrue(!fa.contains("مهلت سکون"))
    }

    @Test fun failureKeepsRealTransportName() {
        val (_, fa) = TorStageCopy.detail(
            "Tor stuck at 71% after 120s stall budget. obfs4 bridge is not completing the circuit.",
        )
        assertTrue(fa.contains("obfs4"))
        assertTrue(fa.contains("71٪"))
    }

    @Test fun factKeysAndSourcesTranslate() {
        assertEquals("منبع: تازه‌سازی Moat", TorStageCopy.factKey("source refreshed (Moat)").second)
        assertEquals("مهلت اتصال اولیه", TorStageCopy.factKey("bootstrap timeout").second)
        assertEquals("خودکار", TorStageCopy.factValue("exit country", "auto").second)
        assertEquals("DE", TorStageCopy.factValue("exit country", "de").second)
    }
}
