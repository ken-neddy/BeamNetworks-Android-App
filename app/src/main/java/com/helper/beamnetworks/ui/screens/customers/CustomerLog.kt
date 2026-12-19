package com.helper.beamnetworks.ui.screens.customers

import com.helper.beamnetworks.data.Ticket
import com.helper.beamnetworks.data.api.ActivityEventDto
import com.helper.beamnetworks.data.api.AnnouncementDto
import com.helper.beamnetworks.data.api.CreditNoteDto
import com.helper.beamnetworks.data.api.InvoiceFullDto
import com.helper.beamnetworks.data.api.MonitoringAlertDto
import com.helper.beamnetworks.data.api.NotificationLogDto
import com.helper.beamnetworks.data.api.PaymentRecordDto
import com.helper.beamnetworks.util.displayPhone
import com.helper.beamnetworks.util.ksh
import com.helper.beamnetworks.util.kshShort
import com.helper.beamnetworks.util.mpesaPhone
import com.helper.beamnetworks.util.parseDateTime
import com.helper.beamnetworks.util.parseMoney
import java.time.Duration
import java.time.ZonedDateTime

/** The groups the log pages can be narrowed to. */
enum class LogKind(val label: String) {
    Payment("Payments"), Connection("Online & offline"), Account("Account"), Message("Messages"), Billing("Billing"), Ticket("Tickets"),
    Alert("Network alerts"), Announcement("Announcements")
}

/**
 * One line of history. [type] is the activity type for connection and account events.
 * [problem] marks things that need attention (failed payments or messages, offline, suspended,
 * overdue invoices, open alerts). [facts] and [body] fill the details pop-up.
 */
data class LogEntry(
    val time: ZonedDateTime?,
    val kind: LogKind,
    val type: String,
    val title: String,
    val detail: String?,
    val customer: String? = null,
    val customerId: Int? = null,
    val problem: Boolean = false,
    val facts: List<Pair<String, String>> = emptyList(),
    val body: String? = null,
)

object CustomerLogs {
    private val connectionTypes = setOf("online", "offline")

    /**
     * Everything known as a single list, newest first. Any source may be empty. [identityToCustomer]
     * lets tickets (which only carry a customer identity) link to their customer.
     */
    fun build(
        activity: List<ActivityEventDto>,
        payments: List<PaymentRecordDto>,
        messages: List<NotificationLogDto>,
        invoices: List<InvoiceFullDto>,
        credits: List<CreditNoteDto>,
        tickets: List<Ticket>,
        alerts: List<MonitoringAlertDto> = emptyList(),
        announcements: List<AnnouncementDto> = emptyList(),
        identityToCustomer: Map<Int, Int> = emptyMap(),
    ): List<LogEntry> {
        val entries = buildList {
            // Payments come from the payment records (they also show prompts and failures), so the
            // activity feed's own payment lines are left out
            activity.filter { it.type != "payment" }.forEach { add(event(it)) }
            payments.forEach { add(payment(it)) }
            messages.forEach { add(message(it)) }
            invoices.forEach { add(invoice(it)) }
            credits.forEach { add(credit(it)) }
            tickets.forEach { add(ticket(it, identityToCustomer)) }
            alerts.forEach { add(alert(it)) }
            announcements.forEach { add(announcement(it)) }
        }
        return entries.sortedByDescending { it.time?.toInstant() }
    }

    private fun event(e: ActivityEventDto): LogEntry {
        val time = parseDateTime(e.timestamp)
        val title = e.title?.ifBlank { null } ?: prettify(e.type)
        return LogEntry(
            time = time,
            kind = if (e.type in connectionTypes) LogKind.Connection else LogKind.Account,
            type = e.type,
            title = title,
            detail = e.detail?.ifBlank { null },
            customer = e.customerName?.ifBlank { null },
            customerId = e.customerId,
            problem = e.type == "offline" || e.type == "suspended",
            facts = listOfNotNull("Event" to prettify(e.type), e.customerName?.ifBlank { null }?.let { "Customer" to it }),
            body = e.detail?.ifBlank { null },
        )
    }

