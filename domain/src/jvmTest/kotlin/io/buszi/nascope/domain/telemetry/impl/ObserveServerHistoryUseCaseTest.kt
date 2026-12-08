package io.buszi.nascope.domain.telemetry.impl

import app.cash.turbine.turbineScope
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import io.buszi.nascope.domain.connection.ObserveSessionUseCase.Session
import io.buszi.nascope.domain.foreground.AppForegroundState
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerAuth
import io.buszi.nascope.domain.model.connection.ServerProfile
import io.buszi.nascope.domain.model.connection.ServerProfileId
import io.buszi.nascope.domain.model.connection.ServerProtocol
import io.buszi.nascope.domain.model.settings.RefreshInterval
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.DiskIoRate
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.settings.ObserveRefreshIntervalUseCase
import io.buszi.nascope.domain.telemetry.MaxServerHistoryPoints
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Data
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Metric
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.TelemetryPlugin
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.test.TestCoroutineRule
import io.buszi.nascope.test.cancelAndConsumeItems
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ObserveServerHistoryUseCaseTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val cpu = MutableStateFlow<Polled<CpuUsage>>(Polled.Loading)
    private val diskIo = MutableStateFlow<Polled<List<DiskIoRate>>>(Polled.Loading)
    private val poller = mockk<TelemetryPoller> {
        every { this@mockk.cpu } returns this@ObserveServerHistoryUseCaseTest.cpu
        every { this@mockk.diskIo } returns this@ObserveServerHistoryUseCaseTest.diskIo
    }
    private val foreground = MutableStateFlow(true)
    private val appForegroundState = mockk<AppForegroundState> { every { isForeground } returns foreground }
    private val interval = mockk<ObserveRefreshIntervalUseCase> {
        every { this@mockk() } returns MutableStateFlow(RefreshInterval.S2) // slow period: 10 s
    }
    private val useCase = ObserveServerHistoryUseCaseImpl(poller, appForegroundState, interval)

    private val cpuHistory = MetricHistory(listOf(1.0, 2.0), mapOf("total" to mapOf(null to listOf(5f, 6f))))
    private val cpuData = Data(listOf(1.0, 2.0), mapOf(null to listOf(5f, 6f)))
    private val usage = CpuUsage(5f, null, null, null, null, null)

    @Test
    fun loadsWithItsPluginThenFetchesTheWholeHistoryAndRefreshesItEverySlowPeriod() = runTest {
        turbineScope {
            coEvery { poller.fetchServerHistory(TelemetryPlugin.Cpu, listOf("total"), MaxServerHistoryPoints) } returns
                Ok(cpuHistory)
            val turbine = useCase(Metric.CpuTotal).testIn(this)
            runCurrent()
            coVerify(exactly = 0) { poller.fetchServerHistory(any(), any(), any()) }

            cpu.value = Polled.Value(usage, isStale = false)
            runCurrent()
            advanceTimeBy(9_999)
            runCurrent()
            coVerify(exactly = 1) { poller.fetchServerHistory(any(), any(), any()) }
            advanceTimeBy(1)
            runCurrent()
            coVerify(exactly = 2) { poller.fetchServerHistory(any(), any(), any()) }

            assertEquals(
                listOf(TelemetryState.Loading, TelemetryState.Ready(cpuData, isStale = false)),
                turbine.cancelAndConsumeItems().distinct(),
            )
        }
    }

    @Test
    fun aNewServerStartsOverFromLoading() = runTest {
        turbineScope {
            coEvery { poller.fetchServerHistory(any(), any(), any()) } returns Ok(cpuHistory)
            cpu.value = Polled.Value(usage, isStale = false)
            val turbine = useCase(Metric.CpuTotal).testIn(this)
            runCurrent()
            cpu.value = Polled.Loading
            runCurrent()

            assertEquals(
                listOf(TelemetryState.Ready(cpuData, isStale = false), TelemetryState.Loading),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun nothingIsFetchedInTheBackgroundAndTheLastHistoryStays() = runTest {
        turbineScope {
            coEvery { poller.fetchServerHistory(any(), any(), any()) } returns Ok(cpuHistory)
            cpu.value = Polled.Value(usage, isStale = false)
            val turbine = useCase(Metric.CpuTotal).testIn(this)
            runCurrent()
            foreground.value = false
            advanceTimeBy(60_000)
            runCurrent()

            coVerify(exactly = 1) { poller.fetchServerHistory(any(), any(), any()) }
            assertEquals(listOf(TelemetryState.Ready(cpuData, isStale = false)), turbine.cancelAndConsumeItems())
        }
    }

    @Test
    fun aFailedRefreshKeepsTheLastHistoryAsStaleAndNoHistoryFails() = runTest {
        turbineScope {
            coEvery { poller.fetchServerHistory(any(), any(), any()) } returnsMany listOf(
                Ok(cpuHistory),
                Err(TelemetryFailure.Connection(ConnectionFailure.Timeout)),
                Err(TelemetryFailure.PluginUnavailable),
            )
            cpu.value = Polled.Value(usage, isStale = false)
            val turbine = useCase(Metric.CpuTotal).testIn(this)
            runCurrent()
            advanceTimeBy(20_000)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(cpuData, isStale = false),
                    TelemetryState.Ready(cpuData, isStale = true),
                    TelemetryState.Failed(TelemetryFailure.PluginUnavailable),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun diskRatesAreSummedPerPointOverTheDisks() = runTest {
        val fields = listOf("read_bytes", "write_bytes")
        coEvery { poller.fetchServerHistory(TelemetryPlugin.DiskIo, fields, any()) } returns Ok(
            MetricHistory(
                listOf(1.0, 2.0),
                mapOf(
                    "read_bytes" to mapOf("a" to listOf(1f, null), "b" to listOf(2f, 3f)),
                    "write_bytes" to mapOf("a" to listOf(null, null), "b" to listOf(null, 4f)),
                ),
            ),
        )
        diskIo.value = Polled.Value(emptyList(), isStale = false)

        val state = useCase(Metric.DiskRates).first { it is TelemetryState.Ready }

        assertEquals(
            TelemetryState.Ready(
                Data(listOf(1.0, 2.0), mapOf(null to listOf(3f, 3f)), mapOf(null to listOf(null, 4f))),
                isStale = false,
            ),
            state,
        )
    }

    @Test
    fun historyIsAvailableOnGlances5AndInTheDemoOnly() = runTest {
        fun profile(version: GlancesApiVersion) = Session.Connected(
            ServerProfile(
                ServerProfileId("p"), "nas", ServerAddress(ServerProtocol.Http, "nas", 61208), version, ServerAuth.None,
            ),
        )
        suspend fun availableFor(session: Session) =
            ObserveServerHistoryAvailableUseCaseImpl { MutableStateFlow(session) }().first()

        assertEquals(true, availableFor(Session.Demo))
        assertEquals(true, availableFor(profile(GlancesApiVersion.V5)))
        assertEquals(false, availableFor(profile(GlancesApiVersion.V4)))
        assertEquals(false, availableFor(profile(GlancesApiVersion.V3)))
        assertEquals(false, availableFor(Session.NotConfigured))
    }
}
