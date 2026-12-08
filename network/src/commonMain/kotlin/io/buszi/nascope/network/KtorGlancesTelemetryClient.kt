package io.buszi.nascope.network

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.getOrElse
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerConnection
import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.model.telemetry.CpuCoreUsage
import io.buszi.nascope.domain.model.telemetry.CpuInfo
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.DiskIoRate
import io.buszi.nascope.domain.model.telemetry.FileSystemUsage
import io.buszi.nascope.domain.model.telemetry.GlancesAlert
import io.buszi.nascope.domain.model.telemetry.GpuUsage
import io.buszi.nascope.domain.model.telemetry.LoadAverage
import io.buszi.nascope.domain.model.telemetry.MemoryUsage
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.NetworkInterfaceUsage
import io.buszi.nascope.domain.model.telemetry.ProcessCount
import io.buszi.nascope.domain.model.telemetry.ProcessUsage
import io.buszi.nascope.domain.model.telemetry.ProgramUsage
import io.buszi.nascope.domain.model.telemetry.SensorReading
import io.buszi.nascope.domain.model.telemetry.SwapUsage
import io.buszi.nascope.domain.model.telemetry.SystemInfo
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.telemetry.parseAlerts
import io.buszi.nascope.network.telemetry.parseCpu
import io.buszi.nascope.network.telemetry.parseCpuCores
import io.buszi.nascope.network.telemetry.parseCpuInfo
import io.buszi.nascope.network.telemetry.parseFileSystems
import io.buszi.nascope.network.telemetry.parseGpus
import io.buszi.nascope.network.telemetry.parseLoad
import io.buszi.nascope.network.telemetry.parseMemory
import io.buszi.nascope.network.telemetry.parsePlugins
import io.buszi.nascope.network.telemetry.parseProcessCount
import io.buszi.nascope.network.telemetry.parseSensors
import io.buszi.nascope.network.telemetry.parseServerTime
import io.buszi.nascope.network.telemetry.parseSwap
import io.buszi.nascope.network.telemetry.parseSystem
import io.buszi.nascope.network.telemetry.parseUptime
import io.buszi.nascope.network.telemetry.v3.parseV3Containers
import io.buszi.nascope.network.telemetry.v3.parseV3DiskIo
import io.buszi.nascope.network.telemetry.v3.parseV3Network
import io.buszi.nascope.network.telemetry.v3.parseV3Processes
import io.buszi.nascope.network.telemetry.v4.parsePrograms
import io.buszi.nascope.network.telemetry.v4.parseV4Containers
import io.buszi.nascope.network.telemetry.v4.parseV4DiskIo
import io.buszi.nascope.network.telemetry.v4.parseV4Network
import io.buszi.nascope.network.telemetry.v4.parseV4Processes
import io.buszi.nascope.network.telemetry.v5.combineHistories
import io.buszi.nascope.network.telemetry.v5.parseV5Alerts
import io.buszi.nascope.network.telemetry.v5.parseV5Containers
import io.buszi.nascope.network.telemetry.v5.parseV5Cpu
import io.buszi.nascope.network.telemetry.v5.parseV5DiskIo
import io.buszi.nascope.network.telemetry.v5.parseV5FileSystems
import io.buszi.nascope.network.telemetry.v5.parseV5Gpus
import io.buszi.nascope.network.telemetry.v5.parseV5History
import io.buszi.nascope.network.telemetry.v5.parseV5Load
import io.buszi.nascope.network.telemetry.v5.parseV5Memory
import io.buszi.nascope.network.telemetry.v5.parseV5Network
import io.buszi.nascope.network.telemetry.v5.parseV5Plugins
import io.buszi.nascope.network.telemetry.v5.parseV5Sensors
import io.buszi.nascope.network.telemetry.v5.parseV5Swap
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.koin.core.annotation.Single
import kotlin.time.Duration
import kotlin.time.Instant