    private fun payment(p: PaymentRecordDto): LogEntry {
        val amount = kshShort(parseMoney(p.amount))
        val title = when (p.status) {
            "confirmed" -> "Payment received: $amount"
            "pending" -> "M-Pesa prompt sent: $amount, waiting for the customer"
            "failed" -> "Payment failed: $amount"
            "refunded" -> "Payment refunded: $amount"
            "refund_pending" -> "Refund in progress: $amount"
            "disputed" -> "Payment disputed: $amount"
            else -> "Payment ${prettify(p.status).lowercase()}: $amount"
        }
        val method = when (p.method) {
            "mpesa" -> "M-Pesa"
            "cash" -> "Cash"
            "card" -> "Card"
            else -> p.method?.let(::prettify)
        }
        val receipt = p.mpesaTransactionId?.ifBlank { null } ?: p.reference?.ifBlank { null }
        val detail = listOfNotNull(
            method,
            mpesaPhone(p.mpesaPhone)?.let(::displayPhone),
            receipt,
            p.recordedByName?.ifBlank { null }?.let { "by $it" },
            p.failureReason?.ifBlank { null },
        ).joinToString(" · ").ifBlank { null }
        val confirmed = parseDateTime(p.confirmedAt)
        return LogEntry(
            time = confirmed ?: parseDateTime(p.createdAt),
            kind = LogKind.Payment,
            type = "payment",
            title = title,
            detail = detail,
            customer = p.customerName?.ifBlank { null },
            customerId = p.pppoeCustomer,
            problem = p.status in setOf("failed", "disputed", "refund_pending"),
            facts = listOfNotNull(
                "Amount" to ksh(parseMoney(p.amount)),
                "Status" to prettify(p.status),
                method?.let { "Method" to it },
                mpesaPhone(p.mpesaPhone)?.let { "M-Pesa phone" to displayPhone(it) },
                receipt?.let { "Receipt / reference" to it },
                p.recordedByName?.ifBlank { null }?.let { "Recorded by" to it },
                p.customerName?.ifBlank { null }?.let { "Customer" to it },
                p.customerType?.ifBlank { null }?.let { "Customer type" to prettify(it) },
                parseDateTime(p.createdAt)?.let { "Started" to fullTime(it) },
                confirmed?.let { "Confirmed" to fullTime(it) },
                parseDateTime(p.refundedAt)?.let { "Refunded" to fullTime(it) },
                p.failureReason?.ifBlank { null }?.let { "Why it failed" to it },
                "Payment number" to p.id.toString(),
            ),
            body = p.note?.ifBlank { null },
        )
    }

    private fun message(m: NotificationLogDto): LogEntry {
        val channel = if (m.channel.equals("email", true)) "Email" else "SMS"
        val state = when (m.status) {
            "delivered" -> "delivered"
            "sent" -> "sent"
            "queued" -> "queued"
            "failed", "bounced" -> "failed"
            "suppressed" -> "not sent"
            else -> m.status
        }
        val problem = m.status in setOf("failed", "bounced", "suppressed")
        val reason = m.errorMessage?.ifBlank { null }.takeIf { problem }
        val text = m.body.trim().ifBlank { null }
        val detail = listOfNotNull(reason, text?.let { if (it.length > 160) it.take(160) + "…" else it }).joinToString("\n").ifBlank { null }
        val time = parseDateTime(m.sentAt) ?: parseDateTime(m.createdAt)
        return LogEntry(
            time = time,
            kind = LogKind.Message,
            type = channel.lowercase(),
            title = "$channel $state: ${prettify(m.eventType.ifBlank { m.category ?: "message" })}",
            detail = detail,
            customer = m.customerName?.ifBlank { null },
            customerId = m.pppoeCustomer,
            problem = problem,
            facts = listOfNotNull(
                "Channel" to channel,
                "Status" to prettify(m.status),
                "Sent for" to prettify(m.eventType.ifBlank { m.category ?: "message" }),
                m.recipient.ifBlank { null }?.let { "Sent to" to it },
                m.customerName?.ifBlank { null }?.let { "Customer" to it },
                parseDateTime(m.createdAt)?.let { "Queued" to fullTime(it) },
                parseDateTime(m.sentAt)?.let { "Sent" to fullTime(it) },
                m.retryCount.takeIf { it > 0 }?.let { "Retries" to it.toString() },
                reason?.let { "Error" to it },
            ),
            body = text,
        )
    }

