package io.buszi.nascope.domain.telemetry.impl

import com.github.michaelbull.result.fold
import io.buszi.nascope.domain.foreground.AppForegroundState
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.settings.ObserveRefreshIntervalUseCase
import io.buszi.nascope.domain.telemetry.MaxServerHistoryPoints
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Data
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Metric
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.TelemetryPlugin
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.domain.telemetry.slowPeriod
import io.buszi.nascope.domain.telemetry.sumPerSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Factory

/**
 * Follows the metric's own plugin loop (collecting it also keeps the loop, and with it the source to ask, running):
 * while the plugin is loading, so is the history; once it has a value, the history is fetched from the same source
 * and refreshed every slow period, paused while the app is in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Factory
internal class ObserveServerHistoryUseCaseImpl(
    private val poller: TelemetryPoller,
    private val appForegroundState: AppForegroundState,
    private val observeRefreshInterval: ObserveRefreshIntervalUseCase,
) : ObserveServerHistoryUseCase {

    override fun invoke(metric: Metric): Flow<TelemetryState<Data>> {
        val loaded = metric.polled().map { it !is Polled.Loading }.distinctUntilChanged()
        return combine(loaded, appForegroundState.isForeground) { isLoaded, isForeground -> isLoaded to isForeground }
            .distinctUntilChanged()
            .flatMapLatest { (isLoaded, isForeground) ->
                when {
                    !isLoaded -> flowOf(TelemetryState.Loading)
                    !isForeground -> emptyFlow() // keeps the last history on screen, fetches nothing
                    else -> refreshing(metric)
                }
            }
    }

    private fun refreshing(metric: Metric): Flow<TelemetryState<Data>> = flow {
        var last: Data? = null
        while (true) {
            val state = poller.fetchServerHistory(metric.plugin, metric.fields, MaxServerHistoryPoints).fold(
                success = { history ->
                    TelemetryState.Ready(metric.shape(history).also { last = it }, isStale = false)
                },
                failure = { failure ->
                    val previous = last
                    if (previous != null && failure != TelemetryFailure.PluginUnavailable) {
                        TelemetryState.Ready(previous, isStale = true)
                    } else {
                        TelemetryState.Failed(failure)
                    }
                },
            )
            emit(state)
            delay(observeRefreshInterval().first().slowPeriod)
        }
    }

    private fun Metric.polled(): Flow<Polled<*>> = when (this) {
        Metric.CpuTotal -> poller.cpu
        Metric.NetworkRates -> poller.networkInterfaces
        Metric.DiskRates -> poller.diskIo
    }

    private val Metric.plugin: TelemetryPlugin
        get() = when (this) {
            Metric.CpuTotal -> TelemetryPlugin.Cpu
            Metric.NetworkRates -> TelemetryPlugin.Network
            Metric.DiskRates -> TelemetryPlugin.DiskIo
        }

    private val Metric.fields: List<String>
        get() = when (this) {
            Metric.CpuTotal -> listOf(CpuTotalField)
            Metric.NetworkRates -> listOf(ReceivedField, SentField)
            Metric.DiskRates -> listOf(ReadField, WriteField)
        }

    /** Disk rates are summed per point over the disks with a value: the same rule as the live total. */
    private fun Metric.shape(history: MetricHistory): Data {
        fun series(field: String) = history.series[field].orEmpty()
        return when (this) {
            Metric.CpuTotal -> Data(history.timestampsEpochSeconds, series(CpuTotalField))
            Metric.NetworkRates -> Data(history.timestampsEpochSeconds, series(ReceivedField), series(SentField))
            Metric.DiskRates -> Data(
                history.timestampsEpochSeconds,
                mapOf(null to series(ReadField).sumPerSlot()),
                mapOf(null to series(WriteField).sumPerSlot()),
            )
        }
    }

    private companion object {
        const val CpuTotalField = "total"
        const val ReceivedField = "bytes_recv"
        const val SentField = "bytes_sent"
        const val ReadField = "read_bytes"
        const val WriteField = "write_bytes"
    }
}
