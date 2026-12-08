package io.buszi.nascope.domain.telemetry

import com.github.michaelbull.result.Result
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
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Instant

/** One shared polling loop per Glances plugin. A loop exists only while something collects its flow. */
internal interface TelemetryPoller {
    /** The names of the plugins the server runs (`pluginslist`). */
    val plugins: Flow<Polled<Set<String>>>
    val system: Flow<Polled<SystemInfo>>
    val uptime: Flow<Polled<Duration>>
    val load: Flow<Polled<LoadAverage>>
    val cpu: Flow<Polled<CpuUsage>>
    val cpuCores: Flow<Polled<List<CpuCoreUsage>>>
    val cpuInfo: Flow<Polled<CpuInfo>>
    val memory: Flow<Polled<MemoryUsage>>
    val swap: Flow<Polled<SwapUsage>>
    val fileSystems: Flow<Polled<List<FileSystemUsage>>>
    val diskIo: Flow<Polled<List<DiskIoRate>>>
    val networkInterfaces: Flow<Polled<List<NetworkInterfaceUsage>>>
    val sensors: Flow<Polled<List<SensorReading>>>
    val containers: Flow<Polled<List<ContainerUsage>>>
    val gpus: Flow<Polled<List<GpuUsage>>>
    val alerts: Flow<Polled<List<GlancesAlert>>>
    val serverTime: Flow<Polled<Instant>>
    val processCount: Flow<Polled<ProcessCount>>
    val processes: Flow<Polled<List<ProcessUsage>>>
    val programs: Flow<Polled<List<ProgramUsage>>>

    /**
     * The server's own history of [plugin] for [fields] (Glances 5), resampled onto the refresh interval: [slots]
     * values per series, oldest first, `null` for a slot without a point. Fetched once, on demand, from the source the
     * plugin's loop polls, so it never comes from another server; `PluginUnavailable` while that loop does not run.
     */
    suspend fun fetchHistory(
        plugin: TelemetryPlugin,
        fields: List<String>,
        slots: Int,
    ): Result<SlotHistory, TelemetryFailure>

    /**
     * The newest [points] of the server's own history of [plugin] for [fields] (Glances 5), as the server keeps it.
     * Same source rule as [fetchHistory].
     */
    suspend fun fetchServerHistory(
        plugin: TelemetryPlugin,
        fields: List<String>,
        points: Int,
    ): Result<MetricHistory, TelemetryFailure>

    /** Makes every running loop poll now instead of waiting for its period. */
    fun refresh()
}
