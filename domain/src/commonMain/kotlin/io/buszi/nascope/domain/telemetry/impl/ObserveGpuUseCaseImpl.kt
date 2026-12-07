package io.buszi.nascope.domain.telemetry.impl

import com.github.michaelbull.result.get
import io.buszi.nascope.domain.model.telemetry.GpuUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.KeyedMetricHistory
import io.buszi.nascope.domain.telemetry.ObserveGpuUseCase
import io.buszi.nascope.domain.telemetry.ObserveGpuUseCase.Data
import io.buszi.nascope.domain.telemetry.ObserveGpuUseCase.Gpu
import io.buszi.nascope.domain.telemetry.MetricRingBuffer
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.TelemetryPlugin
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.domain.telemetry.mapValue
import io.buszi.nascope.domain.telemetry.prefillInto
import io.buszi.nascope.domain.telemetry.shareWhileObserved
import io.buszi.nascope.domain.telemetry.toTelemetryState
import io.buszi.nascope.domain.telemetry.withHistory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.Single

/** A `@Single` so that the brick and any future details screen share one flow, and with it one history. */
@Single
internal class ObserveGpuUseCaseImpl(
    poller: TelemetryPoller,
    applicationScope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : ObserveGpuUseCase {

    private val state: Flow<TelemetryState<Data>> = poller.gpus
        .withHistory(
            newState = { KeyedMetricHistory<String>() },
            record = ::record,
            render = ::render,
            prefill = { serverHistory(poller) },
        )
        .toTelemetryState(::Data)
        .shareWhileObserved(applicationScope, dispatcher)

    override fun invoke(): Flow<TelemetryState<Data>> = state

    private fun record(history: KeyedMetricHistory<String>, polled: Polled<List<GpuUsage>>) {
        when (polled) {
            Polled.Loading -> history.clear()
            is Polled.Value -> if (!polled.isStale) {
                history.retainOnly(polled.value.mapTo(mutableSetOf()) { it.id })
                for (usage in polled.value) usage.utilizationPercent?.let { history.add(usage.id, it) }
            }
            is Polled.Failed -> Unit
        }
    }

    private fun render(history: KeyedMetricHistory<String>, polled: Polled<List<GpuUsage>>): Polled<List<Gpu>> =
        polled.mapValue { gpus ->
            gpus.map { usage ->
                Gpu(
                    usage = usage,
                    utilizationHistory = if (usage.utilizationPercent == null) {
                        emptyList()
                    } else {
                        history.snapshot(usage.id)
                    },
                )
            }
        }

    /** The server's `gpu.proc` per GPU id, the same figure as the live utilization. */
    private suspend fun serverHistory(poller: TelemetryPoller): (KeyedMetricHistory<String>.() -> Unit)? {
        val history = poller.fetchHistory(
            TelemetryPlugin.Gpu,
            listOf(UtilizationField),
            MetricRingBuffer.DefaultCapacity,
        ).get() ?: return null
        return { history[UtilizationField].orEmpty().prefillInto(this) }
    }

    private companion object {
        const val UtilizationField = "proc"
    }
}
