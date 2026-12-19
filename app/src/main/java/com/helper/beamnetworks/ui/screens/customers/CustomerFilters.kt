package com.helper.beamnetworks.ui.screens.customers

import com.helper.beamnetworks.data.Customer
import com.helper.beamnetworks.data.CustomerStatus
import java.time.ZonedDateTime

enum class ConnectionFilter(val label: String) { Any("Any"), Online("Online"), Offline("Offline") }

enum class BalanceFilter(val label: String) { Any("Any"), Owing("Owing"), Credit("In credit"), Settled("Settled") }

enum class PinFilter(val label: String) { Any("Any"), With("Has a map pin"), Without("No map pin") }

/** How long an offline customer has been gone. */
enum class SeenFilter(val label: String, val days: Long) {
    Any("Any", 0), Never("Never seen", 0), Over1("1+ day", 1), Over7("7+ days", 7), Over30("30+ days", 30)
}

enum class CustomerSort(val label: String) {
    Default("Default"), Name("Name A–Z"), MostOwed("Most owed"), MostCredit("Most credit"), SeenRecently("Seen recently"), OfflineLongest("Offline longest")
}

/**
 * Everything the customer list can be narrowed by. An empty set or [Any] means "don't filter on
 * this". The tabs on the list are just ready-made values of this class (see [CustomerFilter]).
 */
data class CustomerFilters(
    val connection: ConnectionFilter = ConnectionFilter.Any,
    val statuses: Set<CustomerStatus> = emptySet(),
    val plans: Set<String> = emptySet(),
    val networks: Set<String> = emptySet(),
    val balance: BalanceFilter = BalanceFilter.Any,
    val pin: PinFilter = PinFilter.Any,
    val seen: SeenFilter = SeenFilter.Any,
    val sort: CustomerSort = CustomerSort.Default,
) {
    /** How many things are being filtered on (sorting doesn't count). */
    val activeCount: Int
        get() = listOf(
            connection != ConnectionFilter.Any,
            statuses.isNotEmpty(),
            plans.isNotEmpty(),
            networks.isNotEmpty(),
            balance != BalanceFilter.Any,
            pin != PinFilter.Any,
            seen != SeenFilter.Any,
        ).count { it }

    val isActive: Boolean get() = activeCount > 0

    /** The same filters without the sort order, for comparing with a tab's shortcut. */
    fun withoutSort(): CustomerFilters = copy(sort = CustomerSort.Default)

    fun matches(c: Customer, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
        if (connection == ConnectionFilter.Online && !c.online) return false
        if (connection == ConnectionFilter.Offline && c.online) return false
        if (statuses.isNotEmpty() && c.status !in statuses) return false
        if (plans.isNotEmpty() && c.planName !in plans) return false
        if (networks.isNotEmpty() && (c.networkName ?: "") !in networks) return false
        when (balance) {
            BalanceFilter.Any -> Unit
            BalanceFilter.Owing -> if (!c.owing) return false
            BalanceFilter.Credit -> if (c.amountDue >= -0.005) return false
            BalanceFilter.Settled -> if (c.amountDue > 0.005 || c.amountDue < -0.005) return false
        }
        val hasPin = c.latitude != null && c.longitude != null && !(c.latitude == 0.0 && c.longitude == 0.0)
        if (pin == PinFilter.With && !hasPin) return false
        if (pin == PinFilter.Without && hasPin) return false
        when (seen) {
            SeenFilter.Any -> Unit
            SeenFilter.Never -> if (c.online || c.lastSeen != null) return false
            else -> {
                val seenAt = c.lastSeen
                if (c.online || seenAt == null || !seenAt.isBefore(now.minusDays(seen.days))) return false
            }
        }
        return true
    }

    fun apply(customers: List<Customer>, now: ZonedDateTime = ZonedDateTime.now()): List<Customer> {
        val kept = customers.filter { matches(it, now) }
        return when (sort) {
            CustomerSort.Default -> kept
            CustomerSort.Name -> kept.sortedBy { it.name.lowercase() }
            CustomerSort.MostOwed -> kept.sortedByDescending { it.amountDue }
            CustomerSort.MostCredit -> kept.sortedBy { it.amountDue }
            CustomerSort.SeenRecently -> kept.sortedWith(compareByDescending<Customer> { it.online }.thenByDescending { it.lastSeen })
            CustomerSort.OfflineLongest -> kept.filter { !it.online }.sortedWith(compareBy(nullsFirst()) { it.lastSeen }) + kept.filter { it.online }
        }
    }
}

/** The tabs: each is a shortcut that sets the filters below. */
enum class CustomerFilter(val key: String, val label: String, val filters: CustomerFilters) {
    All("all", "All", CustomerFilters()),
    Online("online", "Online", CustomerFilters(connection = ConnectionFilter.Online)),
    Offline("offline", "Offline", CustomerFilters(connection = ConnectionFilter.Offline)),
    Active("active", "Active", CustomerFilters(statuses = setOf(CustomerStatus.Active))),
    ActiveOffline("active_offline", "Active & offline", CustomerFilters(connection = ConnectionFilter.Offline, statuses = setOf(CustomerStatus.Active))),
    Suspended("suspended", "Suspended", CustomerFilters(statuses = setOf(CustomerStatus.Suspended))),
    Owing("owing", "Owing", CustomerFilters(balance = BalanceFilter.Owing));

    companion object {
        fun from(key: String?) = entries.firstOrNull { it.key == key } ?: Online

        /** The tab that exactly matches [filters] (ignoring sort order), or null for a custom mix. */
        fun matching(filters: CustomerFilters): CustomerFilter? = entries.firstOrNull { it.filters == filters.withoutSort() }
    }
}