    private fun invoice(i: InvoiceFullDto): LogEntry {
        val status = when (i.status) {
            "paid" -> "paid"
            "overdue" -> "overdue"
            "sent" -> "sent to customer"
            "draft" -> "draft"
            "waived" -> "waived"
            "cancelled" -> "cancelled"
            else -> i.status
        }
        val number = i.invoiceNumber.ifBlank { "#${i.id}" }
        return LogEntry(
            time = parseDateTime(i.createdAt),
            kind = LogKind.Billing,
            type = "invoice",
            title = "Invoice $number: ${kshShort(parseMoney(i.total))}",
            detail = listOfNotNull(status.ifBlank { null }, i.lineItems.firstOrNull()?.description?.ifBlank { null }, i.dueDate?.let { "due $it" }).joinToString(" · ").ifBlank { null },
            customer = i.customerName?.ifBlank { null },
            customerId = i.customer,
            problem = i.status == "overdue",
            facts = listOfNotNull(
                "Invoice" to number,
                "Status" to prettify(i.status),
                "Total" to ksh(parseMoney(i.total)),
                i.amountPaid?.let { "Paid" to ksh(parseMoney(it)) },
                i.amountDue?.let { "Still due" to ksh(parseMoney(it)) },
                i.dueDate?.let { "Due date" to it },
                i.periodStart?.let { start -> "Period" to listOfNotNull(start, i.periodEnd).joinToString(" to ") },
                i.customerName?.ifBlank { null }?.let { "Customer" to it },
            ),
            body = i.lineItems.map { it.description }.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null },
        )
    }

    private fun credit(c: CreditNoteDto) = LogEntry(
        time = parseDateTime(c.createdAt),
        kind = LogKind.Billing,
        type = "credit",
        title = "Credit of ${kshShort(parseMoney(c.amount))} added",
        detail = c.reason.ifBlank { null },
        customerId = c.customer,
        facts = listOfNotNull("Amount" to ksh(parseMoney(c.amount)), c.remaining?.let { "Left to use" to ksh(parseMoney(it)) }),
        body = c.reason.ifBlank { null },
    )

    private fun ticket(t: Ticket, identityToCustomer: Map<Int, Int>) = LogEntry(
        time = t.created,
        kind = LogKind.Ticket,
        type = "ticket",
        title = "Ticket ${t.number}: ${t.subject}",
        detail = "${t.status.name}${if (t.high) " · high priority" else ""}",
        customer = t.customerName.ifBlank { null },
        customerId = t.identityId?.let(identityToCustomer::get),
        problem = t.high && t.status.isOpen,
        facts = listOfNotNull(
            "Ticket" to t.number,
            "Status" to t.status.name,
            "Priority" to prettify(t.priority),
            t.slaStatus?.ifBlank { null }?.let { "SLA" to prettify(it) },
            t.customerName.ifBlank { null }?.let { "Customer" to it },
        ),
        body = t.description.ifBlank { null },
    )

    private fun alert(a: MonitoringAlertDto) = LogEntry(
        time = parseDateTime(a.createdAt),
        kind = LogKind.Alert,
        type = "alert",
        title = a.title.ifBlank { "Network alert" },
        detail = listOfNotNull(a.deviceName?.ifBlank { null }, a.networkName?.ifBlank { null }, prettify(a.state)).joinToString(" · "),
        problem = a.state == "open",
        facts = listOfNotNull(
            "Severity" to prettify(a.severity),
            "State" to prettify(a.state),
            a.deviceName?.ifBlank { null }?.let { "Device" to it },
            a.networkName?.ifBlank { null }?.let { "Network" to it },
        ),
        body = a.message.ifBlank { null },
    )

    private fun announcement(a: AnnouncementDto) = LogEntry(
        time = parseDateTime(a.createdAt),
        kind = LogKind.Announcement,
        type = "announcement",
        title = "Announcement: ${a.subject.ifBlank { "No subject" }}",
        detail = listOfNotNull(prettify(a.status), "${a.recipientCount} recipients").joinToString(" · "),
        customer = a.customerName?.ifBlank { null },
        problem = a.status in setOf("failed"),
        facts = listOfNotNull(
            "Status" to prettify(a.status),
            "Sent to" to (a.customerName?.ifBlank { null } ?: prettify(a.target)),
            "Recipients" to a.recipientCount.toString(),
            "SMS sent" to a.smsCount.toString(),
        ),
        body = a.body.ifBlank { null },
    )

    /** "payment_received" becomes "Payment received". */
    fun prettify(text: String): String = text.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercase() }

    /** "Fri 18 Dec 2026, 14:30:05". */
    fun fullTime(time: ZonedDateTime): String = time.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", java.util.Locale.ENGLISH))
}

/** How far back the activity page looks. */
enum class LogPeriod(val label: String, val hours: Long?) {
    Hour("Last hour", 1), Day("Last 24 hours", 24), Week("Last 7 days", 24 * 7), Month("Last 30 days", 24 * 30), All("Everything loaded", null)
}

/** Everything the activity page can be narrowed by. An empty [kinds] set means every type. */
data class LogFilters(
    val period: LogPeriod = LogPeriod.Week,
    val kinds: Set<LogKind> = emptySet(),
    val problemsOnly: Boolean = false,
    val query: String = "",
    val newestFirst: Boolean = true,
) {
    /** How many things are being filtered on (the search box and sort order don't count). */
    val activeCount: Int get() = listOf(period != LogPeriod.Week, kinds.isNotEmpty(), problemsOnly).count { it }

    fun apply(entries: List<LogEntry>, now: ZonedDateTime = ZonedDateTime.now()): List<LogEntry> {
        val since = period.hours?.let { now.minus(Duration.ofHours(it)) }
        val q = query.trim()
        val kept = entries.filter { e ->
            (kinds.isEmpty() || e.kind in kinds) &&
                (!problemsOnly || e.problem) &&
                (since == null || (e.time != null && !e.time.isBefore(since))) &&
                (q.isEmpty() || listOfNotNull(e.title, e.detail, e.customer, e.body).any { it.contains(q, ignoreCase = true) } ||
                    e.facts.any { it.second.contains(q, ignoreCase = true) })
        }
        return if (newestFirst) kept else kept.reversed()
    }
}

/** Human summary used by the popup's "Copy details". */
fun LogEntry.asText(): String = buildString {
    appendLine(title)
    time?.let { appendLine(CustomerLogs.fullTime(it)) }
    customer?.let { appendLine("Customer: $it") }
    facts.forEach { (label, value) -> appendLine("$label: $value") }
    body?.let { appendLine(); append(it) }
}.trim()

