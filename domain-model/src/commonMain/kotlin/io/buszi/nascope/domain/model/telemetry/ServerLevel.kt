package io.buszi.nascope.domain.model.telemetry

/**
 * Glances 5's own verdict on a value (its `_levels`), from the thresholds in the server's `glances.conf`. `null` on
 * the models where the server gave none: Glances 3 and 4, a field it does not judge, or a level this app does not
 * know. The UI then falls back on its own thresholds.
 */
enum class ServerLevel { Ok, Careful, Warning, Critical }
