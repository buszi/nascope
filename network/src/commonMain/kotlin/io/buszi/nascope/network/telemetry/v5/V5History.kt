package io.buszi.nascope.network.telemetry.v5

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.getOrElse
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.telemetry.invalid
import io.buszi.nascope.network.telemetry.parseRoot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * `/api/5/<plugin>/history`: `{"timestamps": [...], "series": {...}}`. A series is `field -> [values]` for a
 * single-value plugin and `field -> item -> [values]` for a list plugin. A plugin without history (`sensors`) answers
 * an empty object or empty lists: an empty history.
 *
 * Lists of unequal length are trimmed to the shortest, keeping the newest points: the server appends, so the ends
 * line up. A value that is not a number is `null`; a timestamp that is not a number makes the body invalid.
 */
internal fun parseV5History(body: String): Result<MetricHistory, TelemetryFailure> {
    val root = parseRoot(body).getOrElse { return Err(it) }
    if (root !is JsonObject) return invalid("Expected a JSON object")

    val timestampsJson = root["timestamps"] ?: JsonArray(emptyList())
    val seriesJson = root["series"] ?: JsonObject(emptyMap())
    if (timestampsJson !is JsonArray) return invalid("Expected timestamps to be an array")
    if (seriesJson !is JsonObject) return invalid("Expected series to be an object")

    val timestamps = timestampsJson.map {
        (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: return invalid("Timestamp is not a number")
    }
    val series = seriesJson.mapValues { (field, element) ->
        when (element) {
            is JsonArray -> mapOf(null to element.toValues())
            is JsonObject -> element.mapValues { (_, values) ->
                (values as? JsonArray)?.toValues() ?: return invalid("Series '$field' has an item that is not a list")
            }
            else -> return invalid("Series '$field' is neither a list nor an object")
        }
    }

    val size = (series.values.flatMap { items -> items.values.map { it.size } } + timestamps.size).min()
    return Ok(
        MetricHistory(
            timestampsEpochSeconds = timestamps.takeLast(size),
            series = series.mapValues { (_, items) -> items.mapValues { (_, values) -> values.takeLast(size) } },
        ),
    )
}

private fun JsonArray.toValues(): List<Float?> = map { element: JsonElement ->
    if (element is JsonNull) null else (element as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull
}

/**
 * Joins the histories of one plugin fetched field by field. The server records one point per refresh for every
 * field, but it may record one more between two requests, so only the timestamps all parts have are kept.
 */
internal fun combineHistories(parts: List<MetricHistory>): MetricHistory {
    if (parts.size <= 1) return parts.singleOrNull() ?: MetricHistory.Empty
    val common = parts.map { it.timestampsEpochSeconds.toSet() }.reduce { acc, set -> acc intersect set }
    val timestamps = parts.first().timestampsEpochSeconds.filter { it in common }
    val series = buildMap {
        for (part in parts) {
            val kept = part.timestampsEpochSeconds.indices.filter { part.timestampsEpochSeconds[it] in common }
            for ((field, items) in part.series) {
                put(field, items.mapValues { (_, values) -> kept.map { values[it] } })
            }
        }
    }
    return MetricHistory(timestamps, series)
}
