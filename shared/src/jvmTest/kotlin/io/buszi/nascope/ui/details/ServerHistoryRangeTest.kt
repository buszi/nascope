package io.buszi.nascope.ui.details

import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Data
import io.buszi.nascope.test.TestCoroutineRule
import io.buszi.nascope.ui.common.model.HistoryRange
import io.buszi.nascope.ui.common.model.ServerHistoryUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ServerHistoryRangeTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val scope = CoroutineScope(SupervisorJob() + coroutineRule.dispatcher)
    private val available = MutableStateFlow(true)
    private val history = MutableStateFlow<TelemetryState<Data>>(TelemetryState.Loading)
    private var observed = 0

    private val range by lazy {
        ServerHistoryRange(
            scope = scope,
            available = available,
            observe = { observed++; history },
            toChart = { data -> data.timestampsEpochSeconds.size.takeIf { it > 0 } },
        )
    }

    private val data = Data(listOf(1.0, 2.0), mapOf(null to listOf(1f, 2f)))

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun liveCollectsNothingAndServerCollectsUntilLiveIsSelectedAgain() = runTest {
        range
        runCurrent()
        assertEquals(ServerHistoryUi<Int>(isAvailable = true), range.state.value)
        assertEquals(0, history.subscriptionCount.value)

        range.select(HistoryRange.Server)
        runCurrent()
        assertEquals(1, history.subscriptionCount.value)
        assertEquals(
            ServerHistoryUi(HistoryRange.Server, isAvailable = true, chart = null, isLoading = true),
            range.state.value,
        )

        history.value = TelemetryState.Ready(data, isStale = false)
        runCurrent()
        assertEquals(ServerHistoryUi(HistoryRange.Server, isAvailable = true, chart = 2), range.state.value)

        range.select(HistoryRange.Live)
        runCurrent()
        assertEquals(0, history.subscriptionCount.value)
        assertEquals(ServerHistoryUi<Int>(isAvailable = true), range.state.value)
        assertEquals(1, observed)
    }

    @Test
    fun serverCannotBeSelectedWhileUnavailableAndLosingAvailabilityGoesBackToLive() = runTest {
        available.value = false
        range.select(HistoryRange.Server)
        runCurrent()
        assertEquals(ServerHistoryUi<Int>(), range.state.value)
        assertEquals(0, observed)

        available.value = true
        runCurrent()
        range.select(HistoryRange.Server)
        runCurrent()
        available.value = false
        runCurrent()

        assertEquals(ServerHistoryUi<Int>(), range.state.value)
        assertEquals(0, history.subscriptionCount.value)
    }

    @Test
    fun aServerWithoutHistoryWithdrawsTheSwitch() = runTest {
        range
        runCurrent()
        range.select(HistoryRange.Server)
        runCurrent()
        range.select(HistoryRange.Server) // already selected: no new collection
        history.value = TelemetryState.Failed(TelemetryFailure.PluginUnavailable)
        runCurrent()

        assertEquals(ServerHistoryUi<Int>(), range.state.value)
        assertEquals(0, history.subscriptionCount.value)
        assertEquals(1, observed)
    }

    @Test
    fun anotherFailureKeepsTheSwitchAndShowsNoChart() = runTest {
        range
        runCurrent()
        range.select(HistoryRange.Server)
        runCurrent()
        history.value = TelemetryState.Failed(TelemetryFailure.Connection(ConnectionFailure.Timeout))
        runCurrent()

        assertEquals(ServerHistoryUi<Int>(HistoryRange.Server, isAvailable = true), range.state.value)
    }
}
