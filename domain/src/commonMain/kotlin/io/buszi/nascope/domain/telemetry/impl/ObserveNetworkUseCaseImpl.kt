package io.buszi.nascope.domain.telemetry.impl

import com.github.michaelbull.result.get
import io.buszi.nascope.domain.model.telemetry.NetworkInterfaceUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.KeyedMetricHistory
import io.buszi.nascope.domain.telemetry.ObserveNetworkUseCase
import io.buszi.nascope.domain.telemetry.ObserveNetworkUseCase.Data
import io.buszi.nascope.domain.telemetry.ObserveNetworkUseCase.Interface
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

@Single
internal class ObserveNetworkUseCaseImpl(
    poller: TelemetryPoller,
    applicationScope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : ObserveNetworkUseCase {

    private class Histories(
        val rx: KeyedMetricHistory<String> = KeyedMetricHistory(),
        val tx: KeyedMetricHistory<String> = KeyedMetricHistory(),
    )

    private val state: Flow<TelemetryState<Data>> = poller.networkInterfaces
        .withHistory(newState = ::Histories, record = ::record, render = ::render, prefill = { serverHistory(poller) })
        .toTelemetryState(::Data)
        .shareWhileObserved(applicationScope, dispatcher)

    override fun invoke(): Flow<TelemetryState<Data>> = state

    private fun record(histories: Histories, polled: Polled<List<NetworkInterfaceUsage>>) {
        when (polled) {
            Polled.Loading -> {
                histories.rx.clear()
                histories.tx.clear()
            }
            is Polled.Value -> if (!polled.isStale) {
                val names = polled.value.mapTo(mutableSetOf()) { it.name }
                histories.rx.retainOnly(names)
                histories.tx.retainOnly(names)
                for (usage in polled.value) {
                    histories.rx.add(usage.name, usage.rxBytesPerSec.toFloat())
                    histories.tx.add(usage.name, usage.txBytesPerSec.toFloat())
                }
            }
            is Polled.Failed -> Unit
        }
    }

    private fun render(histories: Histories, polled: Polled<List<NetworkInterfaceUsage>>): Polled<List<Interface>> =
        polled.mapValue { interfaces ->
            interfaces.map { usage ->
                Interface(
                    usage = usage,
                    rxHistory = histories.rx.snapshot(usage.name),
                    txHistory = histories.tx.snapshot(usage.name),
                )
            }
        }

    /** The server's per-interface rates (`bytes_recv` / `bytes_sent` are per second on Glances 5, as live). */
    private suspend fun serverHistory(poller: TelemetryPoller): (Histories.() -> Unit)? {
        val history = poller.fetchHistory(
            TelemetryPlugin.Network,
            listOf(ReceivedField, SentField),
            MetricRingBuffer.DefaultCapacity,
        ).get() ?: return null
        return {
            history[ReceivedField].orEmpty().prefillInto(rx)
            history[SentField].orEmpty().prefillInto(tx)
        }
    }

    private companion object {
        const val ReceivedField = "bytes_recv"
        const val SentField = "bytes_sent"
    }
}
