package com.helper.beamnetworks.ui.screens.customers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.helper.beamnetworks.data.AppContainer
import com.helper.beamnetworks.data.Ticket
import com.helper.beamnetworks.data.api.ActivityEventDto
import com.helper.beamnetworks.data.api.AnnouncementDto
import com.helper.beamnetworks.data.api.InvoiceFullDto
import com.helper.beamnetworks.data.api.MonitoringAlertDto
import com.helper.beamnetworks.data.api.NotificationLogDto
import com.helper.beamnetworks.data.api.PaymentRecordDto
import com.helper.beamnetworks.data.api.apiCall
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.BeamSheet
import com.helper.beamnetworks.ui.components.BottomSpacer
import com.helper.beamnetworks.ui.components.EmptyState
import com.helper.beamnetworks.ui.components.InputBox
import com.helper.beamnetworks.ui.components.PillButton
import com.helper.beamnetworks.ui.components.PillTabOption
import com.helper.beamnetworks.ui.components.PillTabs
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.icons.BeamIcons
import com.helper.beamnetworks.ui.navigation.containerViewModel
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.ui.theme.Tones
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PAGE_SIZE = 100

/** Loads every kind of log for the whole system and merges them into one timeline. */
class ActivityLogViewModel(private val app: AppContainer) : ViewModel() {
    private var activity by mutableStateOf<List<ActivityEventDto>>(emptyList())
    private var payments by mutableStateOf<List<PaymentRecordDto>>(emptyList())
    private var messages by mutableStateOf<List<NotificationLogDto>>(emptyList())
    private var invoices by mutableStateOf<List<InvoiceFullDto>>(emptyList())
    private var alerts by mutableStateOf<List<MonitoringAlertDto>>(emptyList())
    private var announcements by mutableStateOf<List<AnnouncementDto>>(emptyList())
    private var tickets by mutableStateOf<List<Ticket>>(emptyList())

    var entries by mutableStateOf<List<LogEntry>?>(null)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var filters by mutableStateOf(LogFilters())
        private set

    private var page = 1

    init {
        app.customers.customers.ensureLoaded()
        refresh()
    }

    fun updateFilters(value: LogFilters) {
        filters = value
    }

