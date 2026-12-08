package io.buszi.nascope.ui.details

import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import io.buszi.nascope.ui.common.model.HistoryRange
import io.buszi.nascope.ui.common.model.ServerHistoryUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

/**
 * The LIVE / SERVER switch of a details screen, shared by its ViewModels. The server's history is collected only
 * while SERVER is selected (as the programs mode does), so nothing extra is requested in LIVE. The switch is offered
 * while [available] says so, and withdrawn for good when the server answers that it keeps no history.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ServerHistoryRange<T : Any>(
    scope: CoroutineScope,
    available: Flow<Boolean>,
    observe: () -> Flow<TelemetryState<ObserveServerHistoryUseCase.Data>>,
    toChart: (ObserveServerHistoryUseCase.Data) -> T?,
) {
    private val mutableState = MutableStateFlow(ServerHistoryUi<T>())
    val state: StateFlow<ServerHistoryUi<T>> = mutableState.asStateFlow()

    init {
        available
            .onEach { isAvailable ->
                mutableState.update { if (isAvailable) it.copy(isAvailable = true) else ServerHistoryUi() }
            }
            .launchIn(scope)

        mutableState
            .map { it.showsServer }
            .distinctUntilChanged()
            .flatMapLatest { showsServer -> if (showsServer) observe() else emptyFlow() }
            .onEach { history ->
                mutableState.update { current ->
                    when (history) {
                        TelemetryState.Loading -> current.copy(chart = null, isLoading = true)
                        is TelemetryState.Ready -> current.copy(chart = toChart(history.data), isLoading = false)
                        is TelemetryState.Failed -> if (history.failure == TelemetryFailure.PluginUnavailable) {
                            ServerHistoryUi()
                        } else {
                            current.copy(chart = null, isLoading = false)
                        }
                    }
                }
            }
            .launchIn(scope)
    }

    fun select(range: HistoryRange) {
        mutableState.update { current ->
            when {
                range == current.range || (range == HistoryRange.Server && !current.isAvailable) -> current
                range == HistoryRange.Live -> current.copy(range = range, chart = null, isLoading = false)
                else -> current.copy(range = range, chart = null, isLoading = true)
            }
        }
    }
}
