package io.buszi.nascope.ui.common.model

import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.ui.common.components.badges.StatusLevel

/**
 * How Glances 5's verdict colours the app. `careful` is still operational (owner decision 2026-12-08: Glances'
 * default `careful` threshold is 50 %, which would turn half the dashboard amber); it only marks the value as
 * [isNearLimit].
 */
val ServerLevel.status: StatusLevel
    get() = when (this) {
        ServerLevel.Ok, ServerLevel.Careful -> StatusLevel.Operational
        ServerLevel.Warning -> StatusLevel.Degraded
        ServerLevel.Critical -> StatusLevel.Critical
    }

/** Operational, but past the server's `careful` threshold: drawn with an amber ring around the green dot. */
val ServerLevel?.isNearLimit: Boolean
    get() = this == ServerLevel.Careful

/** The server's verdict when it gave one, else the app's own [fallback] thresholds. */
inline fun ServerLevel?.statusOr(fallback: () -> StatusLevel): StatusLevel = this?.status ?: fallback()
