package io.buszi.nascope.ui.details.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import io.buszi.nascope.resources.Res
import io.buszi.nascope.resources.details_history_axis_minutes_ago
import io.buszi.nascope.resources.details_history_axis_now
import io.buszi.nascope.resources.details_history_empty
import io.buszi.nascope.resources.details_history_loading
import io.buszi.nascope.resources.details_history_range_live
import io.buszi.nascope.resources.details_history_range_server
import io.buszi.nascope.ui.common.components.gauges.MiniSparkline
import io.buszi.nascope.ui.common.components.inputs.SelectableChip
import io.buszi.nascope.ui.common.model.HistoryChartUi
import io.buszi.nascope.ui.common.model.HistoryRange
import io.buszi.nascope.ui.common.testing.TestTags
import io.buszi.nascope.ui.common.theme.AppTheme
import org.jetbrains.compose.resources.stringResource

/** LIVE / SERVER chips of a details history section. */
@Composable
fun HistoryRangeSwitch(
    range: HistoryRange,
    onSelect: (HistoryRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.spaceXs),
    ) {
        HistoryRange.entries.forEach { option ->
            SelectableChip(
                text = when (option) {
                    HistoryRange.Live -> stringResource(Res.string.details_history_range_live)
                    HistoryRange.Server -> stringResource(Res.string.details_history_range_server)
                },
                selected = option == range,
                onClick = { onSelect(option) },
                modifier = Modifier.testTag(TestTags.historyRange(option.name)),
            )
        }
    }
}

/** The long-range chart: the details' sparkline, taller, over the server's history. */
@Composable
fun ServerHistoryChart(
    chart: HistoryChartUi,
    color: Color,
    modifier: Modifier = Modifier,
    maxValue: Float? = null,
) {
    MiniSparkline(
        data = chart.values,
        modifier = modifier
            .fillMaxWidth()
            .height(AppTheme.dimensions.sparklineHeight * 3)
            .testTag(TestTags.HistoryServerChart),
        lineColor = color,
        minValue = 0f,
        maxValue = maxValue,
    )
}

/** Minutes before the server's newest point, under a [ServerHistoryChart]. */
@Composable
fun HistoryTimeAxis(
    chart: HistoryChartUi,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        chart.axisMinutesAgo.forEach { minutes ->
            Text(
                text = if (minutes == 0) {
                    stringResource(Res.string.details_history_axis_now)
                } else {
                    stringResource(Res.string.details_history_axis_minutes_ago, minutes)
                },
                style = AppTheme.typography.labelCode,
                color = AppTheme.colors.textMuted,
            )
        }
    }
}

/** What SERVER shows before or without a chart. */
@Composable
fun ServerHistoryPlaceholder(
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    Text(
        text = if (isLoading) {
            stringResource(Res.string.details_history_loading)
        } else {
            stringResource(Res.string.details_history_empty)
        },
        style = AppTheme.typography.labelCode,
        color = AppTheme.colors.textMuted,
        modifier = modifier,
    )
}

@Preview
@Composable
private fun ServerHistoryPreview() {
    val chart = HistoryChartUi(
        values = List(120) { 20f + (it % 17) * 2f + if (it == 60) 60f else 0f },
        spanMinutes = 40,
        peak = 92f,
        average = 31f,
    )
    AppTheme {
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.spaceSm)) {
            HistoryRangeSwitch(range = HistoryRange.Server, onSelect = {})
            ServerHistoryChart(chart = chart, color = AppTheme.colors.telemetryA)
            HistoryTimeAxis(chart = chart)
            ServerHistoryPlaceholder(isLoading = true)
        }
    }
}
