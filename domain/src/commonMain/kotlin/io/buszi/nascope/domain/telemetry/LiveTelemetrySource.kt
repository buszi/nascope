package io.buszi.nascope.domain.telemetry

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.mapError
import io.buszi.nascope.domain.connection.RefusedCredentials
import io.buszi.nascope.domain.connection.toServerConnection
import io.buszi.nascope.domain.model.connection.ServerConnection
import io.buszi.nascope.domain.model.connection.ServerProfile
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
import io.buszi.nascope.network.GlancesTelemetryClient
import io.buszi.nascope.storage.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Telemetry of one connected profile. The [ServerConnection] is rebuilt on every call, so a changed
 * password is picked up without restarting anything. A missing password fails the call without a request.
 */
internal class LiveTelemetrySource(
    private val profile: ServerProfile,
    private val client: GlancesTelemetryClient,
    private val secretStore: SecretStore,
    private val dispatcher: CoroutineDispatcher,
    /** `null` keeps no record (tests of the source alone). */
    private val refusedCredentials: RefusedCredentials? = null,
) : TelemetrySource {

    /** Credentials the server refused are not sent again for a while: see [RefusedCredentials]. */
    private suspend fun <T> call(
        block: suspend GlancesTelemetryClient.(ServerConnection) -> Result<T, TelemetryFailure>,
    ): Result<T, TelemetryFailure> = withContext(dispatcher) {
        profile.toServerConnection(secretStore)
            .mapError { TelemetryFailure.Connection(it) }
            .andThen { connection ->
                refusedCredentials?.refusal(profile.id, connection.credentials)?.let {
                    return@andThen Err(TelemetryFailure.Connection(it))
                }
                client.block(connection).also { result ->
                    // Any answer but a connection failure got past the login (a missing plugin included).
                    val failure = (result.getError() as? TelemetryFailure.Connection)?.failure
                    refusedCredentials?.record(profile.id, connection.credentials, failure)
                }
            }
    }

    override suspend fun fetchPlugins(): Result<Set<String>, TelemetryFailure> = call { fetchPlugins(it) }
    override suspend fun fetchSystem(): Result<SystemInfo, TelemetryFailure> = call { fetchSystem(it) }
    override suspend fun fetchUptime(): Result<Duration, TelemetryFailure> = call { fetchUptime(it) }
    override suspend fun fetchLoad(): Result<LoadAverage, TelemetryFailure> = call { fetchLoad(it) }
    override suspend fun fetchCpu(): Result<CpuUsage, TelemetryFailure> = call { fetchCpu(it) }
    override suspend fun fetchCpuCores(): Result<List<CpuCoreUsage>, TelemetryFailure> = call { fetchCpuCores(it) }
    override suspend fun fetchCpuInfo(): Result<CpuInfo, TelemetryFailure> = call { fetchCpuInfo(it) }
    override suspend fun fetchMemory(): Result<MemoryUsage, TelemetryFailure> = call { fetchMemory(it) }
    override suspend fun fetchSwap(): Result<SwapUsage, TelemetryFailure> = call { fetchSwap(it) }
    override suspend fun fetchFileSystems(): Result<List<FileSystemUsage>, TelemetryFailure> =
        call { fetchFileSystems(it) }
    override suspend fun fetchDiskIo(): Result<List<DiskIoRate>, TelemetryFailure> = call { fetchDiskIo(it) }
    override suspend fun fetchNetworkInterfaces(): Result<List<NetworkInterfaceUsage>, TelemetryFailure> =
        call { fetchNetworkInterfaces(it) }
    override suspend fun fetchSensors(): Result<List<SensorReading>, TelemetryFailure> = call { fetchSensors(it) }
    override suspend fun fetchContainers(): Result<List<ContainerUsage>, TelemetryFailure> =
        call { fetchContainers(it) }
    override suspend fun fetchGpus(): Result<List<GpuUsage>, TelemetryFailure> = call { fetchGpus(it) }
    override suspend fun fetchAlerts(): Result<List<GlancesAlert>, TelemetryFailure> = call { fetchAlerts(it) }
    override suspend fun fetchServerTime(): Result<Instant, TelemetryFailure> = call { fetchServerTime(it) }
    override suspend fun fetchProcessCount(): Result<ProcessCount, TelemetryFailure> = call { fetchProcessCount(it) }
    override suspend fun fetchProcesses(): Result<List<ProcessUsage>, TelemetryFailure> = call { fetchProcesses(it) }
    override suspend fun fetchPrograms(): Result<List<ProgramUsage>, TelemetryFailure> = call { fetchPrograms(it) }
    override suspend fun fetchHistory(
        plugin: String,
        fields: List<String>,
        item: String?,
        points: Int,
    ): Result<MetricHistory, TelemetryFailure> = call { fetchHistory(it, plugin, fields, item, points) }
}
