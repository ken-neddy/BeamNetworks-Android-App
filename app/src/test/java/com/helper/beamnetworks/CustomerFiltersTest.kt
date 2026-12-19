package com.helper.beamnetworks

import com.helper.beamnetworks.data.Customer
import com.helper.beamnetworks.data.CustomerStatus
import com.helper.beamnetworks.ui.screens.customers.BalanceFilter
import com.helper.beamnetworks.ui.screens.customers.ConnectionFilter
import com.helper.beamnetworks.ui.screens.customers.CustomerFilter
import com.helper.beamnetworks.ui.screens.customers.CustomerFilters
import com.helper.beamnetworks.ui.screens.customers.CustomerSort
import com.helper.beamnetworks.ui.screens.customers.PinFilter
import com.helper.beamnetworks.ui.screens.customers.SeenFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CustomerFiltersTest {
    private val now = ZonedDateTime.of(2026, 12, 19, 12, 0, 0, 0, ZoneId.of("Africa/Nairobi"))

    private fun customer(
        id: Int,
        name: String = "C$id",
        status: CustomerStatus = CustomerStatus.Active,
        online: Boolean = false,
        due: Double = 0.0,
        plan: String = "Home 5",
        network: String? = "Main",
        seen: ZonedDateTime? = null,
        lat: Double? = null,
    ) = Customer(
        id = id, name = name, phone = "0700000000", email = null, planId = 1, planName = plan, networkName = network,
        pppoeUser = null, accountCode = null, status = status, amountDue = due, lastSeen = seen, online = online,
        identityId = null, location = "", latitude = lat, longitude = lat,
    )

    private val all = listOf(
        customer(1, online = true, seen = now),
        customer(2, due = 500.0, seen = now.minusHours(5)),
        customer(3, status = CustomerStatus.Suspended, due = 1200.0, seen = now.minusDays(10), plan = "Home 10"),
        customer(4, due = -300.0, seen = now.minusDays(40), network = "East", lat = -1.2),
        customer(5),
    )

    private fun ids(filters: CustomerFilters) = filters.apply(all, now).map { it.id }

    @Test
    fun tabsAreShortcutsForFilters() {
        assertEquals(listOf(1), ids(CustomerFilter.Online.filters))
        assertEquals(listOf(2, 3, 4, 5), ids(CustomerFilter.Offline.filters))
        assertEquals(listOf(2, 4, 5), ids(CustomerFilter.ActiveOffline.filters))
        assertEquals(listOf(3), ids(CustomerFilter.Suspended.filters))
        assertEquals(listOf(2, 3), ids(CustomerFilter.Owing.filters))
        assertEquals(5, ids(CustomerFilter.All.filters).size)
    }

    @Test
    fun aTabIsSelectedOnlyWhenTheFiltersMatchItExactly() {
        assertEquals(CustomerFilter.Offline, CustomerFilter.matching(CustomerFilter.Offline.filters))
        assertEquals(CustomerFilter.Offline, CustomerFilter.matching(CustomerFilter.Offline.filters.copy(sort = CustomerSort.Name)))
        assertNull(CustomerFilter.matching(CustomerFilter.Offline.filters.copy(pin = PinFilter.With)))
    }

    @Test
    fun filtersCombine() {
        val f = CustomerFilters(connection = ConnectionFilter.Offline, plans = setOf("Home 5"), balance = BalanceFilter.Owing)
        assertEquals(listOf(2), ids(f))
        assertEquals(3, f.activeCount)
        assertTrue(f.isActive)
        assertFalse(CustomerFilters(sort = CustomerSort.Name).isActive)
    }

    @Test
    fun balanceNetworkPinAndSeenFilters() {
        assertEquals(listOf(4), ids(CustomerFilters(balance = BalanceFilter.Credit)))
        assertEquals(listOf(1, 5), ids(CustomerFilters(balance = BalanceFilter.Settled)))
        assertEquals(listOf(4), ids(CustomerFilters(networks = setOf("East"))))
        assertEquals(listOf(4), ids(CustomerFilters(pin = PinFilter.With)))
        assertEquals(listOf(5), ids(CustomerFilters(seen = SeenFilter.Never)))
        assertEquals(listOf(3, 4), ids(CustomerFilters(seen = SeenFilter.Over7)))
        assertEquals(listOf(4), ids(CustomerFilters(seen = SeenFilter.Over30)))
    }

    @Test
    fun sortingOrdersTheResults() {
        assertEquals(listOf(3, 2, 1, 5, 4), ids(CustomerFilters(sort = CustomerSort.MostOwed)))
        assertEquals(listOf(4), ids(CustomerFilters(sort = CustomerSort.MostCredit)).take(1))
        assertEquals(listOf(1, 2, 3, 4, 5), ids(CustomerFilters(sort = CustomerSort.Name)))
        // Offline longest: never seen first, then oldest sighting, online last
        assertEquals(listOf(5, 4, 3, 2, 1), ids(CustomerFilters(sort = CustomerSort.OfflineLongest)))
    }
}
