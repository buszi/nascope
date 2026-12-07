package io.buszi.nascope.domain.model.telemetry

data class ContainerUsage(
    val id: String,
    val name: String,
    val image: String?,
    /** "docker" or "podman". */
    val engine: String?,
    /** A container with a healthcheck is [ContainerStatus.Running] whatever its [health]. */
    val status: ContainerStatus,
    val cpuPercent: Float?,
    val memoryUsageBytes: Long?,
    val memoryLimitBytes: Long?,
    /** Glances 3 / 4 only. Passed through as Glances formats it ("10 secs"); the only pre-formatted value. */
    val uptimeText: String?,
    /** `null` when the container has no healthcheck. */
    val health: ContainerHealth? = null,
    /** Glances 5 only. When the container last started, on the **server's** clock. */
    val startedAtEpochSeconds: Long? = null,
)
