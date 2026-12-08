package io.buszi.nascope.ui.dashboard.widgets.network

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveNetworkUseCase
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryAvailableUseCase
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase.Metric
import io.buszi.nascope.domain.telemetry.RefreshTelemetryUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel
import io.buszi.nascope.ui.common.model.HistoryChartPairUi
import io.buszi.nascope.ui.common.model.HistoryRange
import io.buszi.nascope.ui.common.model.NetworkInterfaceUi
import io.buszi.nascope.ui.common.model.ServerHistoryUi
import io.buszi.nascope.ui.dashboard.widgets.WidgetState
import io.buszi.nascope.ui.dashboard.widgets.network.NetworkDetailsViewModel.ViewAction.OnSelectHistoryRange
import io.buszi.nascope.ui.dashboard.widgets.network.NetworkDetailsViewModel.ViewAction.OnToggleInterface
import io.buszi.nascope.ui.dashboard.widgets.toWidgetState
import io.buszi.nascope.ui.details.ServerHistoryRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.KoinViewModel

/**
 * Drives the network details screen: aggregate throughput and a card per interface with its
 * throughput history, peaks, link utilization and link properties. Cards are expanded by default
 * and can be collapsed individually.
 */
@KoinViewModel
class NetworkDetailsViewModel(
    private val observeNetwork: ObserveNetworkUseCase,
    private val refreshTelemetry: RefreshTelemetryUseCase,
    observeServerHistory: ObserveServerHistoryUseCase,
    observeServerHistoryAvailable: ObserveServerHistoryAvailableUseCase,
) : ViewModel() {

    private val mutableViewState = MutableStateFlow(ViewState())
    val viewState: StateFlow<ViewState> = mutableViewState.asStateFlow()

    private val serverHistory = ServerHistoryRange(
        scope = viewModelScope,
        available = observeServerHistoryAvailable(),
        observe = { observeServerHistory(Metric.NetworkRates) },
        toChart = HistoryChartPairUi::perItem,
    )

    init {
        observeTelemetry()
        serverHistory.state
            .onEach { history -> mutableViewState.update { it.copy(serverHistory = history) } }
            .launchIn(viewModelScope)
    }

    fun onViewAction(action: ViewAction) {
        when (action) {
            is OnSelectHistoryRange -> serverHistory.select(action.range)
            is OnToggleInterface -> toggleInterface(action.name)
        }
    }

    private fun toggleInterface(name: String) {
        mutableViewState.update { state ->
            state.copy(
                collapsedNames = if (name in state.collapsedNames) {
                    state.collapsedNames - name
                } else {
                    state.collapsedNames + name
                },
            )
        }
    }

    private fun observeTelemetry() {
        observeNetwork().onEach { state ->
            mutableViewState.update { current ->
                val interfaces = when (state) {
                    is TelemetryState.Ready -> NetworkInterfaceUi.fromAll(state.data)
                    TelemetryState.Loading -> emptyList()
                    is TelemetryState.Failed -> current.interfaces
                }
                current.copy(
                    interfaces = interfaces,
                    collapsedNames = current.collapsedNames.filterTo(mutableSetOf()) { name ->
                        interfaces.any { it.name == name }
                    },
                    widgetState = state.toWidgetState(onRetry = refreshTelemetry::invoke),
                )
            }
        }.launchIn(viewModelScope)
    }

    @Stable
    data class ViewState(
        val interfaces: List<NetworkInterfaceUi> = emptyList(),
        val collapsedNames: Set<String> = emptySet(),
        val serverHistory: ServerHistoryUi<Map<String, HistoryChartPairUi>> = ServerHistoryUi(),
        val widgetState: WidgetState = WidgetState.Loading,
    ) {
        val activeInterfaces: List<NetworkInterfaceUi>
            get() = interfaces.filter { it.isUp }

        val aggregateRxBytesPerSec: Long
            get() = activeInterfaces.sumOf { it.rxBytesPerSec }

        val aggregateTxBytesPerSec: Long
            get() = activeInterfaces.sumOf { it.txBytesPerSec }

        val totalRxBytes: Long
            get() = interfaces.sumOf { it.totalRxBytes }

        val totalTxBytes: Long
            get() = interfaces.sumOf { it.totalTxBytes }

        val overallStatus: StatusLevel
            get() = NetworkInterfaceUi.overallStatus(interfaces)

        val isNearLimit: Boolean
            get() = NetworkInterfaceUi.isNearLimit(interfaces)

        fun isExpanded(name: String): Boolean = name !in collapsedNames
    }

    sealed interface ViewAction {
        data class OnSelectHistoryRange(val range: HistoryRange) : ViewAction
        data class OnToggleInterface(val name: String) : ViewAction
    }
}
