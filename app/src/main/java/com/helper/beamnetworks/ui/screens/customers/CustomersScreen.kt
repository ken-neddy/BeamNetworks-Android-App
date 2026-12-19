package com.helper.beamnetworks.ui.screens.customers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.helper.beamnetworks.data.AppContainer
import com.helper.beamnetworks.data.Customer
import com.helper.beamnetworks.data.CustomerStatus
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.BeamSheet
import com.helper.beamnetworks.ui.components.BottomSpacer
import com.helper.beamnetworks.ui.components.EmptyState
import com.helper.beamnetworks.ui.components.InitialsAvatar
import com.helper.beamnetworks.ui.components.InputBox
import com.helper.beamnetworks.ui.components.PillButton
import com.helper.beamnetworks.ui.components.PillTabOption
import com.helper.beamnetworks.ui.components.PillTabs
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.components.Tag
import com.helper.beamnetworks.ui.components.pressable
import com.helper.beamnetworks.ui.icons.BeamIcons
import com.helper.beamnetworks.ui.navigation.containerViewModel
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.ui.theme.TonePair
import com.helper.beamnetworks.ui.theme.Tones
import com.helper.beamnetworks.util.ksh
import com.helper.beamnetworks.util.normalizePhone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

fun CustomerStatus.tone(): TonePair = when (this) {
    CustomerStatus.Active -> Tones.Green
    CustomerStatus.Suspended -> Tones.Red
    CustomerStatus.Overdue -> Tones.Orange
    CustomerStatus.Paused, CustomerStatus.Archived -> Tones.Neutral
}

