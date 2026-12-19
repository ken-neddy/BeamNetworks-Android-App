package com.helper.beamnetworks.ui.screens.customers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.BeamDivider
import com.helper.beamnetworks.ui.components.DropdownField
import com.helper.beamnetworks.ui.components.InfoRow
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.util.UsageBar
import com.helper.beamnetworks.util.UsageRange
import com.helper.beamnetworks.util.zone
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val hourMinute = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val weekdayDate = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

internal fun LazyListScope.usageTab(vm: CustomerDetailViewModel) {
    item { UsageCard(vm) }
}

@Composable
private fun UsageCard(vm: CustomerDetailViewModel) {
    val range = vm.usageRange
    // Short ranges are live: refresh the sessions every minute while the tab is open
    LaunchedEffect(range) {
        if (!range.daily) {
            while (true) {
                delay(60_000)
                vm.refreshUsageSessions()
            }
        }
    }
    BeamCard(modifier = Modifier.padding(top = 8.dp), shape = BeamShapes.CardLarge, padding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DropdownField("Time range", range.label, UsageRange.entries.map { it.label }, { vm.chooseUsageRange(UsageRange.fromLabel(it)) })
        val bars = vm.usageBars()
        if (bars == null) {
            Text("Loading…", style = BeamType.Small.copy(color = BeamColors.TextMuted))
            return@BeamCard
        }
        var selected by rememberSaveable(range) { mutableStateOf<Int?>(null) }
        val total = bars.sumOf { it.bytes }
        Column {
            Text(range.label, style = BeamType.Meta)
            Text(bytes(total), style = BeamType.Stat)
            if (!range.daily && total > 0) {
                Text("Average ${speed(total, Duration.ofMinutes(range.minutes))}", style = BeamType.Meta)
            }
        }
        UsageBars(bars, selected) { i -> selected = if (selected == i) null else i }
        Row(Modifier.fillMaxWidth()) {
            Text(axisLabel(bars.first(), range, start = true), style = BeamType.Meta, modifier = Modifier.weight(1f))
            if (bars.size > 4) Text(axisLabel(bars[bars.size / 2], range, start = true), style = BeamType.Meta, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Text(if (range.daily) "Today" else "Now", style = BeamType.Meta, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
        val pick = selected?.let { bars.getOrNull(it) }
        if (pick != null) {
            BarDetail(pick, range, total, bars)
        } else {
            Text("Tap a bar to see its details.", style = BeamType.Meta)
            val busiest = bars.maxByOrNull { it.bytes }
            if (busiest != null && busiest.bytes > 0) {
                Text("Busiest: ${barTitle(busiest, range)} · ${bytes(busiest.bytes)}", style = BeamType.Meta)
            }
        }
        if (!range.daily) {
            Text(
                "Estimated from the customer's sessions: the router reports totals per session, so each session's data is spread evenly over the time it was connected. Updates every minute.",
                style = BeamType.Meta.copy(color = BeamColors.TextMuted),
            )
        }
    }
}

@Composable
private fun UsageBars(bars: List<UsageBar>, selected: Int?, onTap: (Int) -> Unit) {
    val max = (bars.maxOfOrNull { it.bytes } ?: 0L).coerceAtLeast(1L)
    Column {
        Text("Peak ${bytes(max)}", style = BeamType.Meta.copy(color = BeamColors.TextMuted))
        Row(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (bars.size > 20) 2.dp else 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEachIndexed { i, bar ->
                val isSelected = selected == i
                val color = when {
                    isSelected -> BeamColors.Accent
                    bar.bytes <= 0 -> BeamColors.Divider
                    selected != null -> BeamColors.Primary.copy(alpha = 0.45f)
                    else -> BeamColors.Primary
                }
                // The whole column is the tap target, so thin or empty bars are still easy to hit
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap(i) }
                        .semantics { contentDescription = "${bytes(bar.bytes)}, tap for details" },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((bar.bytes.toFloat() / max).coerceIn(0.02f, 1f))
                            .background(color, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun BarDetail(bar: UsageBar, range: UsageRange, total: Long, bars: List<UsageBar>) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(BeamColors.InputFill, BeamShapes.Button)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(barTitle(bar, range), style = BeamType.RowTitle, modifier = Modifier.padding(top = 8.dp))
        Text(bytes(bar.bytes), style = BeamType.Stat)
        val average = bars.map { it.bytes }.average()
        val rows = buildList {
            if (bar.down != null && bar.up != null) {
                add("Download" to bytes(bar.down))
                add("Upload" to bytes(bar.up))
            }
            if (total > 0) add("Share of ${range.label.lowercase()}" to percent(bar.bytes.toDouble() / total))
            if (average > 0 && bar.bytes > 0) add("Compared with average" to String.format(Locale.US, "%.1f×", bar.bytes / average))
            add("Average speed" to speed(bar.bytes, Duration.between(bar.start, bar.end)))
            add((if (range.daily) "Sessions started" else "Sessions") to bar.sessions.toString())
            if (bar.connectedMinutes > 0) add("Connected" to minutesLabel(bar.connectedMinutes))
            if (bar.ips.isNotEmpty()) add(if (bar.ips.size == 1) "IP address" to bar.ips.first() else "IP addresses" to bar.ips.joinToString(", "))
        }
        rows.forEachIndexed { i, (label, value) -> InfoRow(label, value, showDivider = i < rows.lastIndex) }
        if (bar.bytes == 0L && bar.sessions == 0) {
            BeamDivider()
            Text("No connection was recorded in this period.", style = BeamType.Meta, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
}

private fun barTitle(bar: UsageBar, range: UsageRange): String {
    val start = bar.start.atZone(zone)
    if (range.daily) {
        val day = start.toLocalDate()
        return when (day) {
            LocalDate.now(zone) -> "Today · " + day.format(dayMonth)
            LocalDate.now(zone).minusDays(1) -> "Yesterday · " + day.format(dayMonth)
            else -> day.format(weekdayDate)
        }
    }
    val end = bar.end.atZone(zone)
    val day = if (start.toLocalDate() == LocalDate.now(zone)) "" else start.format(dayMonth) + " · "
    return day + start.format(hourMinute) + "–" + end.format(hourMinute)
}

private fun axisLabel(bar: UsageBar, range: UsageRange, start: Boolean): String {
    val time = (if (start) bar.start else bar.end).atZone(zone)
    return if (range.daily) time.format(dayMonth) else time.format(hourMinute)
}

private fun percent(value: Double): String = String.format(Locale.US, if (value < 0.1) "%.1f%%" else "%.0f%%", value * 100)

private fun minutesLabel(minutes: Long): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

/** Average rate over [over], e.g. "2.4 Mbps". */
private fun speed(bytes: Long, over: Duration): String {
    val seconds = over.seconds.coerceAtLeast(1)
    val bits = bytes * 8.0 / seconds
    return when {
        bits >= 1_000_000 -> String.format(Locale.US, "%.1f Mbps", bits / 1_000_000)
        bits >= 1_000 -> String.format(Locale.US, "%.0f kbps", bits / 1_000)
        else -> String.format(Locale.US, "%.0f bps", bits)
    }
}
