package io.buszi.nascope.network.telemetry

import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.network.telemetry.v5.combineHistories
import io.buszi.nascope.network.telemetry.v5.parseV5History
import kotlin.test.Test
import kotlin.test.assertEquals

class V5HistoryTest {

    @Test
    fun singleValueSeriesHaveANullItem() {
        val history = parseV5History("""{"timestamps": [10.5, 12.5], "series": {"total": [3.0, 4.5]}}""").ok()

        assertEquals(MetricHistory(listOf(10.5, 12.5), mapOf("total" to mapOf(null to listOf(3f, 4.5f)))), history)
    }

    @Test
    fun listSeriesAreKeyedByItem() {
        val body = """{"timestamps": [1, 2], "series": {"bytes_recv": {"lo": [0, 0], "eth0": [10, 20.5]}}}"""

        assertEquals(
            mapOf("bytes_recv" to mapOf<String?, List<Float?>>("lo" to listOf(0f, 0f), "eth0" to listOf(10f, 20.5f))),
            parseV5History(body).ok().series,
        )
    }

    @Test
    fun valuesThatAreNotNumbersAreNull() {
        val body = """{"timestamps": [1, 2, 3, 4], "series": {"mem": [null, "x", 7, true]}}"""

        assertEquals(listOf(null, null, 7f, null), parseV5History(body).ok().series.getValue("mem").getValue(null))
    }

    @Test
    fun unequalLengthsAreTrimmedToTheShortestKeepingTheNewest() {
        val body = """{"timestamps": [1, 2, 3, 4], "series": {"a": {"x": [10, 20, 30, 40], "y": [30, 40]}, "b": [2, 3, 4]}}"""
        val history = parseV5History(body).ok()

        assertEquals(listOf(3.0, 4.0), history.timestampsEpochSeconds)
        assertEquals(mapOf<String?, List<Float?>>("x" to listOf(30f, 40f), "y" to listOf(30f, 40f)), history.series.getValue("a"))
        assertEquals(listOf(3f, 4f), history.series.getValue("b").getValue(null))

        val fewerTimestamps = parseV5History("""{"timestamps": [4], "series": {"b": [2, 3, 4]}}""").ok()
        assertEquals(MetricHistory(listOf(4.0), mapOf("b" to mapOf(null to listOf(4f)))), fewerTimestamps)
    }

    @Test
    fun anEmptyObjectIsAnEmptyHistory() {
        assertEquals(MetricHistory.Empty, parseV5History("{}").ok())
        assertEquals(MetricHistory.Empty, parseV5History("""{"timestamps": [], "series": {}}""").ok())
    }

    @Test
    fun malformedBodiesAreInvalid() {
        parseV5History("[]").assertInvalid()
        parseV5History("nope").assertInvalid()
        parseV5History("""{"timestamps": {}, "series": {}}""").assertInvalid()
        parseV5History("""{"timestamps": [], "series": []}""").assertInvalid()
        parseV5History("""{"timestamps": ["1"], "series": {}}""").assertInvalid()
        parseV5History("""{"timestamps": [1], "series": {"a": 1}}""").assertInvalid()
        parseV5History("""{"timestamps": [1], "series": {"a": {"x": 1}}}""").assertInvalid()
    }

    @Test
    fun combiningKeepsTheTimestampsEveryPartHas() {
        // The server recorded one more point (4) between the two requests, and the window moved past 1.
        val total = MetricHistory(listOf(1.0, 2.0, 3.0), mapOf("total" to mapOf(null to listOf(10f, 20f, 30f))))
        val user = MetricHistory(listOf(2.0, 3.0, 4.0), mapOf("user" to mapOf(null to listOf(2f, 3f, 4f))))

        assertEquals(
            MetricHistory(
                listOf(2.0, 3.0),
                mapOf("total" to mapOf(null to listOf(20f, 30f)), "user" to mapOf(null to listOf(2f, 3f))),
            ),
            combineHistories(listOf(total, user)),
        )
        assertEquals(total, combineHistories(listOf(total)))
        assertEquals(MetricHistory.Empty, combineHistories(emptyList()))
    }
}