data class CustomersUi(
    val filters: CustomerFilters = CustomerFilter.Online.filters,
    /** The tab whose shortcut matches the filters exactly; null when they are a custom mix. */
    val tab: CustomerFilter? = CustomerFilter.Online,
    val query: String = "",
    val counts: Map<CustomerFilter, Int> = emptyMap(),
    val list: List<Customer> = emptyList(),
    val total: Int = 0,
    val plans: List<Pair<String, Int>> = emptyList(),
    val networks: List<Pair<String, Int>> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

class CustomersViewModel(private val app: AppContainer, handle: SavedStateHandle) : ViewModel() {
    private val filters = MutableStateFlow(CustomerFilter.from(handle.get<String>("filter")).filters)
    private val query = MutableStateFlow("")

    val ui = combine(app.customers.customers.state, filters, query) { state, filters, query ->
        val q = query.trim()
        val digits = normalizePhone(q)
        val items = state.items
        CustomersUi(
            filters = filters,
            tab = CustomerFilter.matching(filters),
            query = query,
            counts = CustomerFilter.entries.associateWith { f -> items.count { f.filters.matches(it) } },
            list = filters.apply(items).filter { c ->
                q.isEmpty() || c.name.contains(q, true) || (c.pppoeUser?.contains(q, true) == true) ||
                    (digits.length >= 3 && normalizePhone(c.phone).contains(digits))
            },
            total = items.size,
            plans = items.groupingBy { it.planName }.eachCount().toList().sortedBy { it.first.lowercase() },
            networks = items.mapNotNull { it.networkName?.ifBlank { null } }.groupingBy { it }.eachCount().toList().sortedBy { it.first.lowercase() },
            loading = state.loading,
            loaded = state.loaded,
            error = state.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CustomersUi(filters = filters.value, tab = CustomerFilter.matching(filters.value)))

    init {
        app.customers.customers.ensureLoaded()
    }

    /** A tab replaces every filter, so it is a clean shortcut. The sort order is kept. */
    fun selectTab(value: CustomerFilter) {
        filters.update { value.filters.copy(sort = it.sort) }
    }

    fun setFilters(value: CustomerFilters) {
        filters.value = value
    }

    fun clearFilters() {
        filters.update { CustomerFilters(sort = it.sort) }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun refresh() = app.customers.customers.refreshAsync()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomersScreen(filterKey: String?, onOpen: (Int) -> Unit) {
    val vm = containerViewModel(key = "customers") { app, handle -> CustomersViewModel(app, handle) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var showFilters by rememberSaveable { mutableStateOf(false) }
    // A new filter from the dashboard replaces the current one
    LaunchedEffect(filterKey) { if (filterKey != null) vm.selectTab(CustomerFilter.from(filterKey)) }

    PullToRefreshBox(isRefreshing = ui.loading && ui.loaded, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        InputBox(
                            value = ui.query,
                            onValueChange = vm::setQuery,
                            placeholder = "Search name, phone or username",
                            height = 46.dp,
                            fill = BeamColors.Surface,
                            shape = BeamShapes.Button,
                            leadingIcon = BeamIcons.Search,
                        )
                    }
                    FilterButton(ui.filters.activeCount) { showFilters = true }
                }
            }
            item {
                PillTabs(
                    options = CustomerFilter.entries.map { PillTabOption<CustomerFilter?>(it, it.label, ui.counts[it] ?: 0) },
                    selected = ui.tab,
                    onSelect = { it?.let(vm::selectTab) },
                    scrollable = true,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (ui.filters.isActive || ui.query.isNotBlank() || ui.filters.sort != CustomerSort.Default) {
                item {
                    Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${ui.list.size} of ${ui.total} customers" + if (ui.filters.sort != CustomerSort.Default) " · ${ui.filters.sort.label}" else "",
                            style = BeamType.Meta,
                            modifier = Modifier.weight(1f),
                        )
                        if (ui.filters.isActive) PillButton("Clear filters", Tones.Red, BeamColors.DangerTint, vm::clearFilters)
                    }
                }
            }
            if (ui.error != null && ui.list.isEmpty()) {
                item { EmptyState("Couldn't load customers", ui.error!!, actionLabel = "Try again", onAction = vm::refresh, topPadding = 40.dp) }
            } else if (!ui.loaded) {
                item { Text("Loading customers…", style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.padding(12.dp)) }
            } else if (ui.list.isEmpty()) {
                item {
                    EmptyState(
                        "No customers found",
                        "Try a different name, phone or filter",
                        topPadding = 40.dp,
                        actionLabel = if (ui.filters.isActive) "Clear filters" else null,
                        onAction = if (ui.filters.isActive) vm::clearFilters else null,
                    )
                }
            }
            items(ui.list, key = { it.id }) { customer -> CustomerRow(customer) { onOpen(customer.id) } }
            item { BottomSpacer() }
        }
    }

    if (showFilters) FilterSheet(ui, vm::setFilters, vm::clearFilters) { showFilters = false }
}

/** Opens the filter sheet. Red with a count while any filter (including a tab) is active. */
@Composable
internal fun FilterButton(activeCount: Int, onClick: () -> Unit) {
    val active = activeCount > 0
    Box(
        Modifier
            .size(46.dp)
            .pressable(BeamShapes.Button, if (active) BeamColors.Danger else BeamColors.Surface, if (active) BeamColors.DangerSolid else BeamColors.PressedNeutral, onClick = onClick)
            .semantics { contentDescription = if (active) "Filters, $activeCount active" else "Filters" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(BeamIcons.Filter, contentDescription = null, tint = if (active) Color.White else BeamColors.Ink, modifier = Modifier.size(20.dp))
        if (active) {
            Text(
                activeCount.toString(),
                style = BeamType.Tag.copy(color = BeamColors.Danger),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .background(Color.White, CircleShape)
                    .padding(horizontal = 5.dp),
            )
        }
    }
}

@Composable
private fun FilterSheet(ui: CustomersUi, onChange: (CustomerFilters) -> Unit, onClear: () -> Unit, onClose: () -> Unit) {
    val f = ui.filters
    BeamSheet("Filter customers", onClose, toast = null, ctaLabel = "Show ${ui.list.size} customers", onCta = onClose) {
        Text("The tabs above are shortcuts for these filters. Pick anything here to narrow the list further.", style = BeamType.Meta)
        FilterGroup("Connection") {
            ConnectionFilter.entries.forEach { c -> Chip(c.label, f.connection == c) { onChange(f.copy(connection = c)) } }
        }
        FilterGroup("Account status") {
            listOf(CustomerStatus.Active, CustomerStatus.Overdue, CustomerStatus.Suspended, CustomerStatus.Paused).forEach { s ->
                Chip(s.label, s in f.statuses) { onChange(f.copy(statuses = f.statuses.toggle(s))) }
            }
        }
        FilterGroup("Balance") {
            BalanceFilter.entries.forEach { b -> Chip(b.label, f.balance == b) { onChange(f.copy(balance = b)) } }
        }
        if (ui.plans.size > 1) {
            FilterGroup("Plan") {
                ui.plans.forEach { (plan, count) ->
                    Chip("${plan.ifBlank { "No plan" }} · $count", plan in f.plans) { onChange(f.copy(plans = f.plans.toggle(plan))) }
                }
            }
        }
        if (ui.networks.size > 1) {
            FilterGroup("Network") {
                ui.networks.forEach { (network, count) -> Chip("$network · $count", network in f.networks) { onChange(f.copy(networks = f.networks.toggle(network))) } }
            }
        }
        FilterGroup("Offline for") {
            SeenFilter.entries.forEach { s -> Chip(s.label, f.seen == s) { onChange(f.copy(seen = s)) } }
        }
        FilterGroup("Map pin") {
            PinFilter.entries.forEach { p -> Chip(p.label, f.pin == p) { onChange(f.copy(pin = p)) } }
        }
        FilterGroup("Sort by") {
            CustomerSort.entries.forEach { s -> Chip(s.label, f.sort == s) { onChange(f.copy(sort = s)) } }
        }
        if (f.isActive) SecondaryButton("Clear all filters", onClear, textColor = BeamColors.Danger, bold = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterGroup(title: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = BeamType.Label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
    }
}

@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = BeamType.PillTab.copy(color = if (selected) Color.White else BeamColors.TextSecondary),
        maxLines = 1,
        modifier = Modifier
            .semantics { this.selected = selected }
            .pressable(BeamShapes.Pill, if (selected) BeamColors.Primary else BeamColors.InputFill, if (selected) BeamColors.PrimaryPressed else BeamColors.PressedNeutral, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

internal fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item

@Composable
private fun CustomerRow(customer: Customer, onClick: () -> Unit) {
    BeamCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InitialsAvatar(customer.name, customer.id, 42.dp, online = customer.online)
            Column(Modifier.weight(1f)) {
                Text(customer.name, style = BeamType.RowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(customer.planName.ifBlank { null }, customer.pppoeUser ?: customer.phone).joinToString(" · "),
                    style = BeamType.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Tag(customer.status.label, customer.status.tone())
                Text(
                    ksh(customer.displayBalance),
                    style = BeamType.Amount.copy(color = if (customer.owing) BeamColors.Danger else BeamColors.Ink),
                )
            }
        }
    }
}
