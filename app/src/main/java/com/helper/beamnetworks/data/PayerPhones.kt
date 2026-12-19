package com.helper.beamnetworks.data

import android.content.Context
import com.helper.beamnetworks.util.mpesaPhone

/**
 * The phone numbers each PPPoE customer has paid from, kept on this phone so the M-Pesa prompt
 * can offer them. Filled from the customer's payment records (which include payments made on the
 * web portal and pay link) and from every prompt sent from the app. Numbers are stored as
 * 254XXXXXXXXX, most recent first.
 */
class PayerPhones(context: Context) {
    private val prefs = context.getSharedPreferences("payer_phones", Context.MODE_PRIVATE)

    fun get(customerId: Int): List<String> =
        prefs.getString(key(customerId), null)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    /** Adds [phones] (any format; invalid or masked ones are skipped), newest first. */
    fun remember(customerId: Int, phones: List<String?>) {
        val merged = merge(phones, get(customerId))
        prefs.edit().putString(key(customerId), merged.joinToString(",")).apply()
    }

    fun clear() = prefs.edit().clear().apply()

    private fun key(customerId: Int) = "c$customerId"

    companion object {
        /** [newest] first, then [existing]; valid Kenyan numbers only, no repeats, at most 20. */
        fun merge(newest: List<String?>, existing: List<String>): List<String> =
            (newest.mapNotNull { mpesaPhone(it) } + existing.mapNotNull { mpesaPhone(it) }).distinct().take(20)
    }
}
