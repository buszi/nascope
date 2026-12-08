package io.buszi.nascope.network.telemetry.v5

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.get
import com.github.michaelbull.result.map
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.FileSystemUsage
import io.buszi.nascope.domain.model.telemetry.GpuUsage
import io.buszi.nascope.domain.model.telemetry.LoadAverage
import io.buszi.nascope.domain.model.telemetry.MemoryUsage
import io.buszi.nascope.domain.model.telemetry.NetworkInterfaceUsage
import io.buszi.nascope.domain.model.telemetry.SensorReading
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.model.telemetry.SwapUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.telemetry.parseCpu
import io.buszi.nascope.network.telemetry.parseFileSystems
import io.buszi.nascope.network.telemetry.parseGpus
import io.buszi.nascope.network.telemetry.parseLoad
import io.buszi.nascope.network.telemetry.parseMemory
import io.buszi.nascope.network.telemetry.parseRoot
import io.buszi.nascope.network.telemetry.parseSensors
import io.buszi.nascope.network.telemetry.parseSwap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Glances 5's verdicts in a plugin's `_levels`: `{"percent": {"level": "careful", "prominent": true}}` for a
 * single-value plugin, keyed by item first for a list plugin (`{"/": {"percent": {...}}}`). A missing or malformed
 * `_levels`, field or item, and a level this app does not know, read as `null`: the UI then uses its own thresholds.
 */
internal class V5Levels(private val levels: JsonObject?) {

    /** The level of [field] in a single-value plugin. */
    fun of(field: String): ServerLevel? = levels.levelOf(field)

    /** The level of [field] of [item] in a list plugin. */
    fun of(item: String, field: String): ServerLevel? = (levels?.get(item) as? JsonObject).levelOf(field)

    /** The worst level of any field of [item] in a list plugin. */
    fun worstOf(item: String): ServerLevel? {
        val fields = levels?.get(item) as? JsonObject ?: return null
        return fields.keys.mapNotNull { fields.levelOf(it) }.maxOrNull()
    }

    private fun JsonObject?.levelOf(field: String): ServerLevel? {
        val name = ((this?.get(field) as? JsonObject)?.get(LEVEL_KEY) as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
        return ServerLevel.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    companion object {
        private const val LEVELS_KEY = "_levels"
        private const val LEVEL_KEY = "level"

        /** Never fails: a body without readable levels has none. */
        fun parse(body: String): V5Levels =
            V5Levels((parseRoot(body).get() as? JsonObject)?.get(LEVELS_KEY) as? JsonObject)
    }
}

/** Parses [body] with the shared parser, then attaches the server's levels. */
private fun <T> withLevels(
    body: String,
    parse: (String) -> Result<T, TelemetryFailure>,
    attach: V5Levels.(T) -> T,
): Result<T, TelemetryFailure> = parse(body).map { V5Levels.parse(body).attach(it) }

internal fun parseV5Cpu(body: String): Result<CpuUsage, TelemetryFailure> =
    withLevels(body, ::parseCpu) { it.copy(totalLevel = of("total")) }

internal fun parseV5Memory(body: String): Result<MemoryUsage, TelemetryFailure> =
    withLevels(body, ::parseMemory) { it.copy(level = of("percent")) }

internal fun parseV5Swap(body: String): Result<SwapUsage, TelemetryFailure> =
    withLevels(body, ::parseSwap) { it.copy(level = of("percent")) }

internal fun parseV5Load(body: String): Result<LoadAverage, TelemetryFailure> =
    withLevels(body, ::parseLoad) { it.copy(min5Level = of("min5"), min15Level = of("min15")) }

internal fun parseV5FileSystems(body: String): Result<List<FileSystemUsage>, TelemetryFailure> =
    withLevels(body, ::parseFileSystems) { mounts -> mounts.map { it.copy(level = of(it.mountPoint, "percent")) } }

/** The worst of the interface's levels: Glances judges the rates against the link speed, and the errors. */
internal fun parseV5Network(body: String): Result<List<NetworkInterfaceUsage>, TelemetryFailure> =
    withLevels(body, ::parseV5NetworkItems) { interfaces -> interfaces.map { it.copy(level = worstOf(it.name)) } }

internal fun parseV5Sensors(body: String): Result<List<SensorReading>, TelemetryFailure> =
    withLevels(body, ::parseSensors) { sensors -> sensors.map { it.copy(level = of(it.label, "value")) } }

internal fun parseV5Gpus(body: String): Result<List<GpuUsage>, TelemetryFailure> =
    withLevels(body, ::parseGpus) { gpus ->
        gpus.map {
            it.copy(
                utilizationLevel = of(it.id, "proc"),
                memoryLevel = of(it.id, "mem"),
                temperatureLevel = of(it.id, "temperature"),
            )
        }
    }
