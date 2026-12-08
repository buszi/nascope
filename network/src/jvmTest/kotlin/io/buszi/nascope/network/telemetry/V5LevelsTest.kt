package io.buszi.nascope.network.telemetry

import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.network.telemetry.v5.V5Levels
import io.buszi.nascope.network.telemetry.v5.parseV5FileSystems
import io.buszi.nascope.network.telemetry.v5.parseV5Memory
import io.buszi.nascope.network.telemetry.v5.parseV5Network
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class V5LevelsTest {

    @Test
    fun singleValuePluginsAreKeyedByField() {
        val levels = V5Levels.parse(
            """{"percent":58.6,"_levels":{"percent":{"level":"careful","prominent":true},""" +
                """"swap":{"level":"WARNING"},"load":{"level":"critical"},"cpu":{"level":"ok"}}}""",
        )
        assertEquals(ServerLevel.Careful, levels.of("percent"))
        assertEquals(ServerLevel.Warning, levels.of("swap"))
        assertEquals(ServerLevel.Critical, levels.of("load"))
        assertEquals(ServerLevel.Ok, levels.of("cpu"))
        assertNull(levels.of("missing"))
    }

    @Test
    fun listPluginsAreKeyedByItemThenField() {
        val levels = V5Levels.parse(
            """{"data":[],"_levels":{"eth0":{"bytes_recv":{"level":"ok"},"errors_in":{"level":"warning"}},""" +
                """"/":{"percent":{"level":"careful"}}}}""",
        )
        assertEquals(ServerLevel.Careful, levels.of("/", "percent"))
        assertEquals(ServerLevel.Ok, levels.of("eth0", "bytes_recv"))
        assertEquals(ServerLevel.Warning, levels.worstOf("eth0"))
        assertNull(levels.of("eth1", "bytes_recv"))
        assertNull(levels.worstOf("eth1"))
    }

    @Test
    fun missingMalformedOrUnknownLevelsAreNull() {
        assertNull(V5Levels.parse("""{"percent":1.0}""").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":[]}""").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":{"percent":"careful"}}""").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":{"percent":{"level":"panic"}}}""").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":{"percent":{"level":3}}}""").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":{"percent":{}}}""").of("percent"))
        assertNull(V5Levels.parse("""[1, 2]""").of("percent"))
        assertNull(V5Levels.parse("not json").of("percent"))
        assertNull(V5Levels.parse("""{"_levels":{"eth0":{"bytes_recv":{"level":"nope"}}}}""").worstOf("eth0"))
    }

    @Test
    fun parsersAttachTheLevelOfEachItem() {
        val memory = parseV5Memory(
            """{"total":100,"used":59,"free":41,"percent":59.0,"_levels":{"percent":{"level":"careful"}}}""",
        ).ok()
        assertEquals(ServerLevel.Careful, memory.level)

        val mounts = parseV5FileSystems(
            """{"data":[{"mnt_point":"/","size":100,"used":90,"free":10,"percent":90.0},""" +
                """{"mnt_point":"/data","size":100,"used":10,"free":90,"percent":10.0}],""" +
                """"_levels":{"/":{"percent":{"level":"warning"}}}}""",
        ).ok()
        assertEquals(listOf(ServerLevel.Warning, null), mounts.map { it.level })

        val interfaces = parseV5Network(
            """{"data":[{"interface_name":"eth0","bytes_recv":1,"bytes_sent":2}],""" +
                """"_levels":{"eth0":{"bytes_recv":{"level":"careful"},"bytes_sent":{"level":"ok"}}}}""",
        ).ok()
        assertEquals(ServerLevel.Careful, interfaces.single().level)
    }
}
