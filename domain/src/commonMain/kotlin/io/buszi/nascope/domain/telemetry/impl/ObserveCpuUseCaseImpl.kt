package io.buszi.nascope.domain.telemetry.impl

import com.github.michaelbull.result.get
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.MetricRingBuffer
import io.buszi.nascope.domain.telemetry.ObserveCpuUseCase
import io.buszi.nascope.domain.telemetry.ObserveCpuUseCase.Data
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.SensorClassifier
import io.buszi.nascope.domain.telemetry.TelemetryPlugin
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.domain.telemetry.mapValue
import io.buszi.nascope.domain.telemetry.shareWhileObserved
import io.buszi.nascope.domain.telemetry.toTelemetryState
import io.buszi.nascope.domain.telemetry.trailingRun
import io.buszi.nascope.domain.telemetry.withHistory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.Single

/** A `@Single` so that a brick and its details screen share one flow, and with it one history. */
@Single
internal class ObserveCpuUseCaseImpl(
    poller: TelemetryPoller,
    applicationScope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : ObserveCpuUseCase {

    private val state: Flow<TelemetryState<Data>> = poller.cpu
        .withHistory(
            newState = { MetricRingBuffer() },
            record = ::record,
            render = { buffer, polled -> polled.mapValue { it to buffer.snapshot() } },
            prefill = { serverHistory(poller) },
        )
        .toTelemetryState(poller.cpuCores, poller.cpuInfo, poller.sensors) { (usage, history), cores, info, sensors ->
            Data(
                usage = usage,
                cores = cores.orEmpty(),
                info = info,
                temperature = sensors?.let(SensorClassifier::cpuTemperature),
                usageHistory = history,
                usageDelta = usageDelta(usage, history),
            )
        }
        .shareWhileObserved(applicationScope, dispatcher)

    override fun invoke(): Flow<TelemetryState<Data>> = state

    private fun record(buffer: MetricRingBuffer, polled: Polled<CpuUsage>) {
        when (polled) {
            Polled.Loading -> buffer.clear()
            is Polled.Value -> if (!polled.isStale) buffer.add(polled.value.totalPercent)
            is Polled.Failed -> Unit
        }
    }

    /** The server's `cpu.total`, the same figure as the live samples. */
    private suspend fun serverHistory(poller: TelemetryPoller): (MetricRingBuffer.() -> Unit)? {
        val history = poller.fetchHistory(TelemetryPlugin.Cpu, listOf(TotalField), MetricRingBuffer.DefaultCapacity)
            .get() ?: return null
        val total = history[TotalField]?.get(null)?.trailingRun()?.takeIf { it.isNotEmpty() } ?: return null
        return { prefill(total) }
    }

    private fun usageDelta(usage: CpuUsage, history: List<Float>): Float? =
        if (history.size < MinSamplesForDelta) null else usage.totalPercent - history.average().toFloat()

    private companion object {
        const val MinSamplesForDelta = 10
        const val TotalField = "total"
    }
}
