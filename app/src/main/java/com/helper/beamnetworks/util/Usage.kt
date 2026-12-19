package com.helper.beamnetworks.util

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Time windows for the customer usage chart. Ranges of a day or less are built from the
 * customer's sessions ([bucketMinutes] per bar); longer ones use the API's daily series.
 */
enum class UsageRange(val label: String, val minutes: Long, val bucketMinutes: Long, val days: Int = 0) {
    Min10("Last 10 minutes", 10, 1),
    Min30("Last 30 minutes", 30, 2),
    Hour1("Last hour", 60, 5),
    Hour3("Last 3 hours", 180, 15),
    Hour6("Last 6 hours", 360, 30),
    Hour12("Last 12 hours", 720, 60),
    Hour24("Last 24 hours", 1440, 60),
    Day3("Last 3 days", 0, 0, 3),
    Day7("Last 7 days", 0, 0, 7),
    Day14("Last 14 days", 0, 0, 14),
    Day30("Last 30 days", 0, 0, 30);

    val daily: Boolean get() = days > 0

    companion object {
        fun fromLabel(label: String) = entries.firstOrNull { it.label == label } ?: Day30
    }
}

/** One connection session: [down]/[up] are the bytes the customer downloaded/uploaded. */
data class SessionSpan(val start: Instant, val end: Instant, val down: Long, val up: Long, val ip: String? = null) {
    val total: Long get() = down + up
}

/**
 * One bar of the chart, covering [start, end). [down]/[up] are null for daily bars when no
 * session started that day could be matched (the daily series only has totals).
 */
data class UsageBar(
    val start: Instant,
    val end: Instant,
    val bytes: Long,
    val down: Long?,
    val up: Long?,
    /** Sessions overlapping this bar (sub-day) or started this day (daily). */
    val sessions: Int,
    /** Minutes the customer was connected during this bar. */
    val connectedMinutes: Long,
    val ips: List<String> = emptyList(),
)

object UsageBuckets {
    /**
     * Spreads each session's bytes evenly across its lifetime and adds up the share that falls in
     * each bar. The router only reports running totals per session, so this is an estimate: a
     * burst inside a long session shows up as an even rate.
     */
    fun fromSessions(sessions: List<SessionSpan>, range: UsageRange, now: Instant): List<UsageBar> {
        require(!range.daily)
        val bucket = Duration.ofMinutes(range.bucketMinutes)
        val count = (range.minutes / range.bucketMinutes).toInt()
        // Bars end at the current bucket boundary so they stay put between refreshes
        val lastEnd = Instant.ofEpochSecond(ceilTo(now.epochSecond, bucket.seconds))
        val firstStart = lastEnd.minus(bucket.multipliedBy(count.toLong()))
        return (0 until count).map { i ->
            val start = firstStart.plus(bucket.multipliedBy(i.toLong()))
            val end = start.plus(bucket)
            var down = 0.0
            var up = 0.0
            var overlapping = 0
            var connected = 0L
            val ips = mutableListOf<String>()
            sessions.forEach { s ->
                val sEnd = if (s.end.isAfter(now)) now else s.end
                val from = maxOf(s.start, start)
                val to = minOf(sEnd, end)
                val life = Duration.between(s.start, sEnd).seconds
                val share = when {
                    life <= 0 -> if (!s.start.isBefore(start) && s.start.isBefore(end)) 1.0 else 0.0
                    to.isAfter(from) -> Duration.between(from, to).seconds.toDouble() / life
                    else -> 0.0
                }
                val touches = to.isAfter(from) || share > 0
                if (touches) {
                    overlapping++
                    connected += Duration.between(from, maxOf(from, to)).seconds
                    s.ip?.let { if (it !in ips) ips += it }
                }
                down += s.down * share
                up += s.up * share
            }
            UsageBar(start, end, (down + up).toLong(), down.toLong(), up.toLong(), overlapping, connected / 60, ips)
        }
    }

    /**
     * Daily bars from the API's 30-day series (`date`, `bytes`), trimmed to the range. The API
     * groups traffic by the day a session started, so the down/up split and the session count
     * come from sessions started that day.
     */
    fun fromDaily(points: List<Pair<LocalDate, Long>>, sessions: List<SessionSpan>, range: UsageRange, zone: ZoneId): List<UsageBar> {
        require(range.daily)
        return points.sortedBy { it.first }.takeLast(range.days).map { (day, total) ->
            val start = day.atStartOfDay(zone).toInstant()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant()
            val started = sessions.filter { !it.start.isBefore(start) && it.start.isBefore(end) }
            val split = started.takeIf { it.isNotEmpty() && it.sumOf { s -> s.total } > 0 }
            UsageBar(
                start = start,
                end = end,
                bytes = total,
                down = split?.sumOf { it.down },
                up = split?.sumOf { it.up },
                sessions = started.size,
                connectedMinutes = started.sumOf { Duration.between(it.start, minOf(it.end, end)).toMinutes().coerceAtLeast(0) },
                ips = started.mapNotNull { it.ip }.distinct(),
            )
        }
    }

    private fun ceilTo(value: Long, step: Long): Long = if (value % step == 0L) value else (value / step + 1) * step
}
