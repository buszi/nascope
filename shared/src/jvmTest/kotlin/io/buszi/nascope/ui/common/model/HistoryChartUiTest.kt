package io.buszi.nascope.ui.common.model

import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryChartUiTest {

    /** [count] points 2 s apart on the server's clock. */
    private fun timestamps(count: Int) = List(count) { 1_796_637_000.0 + it * 2 }

    @Test
    fun theSpanAndTheAxisComeFromTheServersTimestamps() {
        val chart = HistoryChartUi.from(timestamps(1200), List(1200) { 10f })!!

        assertEquals(40, chart.spanMinutes) // 1199 x 2 s
        assertEquals(listOf(40, 20, 0), chart.axisMinutesAgo)
    }

    @Test
    fun aLongHistoryIsThinnedToTheHighestPointOfEachRunSoASpikeStaysVisible() {
        val values = MutableList<Float?>(1200) { 10f }
        values[600] = 95f // a spike 20 minutes ago

        val chart = HistoryChartUi.from(timestamps(1200), values)!!

        assertEquals(HistoryChartUi.MaxPoints, chart.values.size)
        assertEquals(95f, chart.values.max())
        assertEquals(95f, chart.peak)
        assertEquals((10f * 1199 + 95f) / 1200, chart.average, 0.001f)
    }

    @Test
    fun pointsWithoutAValueAreLeftOutAndFewerThanTwoGiveNoChart() {
        val chart = HistoryChartUi.from(timestamps(4), listOf(null, 1f, null, 3f))!!

        assertEquals(listOf(1f, 3f), chart.values)
        assertEquals(0, chart.spanMinutes)
        assertNull(HistoryChartUi.from(timestamps(2), listOf(null, 1f)))
        assertNull(HistoryChartUi.from(emptyList(), emptyList()))
    }

    @Test
    fun pairsAreBuiltPerItemAndSkipItemsWithoutTwoValues() {
        val data = ObserveServerHistoryUseCase.Data(
            timestampsEpochSeconds = timestamps(3),
            first = mapOf("eth0" to listOf(1f, 2f, 3f), "lo" to listOf(null, null, 0f)),
            second = mapOf("eth0" to listOf(4f, 5f, 6f), "lo" to listOf(null, null, 0f)),
        )

        val pairs = HistoryChartPairUi.perItem(data)

        assertEquals(setOf("eth0"), pairs.keys)
        assertEquals(listOf(4f, 5f, 6f), pairs.getValue("eth0").second?.values)
        assertNull(HistoryChartPairUi.from(data, "missing"))
    }
}
