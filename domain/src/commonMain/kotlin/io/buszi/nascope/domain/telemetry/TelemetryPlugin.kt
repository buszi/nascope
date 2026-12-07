package io.buszi.nascope.domain.telemetry

/** How often a plugin is polled, relative to the refresh interval setting. */
internal enum class PollTier {
    /** The setting itself. */
    Fast,

    /** 5 x the setting, at most 30 s. Also the retry period of unavailable and not yet loaded plugins. */
    Slow,

    /** Once per session; retried at the slow period until it succeeds. */
    Static,
}

/** The Glances plugins the poller covers, by their name in the API, and the tier each one is polled in. */
internal enum class TelemetryPlugin(val glancesName: String, val tier: PollTier) {
    Cpu("cpu", PollTier.Fast),
    PerCpu("percpu", PollTier.Fast),
    Mem("mem", PollTier.Fast),
    MemSwap("memswap", PollTier.Fast),
    Load("load", PollTier.Fast),
    Network("network", PollTier.Fast),
    Gpu("gpu", PollTier.Fast),
    DiskIo("diskio", PollTier.Fast),

    Fs("fs", PollTier.Slow),
    Sensors("sensors", PollTier.Slow),
    Containers("containers", PollTier.Slow),
    Alert("alert", PollTier.Slow),
    Now("now", PollTier.Slow),
    ProcessCount("processcount", PollTier.Slow),
    ProcessList("processlist", PollTier.Slow),
    ProgramList("programlist", PollTier.Slow),
    Uptime("uptime", PollTier.Slow),
    QuickLook("quicklook", PollTier.Slow),

    System("system", PollTier.Static),
    PluginsList("pluginslist", PollTier.Static),
}
