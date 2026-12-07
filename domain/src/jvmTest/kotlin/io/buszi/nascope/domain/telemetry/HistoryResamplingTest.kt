package io.buszi.nascope.domain.telemetry

import io.buszi.nascope.domain.model.telemetry.MetricHistory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class HistoryResamplingTest {

    /** Points [spacing] seconds apart from [start], valued by their index. */
    private fun series(count: Int, spacing: Double, start: Double = 1_000.0) =
        List(count) { start + it * spacing } to List(count) { it.toFloat() }

    @Test
    fun denserServerDataTakesTheLatestPointAtOrBeforeEachSlot() {
        val (timestamps, values) = series(count = 16, spacing = 2.0) // 1000 .. 1030

        // Slots at 1015, 1020, 1025, 1030: points 7 (1014), 10 (1020), 12 (1024), 15 (1030).
        assertEquals(listOf(7f, 10f, 12f, 15f), resampleHistory(timestamps, values, 5.seconds, 4))
    }

    @Test
    fun sparserServerDataRepeatsAPointUntilTheNextOne() {
        val (timestamps, values) = series(count = 3, spacing = 10.0) // 1000, 1010, 1020

        assertEquals(
            listOf(0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 2f),
            resampleHistory(timestamps, values, 2.seconds, 11),
        )
    }

    @Test
    fun fewerPointsThanSlotsLeavesTheOldestSlotsEmpty() {
        val (timestamps, values) = series(count = 3, spacing = 2.0)

        assertEquals(listOf(null, null, 0f, 1f, 2f), resampleHistory(timestamps, values, 2.seconds, 5))
    }

    @Test
    fun aGapLongerThanTheServerEverWaitsIsEmpty() {
        // Recording stopped after 1004 and resumed at 1100.
        val timestamps = listOf(1_000.0, 1_002.0, 1_004.0, 1_100.0)
        val values = listOf(1f, 2f, 3f, 4f)

        val slots = resampleHistory(timestamps, values, 10.seconds, 11) // 1000, 1010, ..., 1100
        assertEquals(listOf(1f, 3f, 3f, 3f, null, null, null, null, null, null, 4f), slots)
    }

    @Test
    fun aLongSlotPeriodAcceptsPointsAsOldAsOnePeriod() {
        val timestamps = listOf(1_000.0, 1_060.0, 1_120.0)

        assertEquals(listOf(1f, 2f, 3f), resampleHistory(timestamps, listOf(1f, 2f, 3f), 1.minutes, 3))
    }

    @Test
    fun nullValuesStayNull() {
        val timestamps = listOf(1_000.0, 1_002.0, 1_004.0)

        assertEquals(listOf(1f, null, 3f), resampleHistory(timestamps, listOf(1f, null, 3f), 2.seconds, 3))
    }

    @Test
    fun anEmptyHistoryIsAllEmptySlots() {
        assertEquals(listOf(null, null), resampleHistory(emptyList(), emptyList(), 2.seconds, 2))
    }

    @Test
    fun invalidArgumentsAreRejected() {
        assertFailsWith<IllegalArgumentException> { resampleHistory(listOf(1.0), listOf(1f), 0.seconds, 2) }
        assertFailsWith<IllegalArgumentException> { resampleHistory(listOf(1.0), listOf(1f), 2.seconds, 0) }
        assertFailsWith<IllegalArgumentException> { resampleHistory(listOf(1.0), emptyList(), 2.seconds, 2) }
    }

    @Test
    fun aSeriesOfAHistoryIsResampledByFieldAndItem() {
        val history = MetricHistory(
            listOf(1_000.0, 1_002.0),
            mapOf(
                "total" to mapOf(null to listOf(5f, 6f)),
                "bytes_recv" to mapOf("eth0" to listOf(7f, 8f)),
            ),
        )

        assertEquals(listOf(5f, 6f), history.resample("total", slotPeriod = 2.seconds, slotCount = 2))
        assertEquals(listOf(7f, 8f), history.resample("bytes_recv", "eth0", 2.seconds, 2))
        assertNull(history.resample("bytes_recv", "eth1", 2.seconds, 2))
        assertNull(history.resample("user", slotPeriod = 2.seconds, slotCount = 2))
    }

    @Test
    fun theTrailingRunStopsAtTheNewestGap() {
        assertEquals(listOf(3f, 4f), listOf(1f, null, 3f, 4f).trailingRun())
        assertEquals(emptyList(), listOf(1f, null).trailingRun())
        assertEquals(listOf(1f, 2f), listOf(1f, 2f).trailingRun())
    }

    @Test
    fun theSumPerSlotAddsTheItemsThatHaveAValue() {
        val items = mapOf<String?, List<Float?>>("a" to listOf(null, 1f, 2f), "b" to listOf(null, null, 3f))

        assertEquals(listOf(null, 1f, 5f), items.sumPerSlot())
        assertEquals(emptyList(), emptyMap<String?, List<Float?>>().sumPerSlot())
    }
}
