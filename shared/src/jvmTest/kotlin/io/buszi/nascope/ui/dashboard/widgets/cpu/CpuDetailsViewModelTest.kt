package io.buszi.nascope.ui.dashboard.widgets.cpu

import io.buszi.nascope.ui.dashboard.widgets.cpu.CpuDetailsViewModel.ViewAction.OnSelectHistoryRange
import io.mockk.verify
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Metric
import io.buszi.nascope.ui.common.model.HistoryRange
import app.cash.turbine.turbineScope
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.telemetry.CpuCoreUsage
import io.buszi.nascope.domain.model.telemetry.CpuInfo
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveCpuUseCase
import io.buszi.nascope.domain.telemetry.ObserveCpuUseCase.Data
import io.buszi.nascope.domain.telemetry.RefreshTelemetryUseCase
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import io.buszi.nascope.test.TestCoroutineRule
import io.buszi.nascope.test.cancelAndConsumeItems
import io.buszi.nascope.ui.common.model.CpuCoreUi
import io.buszi.nascope.ui.common.model.CpuUi
import io.buszi.nascope.ui.dashboard.widgets.WidgetState
import io.buszi.nascope.ui.dashboard.widgets.cpu.CpuDetailsViewModel.ViewState
import io.buszi.nascope.ui.dashboard.widgets.cpu.CpuDetailsViewModel.SortOrder
import io.buszi.nascope.ui.dashboard.widgets.cpu.CpuDetailsViewModel.ViewAction.OnSelectSort
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verifySequence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class CpuDetailsViewModelTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val observeCpu = mockk<ObserveCpuUseCase>()
    private val refreshTelemetry = mockk<RefreshTelemetryUseCase>()
    private val states = MutableStateFlow<TelemetryState<Data>>(TelemetryState.Loading)

    private val historyAvailable = MutableStateFlow(false)
    private val serverHistory =
        MutableStateFlow<TelemetryState<ObserveServerHistoryUseCase.Data>>(TelemetryState.Loading)
    private val observeServerHistory = mockk<ObserveServerHistoryUseCase> {
        every { this@mockk(any()) } returns serverHistory
    }

    private val viewModel by lazy {
        every { observeCpu() } returns states
        CpuDetailsViewModel(
            observeCpu = observeCpu,
            refreshTelemetry = refreshTelemetry,
            observeServerHistory = observeServerHistory,
            observeServerHistoryAvailable = { historyAvailable },
        )
    }

    private suspend fun TestScope.viewStates(vararg steps: TelemetryState<Data>): List<ViewState> {
        var result: List<ViewState> = emptyList()
        turbineScope {
            val turbine = viewModel.viewState.testIn(this)
            runCurrent()
            steps.forEach {
                states.value = it
                runCurrent()
            }
            result = turbine.cancelAndConsumeItems()
        }
        return result
    }

    @Test
    fun cpuDetailsViewModelStartsLoadingThenShowsTheMappedCpu() = runTest {
        assertEquals(
            listOf(ViewState(), ViewState(cpu = fullCpu, widgetState = WidgetState.Ready)),
            viewStates(TelemetryState.Ready(data, isStale = false)),
        )
    }

    @Test
    fun cpuDetailsViewModelHidesMissingSecondaryDataAndTheTrendBadge() = runTest {
        val bare = Data(usage, emptyList(), null, null, listOf(10f), null)

        val last = viewStates(TelemetryState.Ready(bare, isStale = false)).last()

        assertNull(last.cpu.trend)
        assertNull(last.cpu.frequencyGhz)
        assertNull(last.cpu.temperatureC)
        assertEquals(emptyList(), last.cpu.cores)
        assertEquals(listOf(10f), last.cpu.usageHistory)
        assertEquals(WidgetState.Ready, last.widgetState)
    }

    @Test
    fun cpuDetailsViewModelMarksStaleDataAndKeepsTheContent() = runTest {
        val states = viewStates(TelemetryState.Ready(data, false), TelemetryState.Ready(data, true))

        assertEquals(WidgetState.Stale, states.last().widgetState)
        assertEquals(fullCpu, states.last().cpu)
    }

    @Test
    fun cpuDetailsViewModelMapsFailureStates() = runTest {
        val states = viewStates(
            TelemetryState.Failed(TelemetryFailure.PluginUnavailable),
            TelemetryState.Failed(TelemetryFailure.Connection(ConnectionFailure.Timeout)),
            TelemetryState.Failed(TelemetryFailure.InvalidResponse("bad")),
        )

        assertEquals(WidgetState.Unavailable, states[1].widgetState)
        assertIs<WidgetState.Offline>(states[2].widgetState)
        assertIs<WidgetState.Error>(states[3].widgetState)
    }

    @Test
    fun cpuDetailsViewModelDropsTheOldContentWhenLoadingAgain() = runTest {
        val states = viewStates(TelemetryState.Ready(data, false), TelemetryState.Loading)

        assertEquals(ViewState(), states.last())
    }

    @Test
    fun cpuDetailsViewModelSortsCoresByCoreIndexOrByUsage() = runTest {
        every { observeCpu() } returns states
        states.value = TelemetryState.Ready(data, isStale = false)

        viewModel.onViewAction(OnSelectSort(SortOrder.Usage))
        runCurrent()

        assertEquals(listOf(2, 0, 1), viewModel.viewState.value.sortedCores.map { it.index })
        viewModel.onViewAction(OnSelectSort(SortOrder.Core))
        assertEquals(listOf(0, 1, 2), viewModel.viewState.value.sortedCores.map { it.index })
    }

    @Test
    fun cpuDetailsCollectTheServerHistoryOnlyWhileServerIsSelected() = runTest {
        historyAvailable.value = true
        viewModel
        runCurrent()
        assertEquals(true, viewModel.viewState.value.serverHistory.isAvailable)
        verify(exactly = 0) { observeServerHistory(any()) }

        viewModel.onViewAction(OnSelectHistoryRange(HistoryRange.Server))
        serverHistory.value = TelemetryState.Ready(
            ObserveServerHistoryUseCase.Data(
                timestampsEpochSeconds = List(1200) { 1_000.0 + it * 2 },
                first = mapOf(null to List(1200) { if (it == 600) 90f else 10f }),
            ),
            isStale = false,
        )
        runCurrent()

        val chart = viewModel.viewState.value.serverHistory.chart!!
        assertEquals(90f, chart.peak)
        assertEquals(40, chart.spanMinutes)
        verify(exactly = 1) { observeServerHistory(Metric.CpuTotal) }

        viewModel.onViewAction(OnSelectHistoryRange(HistoryRange.Live))
        runCurrent()
        assertEquals(0, serverHistory.subscriptionCount.value)
        assertNull(viewModel.viewState.value.serverHistory.chart)
    }

    @Test
    fun cpuDetailsOfferNoServerRangeWithoutServerHistory() = runTest {
        viewModel.onViewAction(OnSelectHistoryRange(HistoryRange.Server))
        runCurrent()

        assertEquals(HistoryRange.Live, viewModel.viewState.value.serverHistory.range)
        verify(exactly = 0) { observeServerHistory(any()) }
    }

    companion object {
        private val usage = CpuUsage(42.8f, null, null, null, null, 3)

        private val data = Data(
            usage = usage,
            cores = listOf(CpuCoreUsage(0, 50f), CpuCoreUsage(1, 10f), CpuCoreUsage(2, 95f)),
            info = CpuInfo("Ryzen 9", 3_800_000_000, 4_900_000_000),
            temperature = 58f,
            usageHistory = listOf(40f, 45f),
            usageDelta = 2.44f,
        )

        private val fullCpu = CpuUi(
            modelName = "Ryzen 9",
            usagePercent = 42.8f,
            trend = "+2.4%",
            frequencyGhz = 3.8f,
            maxFrequencyGhz = 4.9f,
            temperatureC = 58f,
            cores = listOf(CpuCoreUi(0, 50f), CpuCoreUi(1, 10f), CpuCoreUi(2, 95f)),
            usageHistory = listOf(40f, 45f),
        )
    }
}
