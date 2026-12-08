package io.buszi.nascope.domain.model.telemetry

data class LoadAverage(
    val min1: Float,
    val min5: Float,
    val min15: Float,
    val logicalCores: Int?,
    /** Glances 5 only (it judges neither the 1-minute load nor Glances 4's); see [ServerLevel]. */
    val min5Level: ServerLevel? = null,
    val min15Level: ServerLevel? = null,
)
