package io.buszi.nascope.domain.telemetry

import kotlinx.coroutines.flow.Flow

/**
 * Whether the session's server keeps history ([ObserveServerHistoryUseCase]): Glances 5 and the demo. A Glances 5
 * server started without history still says yes; the history itself then fails with `PluginUnavailable`.
 */
fun interface ObserveServerHistoryAvailableUseCase {
    operator fun invoke(): Flow<Boolean>
}
