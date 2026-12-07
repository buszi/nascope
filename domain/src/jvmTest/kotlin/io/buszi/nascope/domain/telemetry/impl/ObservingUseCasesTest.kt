package io.buszi.nascope.domain.telemetry.impl

import app.cash.turbine.turbineScope
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.telemetry.ContainerHealth
import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.model.telemetry.LoadAverage
import io.buszi.nascope.domain.model.telemetry.MemoryUsage
import io.buszi.nascope.domain.model.telemetry.CpuUsage
import io.buszi.nascope.domain.model.telemetry.ProcessCount
import io.buszi.nascope.domain.model.telemetry.ProcessUsage
import io.buszi.nascope.domain.model.telemetry.SwapUsage
import io.buszi.nascope.domain.model.telemetry.SystemInfo
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase.Container
import io.buszi.nascope.domain.telemetry.ObserveMemoryUseCase
import io.buszi.nascope.domain.telemetry.ObserveProcessesUseCase
import io.buszi.nascope.domain.telemetry.ObserveSystemOverviewUseCase
import io.buszi.nascope.domain.telemetry.Polled
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.test.TestCoroutineRule
import io.buszi.nascope.test.cancelAndConsumeItems
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verifySequence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ObservingUseCasesTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val poller = mockk<TelemetryPoller>()

    private val system = MutableStateFlow<Polled<SystemInfo>>(Polled.Loading)
    private val uptime = MutableStateFlow<Polled<kotlin.time.Duration>>(Polled.Loading)
    private val load = MutableStateFlow<Polled<LoadAverage>>(Polled.Loading)
    private val memory = MutableStateFlow<Polled<MemoryUsage>>(Polled.Loading)
    private val swap = MutableStateFlow<Polled<SwapUsage>>(Polled.Loading)
    private val containers = MutableStateFlow<Polled<List<ContainerUsage>>>(Polled.Loading)
    private val processes = MutableStateFlow<Polled<List<ProcessUsage>>>(Polled.Loading)
    private val processCount = MutableStateFlow<Polled<ProcessCount>>(Polled.Loading)
    private val processCpu = MutableStateFlow<Polled<CpuUsage>>(Polled.Loading)
    private val serverTime = MutableStateFlow<Polled<Instant>>(Polled.Loading)

    init {
        every { poller.system } returns system
        every { poller.uptime } returns uptime
        every { poller.load } returns load
        every { poller.memory } returns memory
        every { poller.swap } returns swap
        every { poller.containers } returns containers
        every { poller.processes } returns processes
        every { poller.processCount } returns processCount
        every { poller.cpu } returns processCpu
        every { poller.serverTime } returns serverTime
    }

    /** Drives [primary] through loading, fresh, stale and failed and returns what the use case reported. */
    private suspend fun <P, D> kotlinx.coroutines.test.TestScope.primaryStates(
        useCase: Flow<TelemetryState<D>>,
        primary: MutableStateFlow<Polled<P>>,
        value: P,
    ): List<TelemetryState<D>> {
        var result: List<TelemetryState<D>> = emptyList()
        turbineScope {
            val turbine = useCase.testIn(this)
            runCurrent()
            primary.value = Polled.Value(value, isStale = false)
            runCurrent()
            primary.value = Polled.Value(value, isStale = true)
            runCurrent()
            primary.value = Polled.Failed(offline)
            runCurrent()
            result = turbine.cancelAndConsumeItems()
        }
        return result
    }

    @Test
    fun systemOverviewFollowsThePrimaryPlugin() = runTest {
        val states = primaryStates(ObserveSystemOverviewUseCaseImpl(poller)(), system, systemInfo)
        val data = ObserveSystemOverviewUseCase.Data(systemInfo, null, null)

        assertEquals(
            listOf(
                TelemetryState.Loading,
                TelemetryState.Ready(data, isStale = false),
                TelemetryState.Ready(data, isStale = true),
                TelemetryState.Failed(offline),
            ),
            states,
        )
    }

    @Test
    fun systemOverviewSecondariesOnlyFillTheirOwnFields() = runTest {
        turbineScope {
            system.value = Polled.Value(systemInfo, isStale = false)
            val turbine = ObserveSystemOverviewUseCaseImpl(poller)().testIn(this)
            runCurrent()
            uptime.value = Polled.Value(3.hours, isStale = false)
            runCurrent()
            load.value = Polled.Failed(offline)
            runCurrent()
            uptime.value = Polled.Failed(TelemetryFailure.PluginUnavailable)
            runCurrent()
            load.value = Polled.Value(loadAverage, isStale = false)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(ObserveSystemOverviewUseCase.Data(systemInfo, null, null), false),
                    TelemetryState.Ready(ObserveSystemOverviewUseCase.Data(systemInfo, 3.hours, null), false),
                    TelemetryState.Ready(ObserveSystemOverviewUseCase.Data(systemInfo, 3.hours, null), false),
                    TelemetryState.Ready(ObserveSystemOverviewUseCase.Data(systemInfo, null, null), false),
                    TelemetryState.Ready(ObserveSystemOverviewUseCase.Data(systemInfo, null, loadAverage), false),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun memoryFollowsThePrimaryPlugin() = runTest {
        val states = primaryStates(ObserveMemoryUseCaseImpl(poller)(), memory, memoryUsage)
        val data = ObserveMemoryUseCase.Data(memoryUsage, null)

        assertEquals(
            listOf(
                TelemetryState.Loading,
                TelemetryState.Ready(data, isStale = false),
                TelemetryState.Ready(data, isStale = true),
                TelemetryState.Failed(offline),
            ),
            states,
        )
    }

    @Test
    fun memorySwapIsNullWhenMissingFailedOrUnavailable() = runTest {
        turbineScope {
            memory.value = Polled.Value(memoryUsage, isStale = false)
            val turbine = ObserveMemoryUseCaseImpl(poller)().testIn(this)
            runCurrent()
            swap.value = Polled.Value(swapUsage, isStale = false)
            runCurrent()
            swap.value = Polled.Failed(TelemetryFailure.PluginUnavailable)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(ObserveMemoryUseCase.Data(memoryUsage, null), false),
                    TelemetryState.Ready(ObserveMemoryUseCase.Data(memoryUsage, swapUsage), false),
                    TelemetryState.Ready(ObserveMemoryUseCase.Data(memoryUsage, null), false),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun containersFollowThePrimaryPluginAndAnEmptyListIsReady() = runTest {
        val states = primaryStates(ObserveContainersUseCaseImpl(poller)(), containers, emptyList())
        val data = ObserveContainersUseCase.Data(emptyList())

        assertEquals(
            listOf(
                TelemetryState.Loading,
                TelemetryState.Ready(data, isStale = false),
                TelemetryState.Ready(data, isStale = true),
                TelemetryState.Failed(offline),
            ),
            states,
        )
    }

    @Test
    fun containersPassTheListThrough() = runTest {
        turbineScope {
            containers.value = Polled.Value(listOf(container), isStale = false)
            val turbine = ObserveContainersUseCaseImpl(poller)().testIn(this)
            runCurrent()

            assertEquals(
                listOf(TelemetryState.Ready(ObserveContainersUseCase.Data(listOf(Container(container))), false)),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun containerUptimeIsMeasuredOnTheServerClock() = runTest {
        turbineScope {
            containers.value = Polled.Value(listOf(startedContainer, pausedContainer, exitedContainer, container), false)
            val turbine = ObserveContainersUseCaseImpl(poller)().testIn(this)
            runCurrent()
            serverTime.value = Polled.Value(serverNow, isStale = false)
            runCurrent()
            serverTime.value = Polled.Failed(offline)
            runCurrent()

            val withoutUptime = ObserveContainersUseCase.Data(
                listOf(Container(startedContainer), Container(pausedContainer), Container(exitedContainer), Container(container)),
            )
            assertEquals(
                listOf(
                    TelemetryState.Ready(withoutUptime, false),
                    TelemetryState.Ready(
                        ObserveContainersUseCase.Data(
                            listOf(
                                Container(startedContainer, uptime = 3.hours),
                                Container(pausedContainer, uptime = 3.hours),
                                // Docker keeps the last start of a stopped container: no uptime.
                                Container(exitedContainer),
                                // Glances 3 / 4: no start time, the formatted text stays the only uptime.
                                Container(container),
                            ),
                        ),
                        false,
                    ),
                    TelemetryState.Ready(withoutUptime, false),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun containerUptimeIsNeverNegative() = runTest {
        turbineScope {
            containers.value = Polled.Value(listOf(startedContainer), isStale = false)
            serverTime.value = Polled.Value(Instant.fromEpochSeconds(STARTED_AT - 5), isStale = false)
            val turbine = ObserveContainersUseCaseImpl(poller)().testIn(this)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(
                        ObserveContainersUseCase.Data(listOf(Container(startedContainer, uptime = Duration.ZERO))),
                        false,
                    ),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun processesFollowThePrimaryPlugin() = runTest {
        val states = primaryStates(ObserveProcessesUseCaseImpl(poller)(), processes, listOf(process))
        val data = ObserveProcessesUseCase.Data(listOf(process), null)

        assertEquals(
            listOf(
                TelemetryState.Loading,
                TelemetryState.Ready(data, isStale = false),
                TelemetryState.Ready(data, isStale = true),
                TelemetryState.Failed(offline),
            ),
            states,
        )
    }

    @Test
    fun processesCarryTheLogicalCoresOfTheHost() = runTest {
        turbineScope {
            processes.value = Polled.Value(listOf(process), isStale = false)
            val turbine = ObserveProcessesUseCaseImpl(poller)().testIn(this)
            runCurrent()
            processCpu.value = Polled.Value(CpuUsage(10f, null, null, null, null, 4), isStale = false)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(ObserveProcessesUseCase.Data(listOf(process), null, null), false),
                    TelemetryState.Ready(ObserveProcessesUseCase.Data(listOf(process), null, 4), false),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun processCountIsNullWhenMissingFailedOrUnavailable() = runTest {
        turbineScope {
            processes.value = Polled.Value(listOf(process), isStale = false)
            val turbine = ObserveProcessesUseCaseImpl(poller)().testIn(this)
            runCurrent()
            processCount.value = Polled.Value(count, isStale = false)
            runCurrent()
            processCount.value = Polled.Failed(offline)
            runCurrent()

            assertEquals(
                listOf(
                    TelemetryState.Ready(ObserveProcessesUseCase.Data(listOf(process), null), false),
                    TelemetryState.Ready(ObserveProcessesUseCase.Data(listOf(process), count), false),
                    TelemetryState.Ready(ObserveProcessesUseCase.Data(listOf(process), null), false),
                ),
                turbine.cancelAndConsumeItems(),
            )
        }
    }

    @Test
    fun refreshTelemetryUseCaseReachesThePoller() {
        every { poller.refresh() } just runs

        RefreshTelemetryUseCaseImpl(poller)()

        verifySequence { poller.refresh() }
    }

    companion object {
        private val offline = TelemetryFailure.Connection(ConnectionFailure.ConnectionRefused)
        private val systemInfo = SystemInfo("nas", "Linux", "6.1", "Debian", "x86_64", "NAS")
        private val loadAverage = LoadAverage(0.5f, 0.4f, 0.3f, 4)
        private val memoryUsage = MemoryUsage(100, 40, 60, 55, 10, 5)
        private val swapUsage = SwapUsage(20, 1, 19)
        private val container = ContainerUsage("1", "web", "nginx", "docker", ContainerStatus.Running, 1f, 10, 100, "1 min")
        private const val STARTED_AT = 1_796_518_962L
        private val serverNow = Instant.fromEpochSeconds(STARTED_AT + 3 * 3600)
        private val startedContainer = container.copy(
            id = "2",
            uptimeText = null,
            health = ContainerHealth.Healthy,
            startedAtEpochSeconds = STARTED_AT,
        )
        private val pausedContainer = startedContainer.copy(id = "3", status = ContainerStatus.Paused, health = null)
        private val exitedContainer = startedContainer.copy(id = "4", status = ContainerStatus.Exited, health = null)
        private val process = ProcessUsage(1, "init", "root", 0.1f, 0.2f, 1024, "S", null)
        private val count = ProcessCount(100, 2, 90, 400)
    }
}
