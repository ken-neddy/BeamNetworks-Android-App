package com.helper.beamnetworks

import com.helper.beamnetworks.data.api.ActivityEventDto
import com.helper.beamnetworks.data.api.CreditNoteDto
import com.helper.beamnetworks.data.api.NotificationLogDto
import com.helper.beamnetworks.data.api.PaymentRecordDto
import com.helper.beamnetworks.ui.screens.customers.CustomerLogs
import com.helper.beamnetworks.ui.screens.customers.LogKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerLogsTest {
    @Test
    fun mergesEverySourceNewestFirstAndSkipsActivityPayments() {
        val logs = CustomerLogs.build(
            activity = listOf(
                ActivityEventDto(type = "offline", timestamp = "2026-12-18T08:00:00+03:00", title = "Went offline"),
                ActivityEventDto(type = "payment", timestamp = "2026-12-18T09:00:00+03:00", title = "Payment"),
                ActivityEventDto(type = "suspended", timestamp = "2026-12-17T08:00:00+03:00"),
            ),
            payments = listOf(
                PaymentRecordDto(id = 1, status = "confirmed", amount = "1500.00", method = "mpesa", mpesaPhone = "254712345678", mpesaTransactionId = "QGH7XYZ", confirmedAt = "2026-12-18T10:00:00+03:00"),
                PaymentRecordDto(id = 2, status = "pending", amount = "1500.00", method = "mpesa", createdAt = "2026-12-18T09:30:00+03:00"),
            ),
            messages = listOf(
                NotificationLogDto(id = 5, eventType = "payment_received", channel = "sms", status = "delivered", body = "Thank you", sentAt = "2026-12-18T10:01:00+03:00"),
                NotificationLogDto(id = 6, eventType = "pay_reminder", channel = "sms", status = "failed", errorMessage = "No credit", createdAt = "2026-12-16T08:00:00+03:00"),
            ),
            invoices = emptyList(),
            credits = listOf(CreditNoteDto(id = 3, amount = "200", reason = "Outage", createdAt = "2026-12-15T08:00:00+03:00")),
            tickets = emptyList(),
        )
        assertEquals(7, logs.size)
        assertEquals(listOf(LogKind.Message, LogKind.Payment, LogKind.Payment, LogKind.Connection, LogKind.Account, LogKind.Message, LogKind.Billing), logs.map { it.kind })
        assertEquals("Payment received: Ksh 1,500", logs[1].title)
        assertEquals("M-Pesa · 0712 345 678 · QGH7XYZ", logs[1].detail)
        assertTrue(logs[2].title.startsWith("M-Pesa prompt sent"))
        assertEquals("SMS delivered: Payment received", logs[0].title)
        assertEquals("SMS failed: Pay reminder", logs[5].title)
        assertEquals("No credit", logs[5].detail)
    }
}

class LogFiltersTest {
    private val now = java.time.ZonedDateTime.of(2026, 12, 19, 12, 0, 0, 0, java.time.ZoneId.of("Africa/Nairobi"))

    private fun entry(hoursAgo: Long, kind: LogKind, title: String, customer: String? = null, problem: Boolean = false) =
        com.helper.beamnetworks.ui.screens.customers.LogEntry(now.minusHours(hoursAgo), kind, "x", title, null, customer = customer, problem = problem)

    private val all = listOf(
        entry(0, LogKind.Payment, "Payment received: Ksh 1,500", "Jane Wanjiru"),
        entry(5, LogKind.Connection, "Went offline", "Peter Otieno", problem = true),
        entry(30, LogKind.Message, "SMS failed: Pay reminder", "Jane Wanjiru", problem = true),
        entry(24 * 10, LogKind.Billing, "Invoice INV-1: Ksh 2,000", "Peter Otieno"),
    )

    @Test
    fun periodKindProblemAndSearchFiltersCombine() {
        fun f(period: com.helper.beamnetworks.ui.screens.customers.LogPeriod = com.helper.beamnetworks.ui.screens.customers.LogPeriod.Week, kinds: Set<LogKind> = emptySet(), problemsOnly: Boolean = false, query: String = "", newestFirst: Boolean = true) =
            com.helper.beamnetworks.ui.screens.customers.LogFilters(period, kinds, problemsOnly, query, newestFirst)
        assertEquals(3, f().apply(all, now).size) // default 7 days drops the 10-day-old invoice
        assertEquals(4, f(period = com.helper.beamnetworks.ui.screens.customers.LogPeriod.All).apply(all, now).size)
        assertEquals(1, f(kinds = setOf(LogKind.Payment)).apply(all, now).size)
        assertEquals(2, f(problemsOnly = true).apply(all, now).size)
        assertEquals(2, f(query = "jane").apply(all, now).size)
        assertEquals(1, f(query = "jane", problemsOnly = true).apply(all, now).size)
        assertEquals("Payment received: Ksh 1,500", f().apply(all, now).first().title)
        assertEquals("SMS failed: Pay reminder", f(newestFirst = false).apply(all, now).first().title)
    }
}
