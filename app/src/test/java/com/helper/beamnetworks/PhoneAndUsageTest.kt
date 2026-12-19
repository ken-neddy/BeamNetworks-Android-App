package com.helper.beamnetworks

import com.helper.beamnetworks.data.PayerPhones
import com.helper.beamnetworks.ui.screens.customers.MpesaPromptViewModel
import com.helper.beamnetworks.util.SessionSpan
import com.helper.beamnetworks.util.UsageBuckets
import com.helper.beamnetworks.util.UsageRange
import com.helper.beamnetworks.util.dialablePhone
import com.helper.beamnetworks.util.displayPhone
import com.helper.beamnetworks.util.mpesaPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PhoneAndUsageTest {
    @Test
    fun dialablePhoneAddsPlusToCountryCode() {
        assertEquals("+254712345678", dialablePhone("254712345678"))
        assertEquals("+254712345678", dialablePhone("+254 712 345 678"))
        assertEquals("0712345678", dialablePhone("0712345678"))
        assertEquals("+254712345678", dialablePhone("712345678"))
        assertEquals("+254110000000", dialablePhone("254110000000"))
        assertEquals("1234", dialablePhone("1234"))
    }

    @Test
    fun mpesaPhoneNormalisesAndRejectsMasked() {
        assertEquals("254712345678", mpesaPhone("0712 345 678"))
        assertEquals("254112345678", mpesaPhone("+254-112-345-678"))
        assertEquals("254712345678", mpesaPhone("254712345678"))
        assertNull(mpesaPhone("2547****678"))
        assertNull(mpesaPhone("a3f9c0e1d2"))
        assertNull(mpesaPhone("020123456"))
        assertNull(mpesaPhone(null))
        assertEquals("0712 345 678", displayPhone("254712345678"))
    }

    @Test
    fun payerPhonesMergeNewestFirstWithoutRepeats() {
        val merged = PayerPhones.merge(listOf("0722000111", null, "2547****11"), listOf("254712345678", "254722000111"))
        assertEquals(listOf("254722000111", "254712345678"), merged)
    }

    @Test
    fun payTokenIsTheLastPathSegment() {
        assertEquals("AbC123", MpesaPromptViewModel.payToken("https://billing.beamnetworks.co.ke/p/AbC123"))
        assertEquals("tok", MpesaPromptViewModel.payToken("https://x.co/pay/tok/?utm=1"))
        assertNull(MpesaPromptViewModel.payToken(""))
    }

    @Test
    fun sessionBytesAreSpreadAcrossBuckets() {
        val now = Instant.parse("2026-12-18T10:00:00Z")
        // 10 minutes, 1 MB down and 100 KB up, exactly the last 10 minutes
        val s = SessionSpan(now.minusSeconds(600), now, down = 1_000_000, up = 100_000, ip = "10.0.0.5")
        val bars = UsageBuckets.fromSessions(listOf(s), UsageRange.Min10, now)
        assertEquals(10, bars.size)
        assertEquals(now, bars.last().end)
        bars.forEach {
            assertEquals(110_000, it.bytes)
            assertEquals(1, it.sessions)
            assertEquals(listOf("10.0.0.5"), it.ips)
        }
    }

    @Test
    fun sessionsOutsideTheRangeAreIgnored() {
        val now = Instant.parse("2026-12-18T10:00:00Z")
        val old = SessionSpan(now.minusSeconds(7200), now.minusSeconds(3600), down = 5_000, up = 0)
        val bars = UsageBuckets.fromSessions(listOf(old), UsageRange.Min30, now)
        assertEquals(15, bars.size)
        assertEquals(0, bars.sumOf { it.bytes })
    }

    @Test
    fun dailyBarsKeepTheRangeAndSplitFromSessions() {
        val zone = ZoneId.of("Africa/Nairobi")
        val today = LocalDate.of(2026, 12, 18)
        val points = (0 until 30).map { today.minusDays(it.toLong()) to 1_000L * it }
        val start = today.atStartOfDay(zone).toInstant().plusSeconds(3600)
        val spans = listOf(SessionSpan(start, start.plusSeconds(1800), down = 700, up = 300))
        val bars = UsageBuckets.fromDaily(points, spans, UsageRange.Day7, zone)
        assertEquals(7, bars.size)
        assertEquals(0L, bars.last().bytes)
        assertEquals(700L, bars.last().down)
        assertEquals(1, bars.last().sessions)
        assertEquals(30, bars.last().connectedMinutes)
        assertNull(bars.first().down)
    }
}
