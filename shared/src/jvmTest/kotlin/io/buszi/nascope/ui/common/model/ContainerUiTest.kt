package io.buszi.nascope.ui.common.model

import io.buszi.nascope.domain.model.telemetry.ContainerHealth
import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase.Container
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase.Data
import io.buszi.nascope.ui.common.components.badges.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ContainerUiTest {

    @Test
    fun stateStatusReflectsSeverity() {
        assertEquals(StatusLevel.Operational, ContainerStateUi.Running.status)
        assertEquals(StatusLevel.Degraded, ContainerStateUi.Paused.status)
        assertEquals(StatusLevel.Degraded, ContainerStateUi.Exited.status)
        assertEquals(StatusLevel.Degraded, ContainerStateUi.Created.status)
        assertEquals(StatusLevel.Degraded, ContainerStateUi.Unknown.status)
        assertEquals(StatusLevel.Critical, ContainerStateUi.Restarting.status)
        assertEquals(StatusLevel.Critical, ContainerStateUi.Dead.status)
    }

    @Test
    fun everyDomainStatusHasAUiState() {
        assertEquals(
            ContainerStatus.entries.map { it.name },
            ContainerStatus.entries.map { ContainerStateUi.from(it).name },
        )
    }

    @Test
    fun memoryRatioIsUsageOverLimit() {
        assertEquals(0.25f, container(usage = 25L, limit = 100L).memoryRatio)
    }

    @Test
    fun memoryRatioIsClampedToUnitRange() {
        assertEquals(1f, container(usage = 300L, limit = 100L).memoryRatio)
    }

    @Test
    fun memoryRatioIsNullWithoutLimitOrUsage() {
        assertNull(container(usage = 25L, limit = null).memoryRatio)
        assertNull(container(usage = 25L, limit = 0L).memoryRatio)
        assertNull(container(usage = null, limit = 100L).memoryRatio)
    }

    @Test
    fun engineLabelListsTheDistinctEnginesCapitalized() {
        fun usage(engine: String?) = Container(ContainerUsage("i", "n", null, engine, ContainerStatus.Running, null, null, null, null))

        assertEquals("Docker", ContainersUi.from(Data(listOf(usage("docker"), usage("docker")))).engine)
        assertEquals("Docker / Podman", ContainersUi.from(Data(listOf(usage("docker"), usage("podman")))).engine)
        assertEquals("", ContainersUi.from(Data(listOf(usage(null)))).engine)
    }

    @Test
    fun aFailingHealthcheckNeedsAttention() {
        val running = container(usage = null, limit = null)
        assertEquals(StatusLevel.Operational, running.status)
        assertEquals(StatusLevel.Operational, running.copy(health = ContainerHealthUi.Healthy).status)
        assertEquals(StatusLevel.Operational, running.copy(health = ContainerHealthUi.Starting).status)
        assertEquals(StatusLevel.Degraded, running.copy(health = ContainerHealthUi.Unhealthy).status)
        assertTrue(running.copy(health = ContainerHealthUi.Unhealthy).isUnhealthy)
        assertFalse(running.copy(health = ContainerHealthUi.Starting).isUnhealthy)
    }

    @Test
    fun everyDomainHealthHasAUiHealth() {
        assertEquals(
            ContainerHealth.entries.map { it.name },
            ContainerHealth.entries.map { ContainerHealthUi.from(it).name },
        )
    }

    @Test
    fun uptimeComesFromTheStartTimeOrTheFormattedText() {
        val glances4 = ContainerUsage("i", "n", null, null, ContainerStatus.Running, null, null, null, "8 hours")
        val glances5 = glances4.copy(uptimeText = null, startedAtEpochSeconds = 1L, health = ContainerHealth.Healthy)

        assertEquals("8 hours", ContainerUi.from(Container(glances4)).uptime)
        assertEquals("3d 04h 05m", ContainerUi.from(Container(glances5, uptime = 3.days + 4.hours + 5.minutes)).uptime)
        assertEquals("<1m", ContainerUi.from(Container(glances5, uptime = 12.seconds)).uptime)
        assertNull(ContainerUi.from(Container(glances5)).uptime)
        assertEquals(ContainerHealthUi.Healthy, ContainerUi.from(Container(glances5)).health)
        assertNull(ContainerUi.from(Container(glances4)).health)
    }

    @Test
    fun unhealthyContainersComeFirstAndTheRestKeepsItsOrder() {
        fun usage(id: String, health: ContainerHealth?) =
            Container(ContainerUsage(id, id, null, null, ContainerStatus.Running, null, null, null, null, health))

        val ui = ContainersUi.from(
            Data(
                listOf(
                    usage("a", ContainerHealth.Healthy),
                    usage("b", ContainerHealth.Unhealthy),
                    usage("c", null),
                    usage("d", ContainerHealth.Unhealthy),
                ),
            ),
        )

        assertEquals(listOf("b", "d", "a", "c"), ui.containers.map { it.id })
    }

    @Test
    fun shortIdIsTheFirstTwelveCharacters() {
        assertEquals("cb4c3073a1b2", container(usage = null, limit = null, id = "cb4c3073a1b2" + "f".repeat(52)).shortId)
        assertEquals("id", container(usage = null, limit = null).shortId)
    }

    private fun container(usage: Long?, limit: Long?, id: String = "id") = ContainerUi(
        id = id,
        name = "name",
        image = "image",
        state = ContainerStateUi.Running,
        cpuPercent = 1f,
        memoryUsageBytes = usage,
        memoryLimitBytes = limit,
        uptime = "Up",
    )
}
