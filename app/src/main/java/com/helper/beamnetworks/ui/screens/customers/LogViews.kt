package com.helper.beamnetworks.ui.screens.customers

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.helper.beamnetworks.ui.components.BeamDivider
import com.helper.beamnetworks.ui.components.IconTile
import com.helper.beamnetworks.ui.components.ListCard
import com.helper.beamnetworks.ui.components.PillTabOption
import com.helper.beamnetworks.ui.components.PillTabs
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.icons.BeamIcons
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.ui.theme.TonePair
import com.helper.beamnetworks.ui.theme.Tones
import com.helper.beamnetworks.util.whenLabel
import java.time.ZonedDateTime

private const val PAGE = 40

/** One log line. Tap it to open [LogDetailDialog]. [showCustomer] adds who it was about. */
@Composable
fun LogRow(entry: LogEntry, showCustomer: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val (icon, tone) = logStyle(entry)
        IconTile(icon, tone, size = 34.dp, iconSize = 15.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.title, style = BeamType.RowTitle)
            if (showCustomer && entry.customer != null) Text(entry.customer, style = BeamType.Meta.copy(color = BeamColors.Primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            entry.detail?.let { Text(it, style = BeamType.Meta, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            Text(
                if (entry.time == null) "Unknown time" else whenLabel(entry.time) + yearIfOld(entry.time),
                style = BeamType.Meta.copy(color = BeamColors.TextMuted),
            )
        }
    }
}

/** Full details of one log entry as a pop-up, with copy and (when known) a jump to the customer. */
@Composable
fun LogDetailDialog(entry: LogEntry, onOpenCustomer: ((Int) -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val (icon, tone) = logStyle(entry)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BeamColors.Surface,
        icon = { IconTile(icon, tone, size = 40.dp, iconSize = 18.dp) },
        title = { Text(entry.title, style = BeamType.SheetTitle) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                entry.time?.let { Text(CustomerLogs.fullTime(it), style = BeamType.Meta) }
                Column {
                    val rows = buildList {
                        entry.customer?.let { add("Customer" to it) }
                        addAll(entry.facts.filter { f -> entry.customer == null || f.first != "Customer" })
                    }
                    rows.forEachIndexed { i, (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.weight(0.4f))
                            Text(value, style = BeamType.SmallStrong, modifier = Modifier.weight(0.6f))
                        }
                        if (i < rows.lastIndex) BeamDivider()
                    }
                }
                entry.body?.let { text ->
                    Text(
                        text,
                        style = BeamType.Small,
                        modifier = Modifier.fillMaxWidth().background(BeamColors.InputFill, BeamShapes.Button).padding(12.dp),
                    )
                }
            }
        },
        confirmButton = {
            if (onOpenCustomer != null && entry.customerId != null) {
                TextButton(onClick = {
                    onDismiss()
                    onOpenCustomer(entry.customerId)
                }) { Text("Open customer", style = BeamType.BodyStrong.copy(color = BeamColors.Primary)) }
            } else {
                TextButton(onClick = onDismiss) { Text("Close", style = BeamType.BodyStrong.copy(color = BeamColors.Primary)) }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { copyText(context, "Log", entry.asText()) }) { Text("Copy", style = BeamType.BodyStrong.copy(color = BeamColors.TextSecondary)) }
                if (onOpenCustomer != null && entry.customerId != null) {
                    TextButton(onClick = onDismiss) { Text("Close", style = BeamType.BodyStrong.copy(color = BeamColors.TextSecondary)) }
                }
            }
        },
    )
}

private fun yearIfOld(time: ZonedDateTime): String = if (time.year != ZonedDateTime.now().year) " " + time.year else ""

fun logStyle(e: LogEntry): Pair<androidx.compose.ui.graphics.vector.ImageVector, TonePair> = when (e.kind) {
    LogKind.Connection, LogKind.Account -> activityStyle(e.type)
    LogKind.Payment -> when {
        e.title.startsWith("Payment received") -> BeamIcons.Banknote to Tones.Green
        e.title.startsWith("M-Pesa prompt") -> BeamIcons.Send to Tones.Orange
        else -> BeamIcons.Banknote to Tones.Red
    }
    LogKind.Message -> if (e.problem) BeamIcons.Alert to Tones.Red else BeamIcons.MessageSquare to Tones.Purple
    LogKind.Billing -> BeamIcons.FileText to (if (e.problem) Tones.Red else Tones.Blue)
    LogKind.Ticket -> BeamIcons.Ticket to Tones.Orange
    LogKind.Alert -> BeamIcons.Alert to (if (e.problem) Tones.Red else Tones.Neutral)
    LogKind.Announcement -> BeamIcons.Send to Tones.Purple
}

// ---- The Logs tab on a customer ----

internal fun LazyListScope.logsTab(vm: CustomerDetailViewModel) {
    item { LogsContent(vm) }
}

@Composable
private fun LogsContent(vm: CustomerDetailViewModel) {
    val logs = vm.logs
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var open by remember { mutableStateOf<LogEntry?>(null) }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (logs == null) {
            ListCard { Text("Loading…", style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.padding(vertical = 14.dp)) }
            return@Column
        }
        val selected = kind?.let { k -> LogKind.entries.firstOrNull { it.name == k } }
        PillTabs(
            options = listOf(PillTabOption<LogKind?>(null, "All", logs.size)) + LogKind.entries.mapNotNull { k ->
                logs.count { it.kind == k }.takeIf { it > 0 }?.let { PillTabOption<LogKind?>(k, k.label, it) }
            },
            selected = selected,
            onSelect = { kind = it?.name; shown = PAGE },
            scrollable = true,
        )
        vm.logsNote?.let { Text(it, style = BeamType.Meta.copy(color = BeamColors.Warning), modifier = Modifier.padding(horizontal = 2.dp)) }
        val list = logs.filter { selected == null || it.kind == selected }
        ListCard {
            if (list.isEmpty()) Text("Nothing logged yet.", style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.padding(vertical = 14.dp))
            list.take(shown).forEachIndexed { i, e ->
                if (i > 0) BeamDivider()
                LogRow(e, showCustomer = false) { open = e }
            }
        }
        if (list.size > shown) SecondaryButton("Show more (${list.size - shown} older)", { shown += PAGE }, bold = true)
        Text(
            "Tap an entry for its details. Shows the latest events from each source: up to 100 connection and account events, 100 payments, 100 messages, 50 invoices and credits.",
            style = BeamType.Meta.copy(color = BeamColors.TextMuted),
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
    open?.let { LogDetailDialog(it, onOpenCustomer = null) { open = null } }
}

internal fun copyLogText(context: Context, entry: LogEntry) = copyText(context, "Log", entry.asText())