    fun clearFilters() {
        filters = LogFilters(query = filters.query, newestFirst = filters.newestFirst)
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            try {
                page = 1
                val failed = mutableListOf<String>()
                coroutineScope {
                    val a = async { runCatching { apiCall { app.api.activityLog(pageSize = PAGE_SIZE) }.results } }
                    val p = async { runCatching { apiCall { app.api.paymentRecords(pageSize = PAGE_SIZE) }.results } }
                    val m = async { runCatching { apiCall { app.api.notificationLogs(pageSize = PAGE_SIZE) }.results } }
                    val i = async { runCatching { apiCall { app.api.invoiceRecords(pageSize = PAGE_SIZE) }.results } }
                    val al = async { runCatching { apiCall { app.api.alertHistory(pageSize = PAGE_SIZE) }.results } }
                    val an = async { runCatching { apiCall { app.api.announcements() }.results } }
                    val t = async {
                        runCatching {
                            app.tickets.tickets.ensureLoaded()
                            withTimeoutOrNull(10_000) { app.tickets.tickets.state.first { it.loaded } }?.items.orEmpty()
                        }
                    }
                    activity = a.await().getOrElse { failed += "customer events"; emptyList() }
                    payments = p.await().getOrElse { failed += "payments"; emptyList() }
                    messages = m.await().getOrElse { failed += "messages"; emptyList() }
                    invoices = i.await().getOrElse { failed += "invoices"; emptyList() }
                    alerts = al.await().getOrElse { failed += "network alerts"; emptyList() }
                    announcements = an.await().getOrElse { failed += "announcements"; emptyList() }
                    tickets = t.await().getOrElse { failed += "tickets"; emptyList() }
                }
                hasMore = activity.size >= PAGE_SIZE || payments.size >= PAGE_SIZE || messages.size >= PAGE_SIZE || invoices.size >= PAGE_SIZE
                note = if (failed.isEmpty()) null else "Couldn't load: ${failed.joinToString(", ")}. Pull down to retry."
                rebuild()
            } finally {
                refreshing = false
            }
        }
    }

    /** Appends the next page of every source that has one. */
    fun loadMore() {
        if (loadingMore || !hasMore) return
        loadingMore = true
        viewModelScope.launch {
            try {
                val next = page + 1
                coroutineScope {
                    val a = async { runCatching { apiCall { app.api.activityLog(pageSize = PAGE_SIZE, page = next) }.results }.getOrElse { emptyList<ActivityEventDto>() } }
                    val p = async { runCatching { apiCall { app.api.paymentRecords(page = next, pageSize = PAGE_SIZE) }.results }.getOrElse { emptyList<PaymentRecordDto>() } }
                    val m = async { runCatching { apiCall { app.api.notificationLogs(page = next, pageSize = PAGE_SIZE) }.results }.getOrElse { emptyList<NotificationLogDto>() } }
                    val i = async { runCatching { apiCall { app.api.invoiceRecords(page = next, pageSize = PAGE_SIZE) }.results }.getOrElse { emptyList<InvoiceFullDto>() } }
                    val al = async { runCatching { apiCall { app.api.alertHistory(page = next, pageSize = PAGE_SIZE) }.results }.getOrElse { emptyList<MonitoringAlertDto>() } }
                    val na = a.await()
                    val np = p.await()
                    val nm = m.await()
                    val ni = i.await()
                    activity = activity + na
                    payments = payments + np
                    messages = messages + nm
                    invoices = invoices + ni
                    alerts = alerts + al.await()
                    hasMore = na.size >= PAGE_SIZE || np.size >= PAGE_SIZE || nm.size >= PAGE_SIZE || ni.size >= PAGE_SIZE
                }
                page = next
                rebuild()
            } finally {
                loadingMore = false
            }
        }
    }

    private fun rebuild() {
        val identities = app.customers.customers.state.value.items
            .mapNotNull { c -> c.identityId?.let { it to c.id } }
            .toMap()
        entries = CustomerLogs.build(
            activity = activity,
            payments = payments,
            messages = messages,
            invoices = invoices,
            credits = emptyList(),
            tickets = tickets,
            alerts = alerts,
            announcements = announcements,
            identityToCustomer = identities,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityLogScreen(onCustomer: (Int) -> Unit) {
    val vm = containerViewModel(key = "activity-logs") { app, _ -> ActivityLogViewModel(app) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf<LogEntry?>(null) }
    val all = vm.entries
    val filters = vm.filters
    val shown = remember(all, filters) { all?.let { filters.apply(it) }.orEmpty() }
    var visible by rememberSaveable(filters) { mutableStateOf(80) }

    PullToRefreshBox(isRefreshing = vm.refreshing && all != null, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        InputBox(
                            value = filters.query,
                            onValueChange = { vm.updateFilters(filters.copy(query = it)) },
                            placeholder = "Search customer, phone, receipt or text",
                            height = 46.dp,
                            fill = BeamColors.Surface,
                            shape = BeamShapes.Button,
                            leadingIcon = BeamIcons.Search,
                        )
                    }
                    FilterButton(filters.activeCount) { showFilters = true }
                }
            }
            item {
                PillTabs(
                    options = LogPeriod.entries.map { PillTabOption(it, it.label) },
                    selected = filters.period,
                    onSelect = { vm.updateFilters(filters.copy(period = it)) },
                    scrollable = true,
                )
            }
            item {
                val inPeriod = all?.let { LogFilters(period = filters.period).apply(it) }.orEmpty()
                PillTabs(
                    options = listOf(PillTabOption<LogKind?>(null, "All", inPeriod.size)) + LogKind.entries.mapNotNull { k ->
                        inPeriod.count { it.kind == k }.takeIf { it > 0 }?.let { PillTabOption<LogKind?>(k, k.label, it) }
                    },
                    selected = filters.kinds.singleOrNull(),
                    onSelect = { vm.updateFilters(filters.copy(kinds = if (it == null) emptySet() else setOf(it))) },
                    scrollable = true,
                )
            }
            if (all != null) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${shown.size} entries" + if (filters.problemsOnly) " · problems only" else "", style = BeamType.Meta, modifier = Modifier.weight(1f))
                        if (filters.activeCount > 0) PillButton("Clear filters", Tones.Red, BeamColors.DangerTint, vm::clearFilters)
                    }
                }
            }
            vm.note?.let { n -> item { Text(n, style = BeamType.Meta.copy(color = BeamColors.Warning), modifier = Modifier.padding(horizontal = 2.dp)) } }
            when {
                all == null -> item { Text("Loading logs…", style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.padding(12.dp)) }
                shown.isEmpty() -> item {
                    EmptyState(
                        "Nothing found",
                        if (vm.hasMore) "Try a wider period, or load older entries below." else "Try a different period or filter.",
                        topPadding = 30.dp,
                    )
                }
            }
            items(shown.take(visible)) { entry ->
                BeamCard(padding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { LogRow(entry, showCustomer = true) { open = entry } }
            }
            if (shown.size > visible) item { SecondaryButton("Show more (${shown.size - visible} more loaded)", { visible += 80 }, bold = true) }
            if (all != null && vm.hasMore) {
                item { SecondaryButton(if (vm.loadingMore) "Loading…" else "Load older entries", vm::loadMore, bold = true) }
            }
            item {
                Text(
                    "Tap an entry for its details. Combines customer events, payments, messages, invoices, tickets, network alerts and announcements.",
                    style = BeamType.Meta.copy(color = BeamColors.TextMuted),
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
            item { BottomSpacer() }
        }
    }

    if (showFilters) LogFilterSheet(filters, shown.size, vm::updateFilters, vm::clearFilters) { showFilters = false }
    open?.let { LogDetailDialog(it, onOpenCustomer = onCustomer) { open = null } }
}

@Composable
private fun LogFilterSheet(filters: LogFilters, count: Int, onChange: (LogFilters) -> Unit, onClear: () -> Unit, onClose: () -> Unit) {
    BeamSheet("Filter logs", onClose, toast = null, ctaLabel = "Show $count entries", onCta = onClose) {
        FilterGroup("Period") {
            LogPeriod.entries.forEach { p -> Chip(p.label, filters.period == p) { onChange(filters.copy(period = p)) } }
        }
        FilterGroup("What happened") {
            LogKind.entries.forEach { k -> Chip(k.label, k in filters.kinds) { onChange(filters.copy(kinds = filters.kinds.toggle(k))) } }
        }
        FilterGroup("Needs attention") {
            Chip("All entries", !filters.problemsOnly) { onChange(filters.copy(problemsOnly = false)) }
            Chip("Problems only", filters.problemsOnly) { onChange(filters.copy(problemsOnly = true)) }
        }
        androidx.compose.material3.Text(
            "Problems are failed or disputed payments, failed messages, customers going offline or suspended, overdue invoices, urgent tickets and open network alerts.",
            style = BeamType.Meta,
        )
        FilterGroup("Order") {
            Chip("Newest first", filters.newestFirst) { onChange(filters.copy(newestFirst = true)) }
            Chip("Oldest first", !filters.newestFirst) { onChange(filters.copy(newestFirst = false)) }
        }
        if (filters.activeCount > 0) SecondaryButton("Clear all filters", onClear, textColor = BeamColors.Danger, bold = true)
    }
}
