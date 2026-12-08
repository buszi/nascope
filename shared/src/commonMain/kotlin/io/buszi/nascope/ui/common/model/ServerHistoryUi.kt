package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable

/** The range a details chart shows: the app's own samples, or the server's whole history (Glances 5). */
enum class HistoryRange {
    Live,
    Server,
}

/**
 * The range switch of a details screen and, while [HistoryRange.Server] is shown, the server's history as [T]
 * (`null` while it loads or when it could not be fetched).
 */
@Immutable
data class ServerHistoryUi<out T>(
    val range: HistoryRange = HistoryRange.Live,
    /** Whether the switch is offered at all: the server keeps history. */
    val isAvailable: Boolean = false,
    val chart: T? = null,
    val isLoading: Boolean = false,
) {
    val showsServer: Boolean
        get() = isAvailable && range == HistoryRange.Server
}
