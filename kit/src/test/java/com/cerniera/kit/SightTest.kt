package com.cerniera.kit

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Met Office's scale for how far one can see, at each of its edges (25 Dec 2026). */
class SightTest {
    @Test fun everyBandAndItsEdges() {
        for ((m, word) in listOf(0.0 to "Very poor", 999.0 to "Very poor", 1_000.0 to "Poor", 4_000.0 to "Poor", 4_001.0 to "Moderate", 10_000.0 to "Moderate",
            10_001.0 to "Good", 20_000.0 to "Good", 20_001.0 to "Very good", 40_000.0 to "Very good", 40_001.0 to "Excellent")) assertEquals("$m", word, WeatherCard.sight(m))
    }
}
