package io.buszi.nascope.domain.model.telemetry

data class CpuUsage(
    val totalPercent: Float,
    val userPercent: Float?,
    val systemPercent: Float?,
    val ioWaitPercent: Float?,
    val idlePercent: Float?,
    val logicalCores: Int?,
    /** Glances 5 only; of `total`; see [ServerLevel]. */
    val totalLevel: ServerLevel? = null,
)
