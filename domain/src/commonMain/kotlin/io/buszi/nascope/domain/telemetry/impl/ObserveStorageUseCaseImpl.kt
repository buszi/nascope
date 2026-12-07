package io.buszi.nascope.domain.telemetry.impl

import com.github.michaelbull.result.get
import io.buszi.nascope.domain.model.telemetry.DiskIoRate
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.KeyedMetricHistory
import io.buszi.nascope.domain.telemetry.MetricRingBuffer
import io.buszi.nascope.domain.telemetry.ObserveStorageUseCase
import io.buszi.nascope.domain.telemetry.ObserveStorageUseCase.Data
import io.buszi.nascope.domain.telemetry.ObserveStorageUseCase.Disk
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.TelemetryPlugin
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.domain.telemetry.mapValue
import io.buszi.nascope.domain.telemetry.prefillInto
import io.buszi.nascope.domain.telemetry.sumPerSlot
import io.buszi.nascope.domain.telemetry.trailingRun
import io.buszi.nascope.domain.telemetry.shareWhileObserved
import io.buszi.nascope.domain.telemetry.toTelemetryState
import io.buszi.nascope.domain.telemetry.withHistory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.Single

@Single
internal class ObserveStorageUseCaseImpl(
    private val poller: TelemetryPoller,
    applicationScope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : ObserveStorageUseCase {

    private class DiskHistory(
        val read: MetricRingBuffer = MetricRingBuffer(),
        val write: MetricRingBuffer = MetricRingBuffer(),
        val perDiskRead: KeyedMetricHistory<String> = KeyedMetricHistory(),
        val perDiskWrite: KeyedMetricHistory<String> = KeyedMetricHistory(),
    )

    private class DiskSample(
        val disks: List<Disk>,
        val readHistory: List<Float>,
        val writeHistory: List<Float>,
    )

    private val state: Flow<TelemetryState<Data>> = poller.fileSystems
        .toTelemetryState(
            poller.diskIo.withHistory(
                newState = ::DiskHistory,
                record = ::record,
                render = ::render,
                prefill = { serverHistory() },
            ),
        ) { fileSystems, sample ->
            Data(
                fileSystems = fileSystems,
                disks = sample?.disks.orEmpty(),
                readBytesPerSec = sample?.disks?.sumOf { it.io.readBytesPerSec },
                writeBytesPerSec = sample?.disks?.sumOf { it.io.writeBytesPerSec },
                readHistory = sample?.readHistory.orEmpty(),
                writeHistory = sample?.writeHistory.orEmpty(),
            )
        }
        .shareWhileObserved(applicationScope, dispatcher)

    override fun invoke(): Flow<TelemetryState<Data>> = state

    private fun record(history: DiskHistory, polled: Polled<List<DiskIoRate>>) {
        when (polled) {
            Polled.Loading -> {
                history.read.clear()
                history.write.clear()
                history.perDiskRead.clear()
                history.perDiskWrite.clear()
            }
            is Polled.Value -> if (!polled.isStale) {
                history.read.add(polled.value.sumOf { it.readBytesPerSec }.toFloat())
                history.write.add(polled.value.sumOf { it.writeBytesPerSec }.toFloat())
                val present = polled.value.mapTo(mutableSetOf()) { it.diskName }
                history.perDiskRead.retainOnly(present)
                history.perDiskWrite.retainOnly(present)
                for (io in polled.value) {
                    history.perDiskRead.add(io.diskName, io.readBytesPerSec.toFloat())
                    history.perDiskWrite.add(io.diskName, io.writeBytesPerSec.toFloat())
                }
            }
            is Polled.Failed -> Unit
        }
    }

    private fun render(history: DiskHistory, polled: Polled<List<DiskIoRate>>): Polled<DiskSample> =
        polled.mapValue { disks ->
            DiskSample(
                disks = disks.map { io ->
                    Disk(
                        io = io,
                        readHistory = history.perDiskRead.snapshot(io.diskName),
                        writeHistory = history.perDiskWrite.snapshot(io.diskName),
                    )
                },
                readHistory = history.read.snapshot(),
                writeHistory = history.write.snapshot(),
            )
        }

    /**
     * The server's per-disk rates (`read_bytes` / `write_bytes` are per second on Glances 5, as live), and their sum
     * per slot over the disks that have a value: the same rule as the live total, which sums every disk reported.
     */
    private suspend fun serverHistory(): (DiskHistory.() -> Unit)? {
        val history = poller.fetchHistory(
            TelemetryPlugin.DiskIo,
            listOf(ReadField, WriteField),
            MetricRingBuffer.DefaultCapacity,
        ).get() ?: return null
        val reads = history[ReadField].orEmpty()
        val writes = history[WriteField].orEmpty()
        return {
            reads.prefillInto(perDiskRead)
            writes.prefillInto(perDiskWrite)
            read.prefill(reads.sumPerSlot().trailingRun())
            write.prefill(writes.sumPerSlot().trailingRun())
        }
    }

    private companion object {
        const val ReadField = "read_bytes"
        const val WriteField = "write_bytes"
    }
}
