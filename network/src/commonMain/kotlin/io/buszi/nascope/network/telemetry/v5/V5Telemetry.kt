package io.buszi.nascope.network.telemetry.v5

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.map
import io.buszi.nascope.domain.model.telemetry.AlertState
import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.model.telemetry.DiskIoRate
import io.buszi.nascope.domain.model.telemetry.GlancesAlert
import io.buszi.nascope.domain.model.telemetry.NetworkInterfaceUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.telemetry.containerHealthOf
import io.buszi.nascope.network.telemetry.containerStatusOf
import io.buszi.nascope.network.telemetry.firstImageOrNull
import io.buszi.nascope.network.telemetry.parseList
import io.buszi.nascope.network.telemetry.parsePlugins
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/**
 * Glances 5 (`/api/5`). Lists arrive wrapped in `{"data": [...]}` (unwrapped by `parseList`); the plugins whose
 * items kept their Glances 4 fields (processes, programs, ...) reuse the shared or v4 parsers.
 *
 * Verified against Glances 5.0.0 on real hardware: in `diskio` and `network`, the plain fields (`read_bytes`,
 * `bytes_recv`, ...) are per-second rates, and `*_cumul` are the totals since boot.
 */
@Serializable
internal data class V5DiskIoDto(
    @SerialName("disk_name") val diskName: String? = null,
    @SerialName("read_bytes") val readRate: Double? = null,
    @SerialName("write_bytes") val writeRate: Double? = null,
    @SerialName("read_count") val readIops: Double? = null,
    @SerialName("write_count") val writeIops: Double? = null,
    @SerialName("read_latency") val readLatency: Double? = null,
    @SerialName("write_latency") val writeLatency: Double? = null,
)

@Serializable
internal data class V5NetworkDto(
    @SerialName("interface_name") val name: String? = null,
    val alias: String? = null,
    @SerialName("is_up") val isUp: Boolean? = null,
    @SerialName("bytes_recv") val rxRate: Double? = null,
    @SerialName("bytes_sent") val txRate: Double? = null,
    @SerialName("bytes_recv_cumul") val rxTotal: Long? = null,
    @SerialName("bytes_sent_cumul") val txTotal: Long? = null,
    /** The link speed in **bytes** per second; Glances 4's `speed` was in bits. */
    @SerialName("bytes_speed_rate_per_sec") val speedBytesPerSec: Double? = null,
)

/** Glances 4's container fields, with the formatted `uptime` replaced by `started_at`. */
@Serializable
internal data class V5ContainerDto(
    val id: String? = null,
    val name: String? = null,
    val status: String? = null,
    val image: List<String>? = null,
    val engine: String? = null,
    @SerialName("cpu_percent") val cpuPercent: Double? = null,
    @SerialName("memory_usage") val memoryUsage: Long? = null,
    @SerialName("memory_limit") val memoryLimit: Long? = null,
    /** Epoch seconds on the server's clock; read as a number of any kind, so a fraction never drops the item. */
    @SerialName("started_at") val startedAt: Double? = null,
)

internal fun parseV5DiskIo(body: String): Result<List<DiskIoRate>, TelemetryFailure> =
    parseList(body, V5DiskIoDto.serializer()) { d ->
        DiskIoRate(
            diskName = d.diskName ?: return@parseList null,
            readBytesPerSec = d.readRate?.toLong() ?: 0,
            writeBytesPerSec = d.writeRate?.toLong() ?: 0,
            readIops = d.readIops?.toLong(),
            writeIops = d.writeIops?.toLong(),
            readLatencyMs = d.readLatency?.toLong(),
            writeLatencyMs = d.writeLatency?.toLong(),
        )
    }

/** Without the levels; see `parseV5Network`. */
internal fun parseV5NetworkItems(body: String): Result<List<NetworkInterfaceUsage>, TelemetryFailure> =
    parseList(body, V5NetworkDto.serializer()) { d ->
        NetworkInterfaceUsage(
            name = d.name ?: return@parseList null,
            alias = d.alias,
            isUp = d.isUp,
            speedBitsPerSec = d.speedBytesPerSec?.toLong()?.takeIf { it > 0 }?.times(BITS_PER_BYTE),
            rxBytesPerSec = d.rxRate?.toLong() ?: 0,
            txBytesPerSec = d.txRate?.toLong() ?: 0,
            totalRxBytes = d.rxTotal ?: 0,
            totalTxBytes = d.txTotal ?: 0,
        )
    }

private const val BITS_PER_BYTE = 8

/** A `started_at` at or before the epoch is Docker's "never started" (`0001-01-01`), not a start time. */
internal fun parseV5Containers(body: String): Result<List<ContainerUsage>, TelemetryFailure> =
    parseList(body, V5ContainerDto.serializer()) { d ->
        ContainerUsage(
            id = d.id ?: return@parseList null,
            name = d.name ?: return@parseList null,
            image = d.image.firstImageOrNull(),
            engine = d.engine,
            status = containerStatusOf(d.status),
            health = containerHealthOf(d.status),
            cpuPercent = d.cpuPercent?.toFloat(),
            memoryUsageBytes = d.memoryUsage,
            memoryLimitBytes = d.memoryLimit,
            uptimeText = null,
            startedAtEpochSeconds = d.startedAt?.toLong()?.takeIf { it > 0 },
        )
    }