@Single
internal class KtorGlancesTelemetryClient(
    private val clients: GlancesHttpClients,
) : GlancesTelemetryClient {

    override suspend fun fetchPlugins(server: ServerConnection): Result<Set<String>, TelemetryFailure> =
        get(server, "pluginslist", versioned(server, ::parsePlugins, ::parsePlugins, ::parseV5Plugins))

    override suspend fun fetchSystem(server: ServerConnection): Result<SystemInfo, TelemetryFailure> =
        get(server, "system", ::parseSystem)

    override suspend fun fetchUptime(server: ServerConnection): Result<Duration, TelemetryFailure> =
        get(server, "uptime", ::parseUptime)

    override suspend fun fetchLoad(server: ServerConnection): Result<LoadAverage, TelemetryFailure> =
        get(server, "load", versioned(server, ::parseLoad, ::parseLoad, ::parseV5Load))

    override suspend fun fetchCpu(server: ServerConnection): Result<CpuUsage, TelemetryFailure> =
        get(server, "cpu", versioned(server, ::parseCpu, ::parseCpu, ::parseV5Cpu))

    override suspend fun fetchCpuCores(server: ServerConnection): Result<List<CpuCoreUsage>, TelemetryFailure> =
        get(server, "percpu", ::parseCpuCores)

    override suspend fun fetchCpuInfo(server: ServerConnection): Result<CpuInfo, TelemetryFailure> =
        get(server, "quicklook", ::parseCpuInfo)

    override suspend fun fetchMemory(server: ServerConnection): Result<MemoryUsage, TelemetryFailure> =
        get(server, "mem", versioned(server, ::parseMemory, ::parseMemory, ::parseV5Memory))

    override suspend fun fetchSwap(server: ServerConnection): Result<SwapUsage, TelemetryFailure> =
        get(server, "memswap", versioned(server, ::parseSwap, ::parseSwap, ::parseV5Swap))

    override suspend fun fetchFileSystems(server: ServerConnection): Result<List<FileSystemUsage>, TelemetryFailure> =
        get(server, "fs", versioned(server, ::parseFileSystems, ::parseFileSystems, ::parseV5FileSystems))

    override suspend fun fetchDiskIo(server: ServerConnection): Result<List<DiskIoRate>, TelemetryFailure> =
        get(server, "diskio", versioned(server, ::parseV3DiskIo, ::parseV4DiskIo, ::parseV5DiskIo))

    override suspend fun fetchNetworkInterfaces(
        server: ServerConnection,
    ): Result<List<NetworkInterfaceUsage>, TelemetryFailure> =
        get(server, "network", versioned(server, ::parseV3Network, ::parseV4Network, ::parseV5Network))

    override suspend fun fetchSensors(server: ServerConnection): Result<List<SensorReading>, TelemetryFailure> =
        get(server, "sensors", versioned(server, ::parseSensors, ::parseSensors, ::parseV5Sensors))

    override suspend fun fetchContainers(server: ServerConnection): Result<List<ContainerUsage>, TelemetryFailure> =
        get(server, "containers", versioned(server, ::parseV3Containers, ::parseV4Containers, ::parseV5Containers))

    override suspend fun fetchGpus(server: ServerConnection): Result<List<GpuUsage>, TelemetryFailure> =
        get(server, "gpu", versioned(server, ::parseGpus, ::parseGpus, ::parseV5Gpus))

    override suspend fun fetchAlerts(server: ServerConnection): Result<List<GlancesAlert>, TelemetryFailure> =
        get(server, "alert", versioned(server, ::parseAlerts, ::parseAlerts, ::parseV5Alerts))

    override suspend fun fetchServerTime(server: ServerConnection): Result<Instant, TelemetryFailure> =
        get(server, "now", ::parseServerTime)

    override suspend fun fetchProcessCount(server: ServerConnection): Result<ProcessCount, TelemetryFailure> =
        get(server, "processcount", ::parseProcessCount)

    override suspend fun fetchProcesses(server: ServerConnection): Result<List<ProcessUsage>, TelemetryFailure> =
        get(server, "processlist", versioned(server, ::parseV3Processes, ::parseV4Processes, ::parseV4Processes))

    override suspend fun fetchPrograms(server: ServerConnection): Result<List<ProgramUsage>, TelemetryFailure> =
        get(server, "programlist", ::parsePrograms)

    /** One request per field: `field` does not repeat in one request (the server reads only the last). */
    override suspend fun fetchHistory(
        server: ServerConnection,
        plugin: String,
        fields: List<String>,
        item: String?,
        points: Int,
    ): Result<MetricHistory, TelemetryFailure> {
        require(fields.isNotEmpty()) { "No fields asked for" }
        require(points > 0) { "points must be positive, was $points" }
        if (server.apiVersion != GlancesApiVersion.V5) return Err(TelemetryFailure.PluginUnavailable)
        val parts = fields.map { field ->
            val query = buildString {
                append("nb=").append(points)
                append("&field=").append(field.encodeURLParameter())
                if (item != null) append("&item=").append(item.encodeURLParameter())
            }
            get(server, "${plugin.encodeURLPathPart()}/history?$query", ::parseV5History).getOrElse { return Err(it) }
        }
        return Ok(combineHistories(parts))
    }

    /** Glances 5 kept the Glances 4 item fields of processes, so those pass the v4 parser twice. */
    private fun <T> versioned(
        server: ServerConnection,
        v3: (String) -> Result<T, TelemetryFailure>,
        v4: (String) -> Result<T, TelemetryFailure>,
        v5: (String) -> Result<T, TelemetryFailure>,
    ): (String) -> Result<T, TelemetryFailure> = when (server.apiVersion) {
        GlancesApiVersion.V3 -> v3
        GlancesApiVersion.V4 -> v4
        GlancesApiVersion.V5 -> v5
    }

    private suspend fun <T> get(
        server: ServerConnection,
        plugin: String,
        parse: (String) -> Result<T, TelemetryFailure>,
    ): Result<T, TelemetryFailure> {
        val url = server.address.apiUrl(server.apiVersion, plugin)
        return when (val result = clients.clientFor(server.trustedCertificate).glancesGet(url, server.credentials)) {
            is GlancesHttpResult.Failed -> Err(TelemetryFailure.Connection(result.failure))
            is GlancesHttpResult.Response -> when (result.status) {
                HttpStatusCode.OK -> parse(result.body)
                HttpStatusCode.Unauthorized -> Err(TelemetryFailure.Connection(ConnectionFailure.Unauthorized))
                HttpStatusCode.TooManyRequests -> Err(TelemetryFailure.Connection(ConnectionFailure.TooManyRequests))
                HttpStatusCode.BadRequest -> Err(TelemetryFailure.PluginUnavailable)
                // Glances 5 answers a 404 that names the plugin when only that plugin (or its history of a field or
                // item) is missing. Any other 404: the whole API is missing, a wrong host, port or API version.
                HttpStatusCode.NotFound ->
                    if (isMissingPluginOrHistory(result.body)) Err(TelemetryFailure.PluginUnavailable)
                    else Err(TelemetryFailure.Connection(ConnectionFailure.NotGlances))
                else -> Err(TelemetryFailure.Connection(ConnectionFailure.Unexpected("HTTP ${result.status.value}")))
            }
        }
    }
}

/**
 * Glances 5's answers for a plugin the server does not run (`{"detail": "Plugin 'raid' not found"}`) and for a
 * field or item it keeps no history of (`"'cpu' keeps no history for field 'x'"`, `"'network' has no history for
 * item 'x'"`).
 */
private fun isMissingPluginOrHistory(body: String): Boolean {
    val detail = try {
        (Json.parseToJsonElement(body) as? JsonObject)?.get("detail") as? JsonPrimitive
    } catch (_: Exception) {
        null
    }
    val text = detail?.takeIf { it.isString }?.content ?: return false
    return text.startsWith("Plugin '") || "' keeps no history for " in text || "' has no history for " in text
}