/** Glances 5 serves the alert log as a built-in route that `pluginslist` no longer names; it is always there. */
internal fun parseV5Plugins(body: String): Result<Set<String>, TelemetryFailure> =
    parsePlugins(body).map { it + ALERT_PLUGIN }

private const val ALERT_PLUGIN = "alert"

@Serializable
internal data class V5AlertEventDto(
    /** ISO time with an offset, e.g. `2026-12-06T02:00:39.902023+00:00`. */
    val ts: String? = null,
    val plugin: String? = null,
    /** The item of a list plugin (a sensor label, a mount point); `null` for a single-value plugin. */
    val key: String? = null,
    val field: String? = null,
    /** `ok`, `careful`, `warning` or `critical`. */
    val level: String? = null,
    val top: List<JsonElement>? = null,
)

/**
 * Glances 5 logs level **changes** per metric (`plugin` + `key` + `field`) instead of Glances 4's one entry per
 * alert. Consecutive non-`ok` events of a metric make one alert: it begins at the first, takes the worst level and
 * that event's top processes, and ends at the next `ok`; without one it is still active. A leading `ok` (the log
 * lost its start) is ignored. Glances 5 gives no message and no min / avg / max, so those stay `null`.
 */
internal fun parseV5Alerts(body: String): Result<List<GlancesAlert>, TelemetryFailure> {
    val events = parseList(body, V5AlertEventDto.serializer()) { it.toEvent() }.getOrElse { return Err(it) }
    val open = mutableMapOf<AlertMetric, OpenAlert>()
    val alerts = mutableListOf<GlancesAlert>()
    for (event in events.sortedBy { it.epochSeconds }) {
        val current = open[event.metric]
        when {
            event.state == null -> open.remove(event.metric)?.let { alerts += it.toAlert(event.epochSeconds) }
            current == null -> open[event.metric] = OpenAlert(event.metric, event.epochSeconds, event.state, event.top)
            event.state.rank >= current.state.rank -> open[event.metric] = current.copy(
                state = event.state,
                top = event.top.ifEmpty { current.top },
            )
        }
    }
    open.values.mapTo(alerts) { it.toAlert(endEpochSeconds = null) }
    return Ok(alerts)
}

private data class AlertMetric(val plugin: String, val key: String?, val field: String)

/** [state] is `null` for `ok`: the metric is back to normal. */
private data class AlertEvent(
    val metric: AlertMetric,
    val epochSeconds: Long,
    val state: AlertState?,
    val top: List<String>,
)

private data class OpenAlert(
    val metric: AlertMetric,
    val beginEpochSeconds: Long,
    val state: AlertState,
    val top: List<String>,
) {
    fun toAlert(endEpochSeconds: Long?) = GlancesAlert(
        type = metric.alertType(),
        state = state,
        beginEpochSeconds = beginEpochSeconds,
        endEpochSeconds = endEpochSeconds,
        min = null,
        max = null,
        avg = null,
        message = null,
        topProcesses = top,
    )
}

private fun V5AlertEventDto.toEvent(): AlertEvent? {
    val epochSeconds = try {
        Instant.parse(ts ?: return null).epochSeconds
    } catch (_: Exception) {
        return null
    }
    return AlertEvent(
        metric = AlertMetric(
            plugin = plugin?.takeIf { it.isNotBlank() } ?: return null,
            key = key?.takeIf { it.isNotBlank() },
            field = field?.takeIf { it.isNotBlank() } ?: return null,
        ),
        epochSeconds = epochSeconds,
        state = when (level?.lowercase() ?: return null) {
            "ok" -> null
            "careful" -> AlertState.Careful
            "warning" -> AlertState.Warning
            "critical" -> AlertState.Critical
            else -> AlertState.Unknown
        },
        top = top.orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
    )
}

private val AlertState.rank: Int
    get() = when (this) {
        AlertState.Unknown -> 0
        AlertState.Careful -> 1
        AlertState.Warning -> 2
        AlertState.Critical -> 3
    }

/**
 * The metrics Glances 4 also alerted on keep its type names, so they read the same; any other metric is named
 * after its plugin and item (or field), e.g. `SENSORS Package id 0`. Every metric gets its own type.
 */
private fun AlertMetric.alertType(): String = when ("$plugin.$field") {
    "cpu.total" -> "CPU"
    "cpu.user" -> "CPU_USER"
    "cpu.system" -> "CPU_SYSTEM"
    "cpu.iowait" -> "CPU_IOWAIT"
    "cpu.steal" -> "CPU_STEAL"
    "mem.percent" -> "MEM"
    "memswap.percent" -> "MEMSWAP"
    "load.min1" -> "LOAD 1M"
    "load.min5" -> "LOAD 5M"
    "load.min15" -> "LOAD 15M"
    else -> "${plugin.uppercase()} ${key ?: field.uppercase()}"
}
