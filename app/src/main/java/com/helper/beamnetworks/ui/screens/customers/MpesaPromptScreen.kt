package com.helper.beamnetworks.ui.screens.customers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.helper.beamnetworks.data.AppContainer
import com.helper.beamnetworks.data.PayerPhones
import com.helper.beamnetworks.data.api.ApiException
import com.helper.beamnetworks.data.api.PayInitiateRequest
import com.helper.beamnetworks.data.api.PayPageDto
import com.helper.beamnetworks.data.api.apiCall
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.BottomSpacer
import com.helper.beamnetworks.ui.components.DropdownField
import com.helper.beamnetworks.ui.components.EmptyState
import com.helper.beamnetworks.ui.components.FormField
import com.helper.beamnetworks.ui.components.InfoRow
import com.helper.beamnetworks.ui.components.InitialsAvatar
import com.helper.beamnetworks.ui.components.SecondaryButton
import com.helper.beamnetworks.ui.components.Tag
import com.helper.beamnetworks.ui.navigation.MpesaPromptRoute
import com.helper.beamnetworks.ui.navigation.containerViewModel
import com.helper.beamnetworks.ui.screens.registers.ConfirmDialog
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.ui.theme.Tones
import com.helper.beamnetworks.util.displayPhone
import com.helper.beamnetworks.util.ksh
import com.helper.beamnetworks.util.moneyString
import com.helper.beamnetworks.util.mpesaPhone
import com.helper.beamnetworks.util.parseMoney
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where a prompt is: nothing sent yet, waiting for the customer's PIN, or finished. */
enum class PromptState { Idle, Sending, Waiting, Paid, Failed, Unknown }

/**
 * Sends an M-Pesa STK prompt to a PPPoE customer through their pay link (the same request the
 * customer's own pay page makes). The amount is whatever the pay page asks for; staff only
 * choose the phone.
 */
class MpesaPromptViewModel(private val app: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val id = handle.toRoute<MpesaPromptRoute>().id
    val toasts = app.toasts

    val customers = app.customers.customers.state
    private val customer get() = customers.value.items.firstOrNull { it.id == id }

    var page by mutableStateOf<PayPageDto?>(null)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    /** Saved numbers as 254XXXXXXXXX, newest first. */
    var phones by mutableStateOf(app.payerPhones.get(id))
        private set
    var phone by mutableStateOf("")
    var state by mutableStateOf(PromptState.Idle)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var sentTo by mutableStateOf<String?>(null)
        private set

    private var token: String? = null
    private var poll: Job? = null

    init {
        app.customers.customers.ensureLoaded()
        load()
    }

    fun load() {
        loadError = null
        viewModelScope.launch {
            try {
                val link = apiCall { app.api.payLink(id) }.link
                val t = payToken(link) ?: throw ApiException("This customer has no pay link yet.")
                token = t
                page = apiCall { app.api.payPage(t) }
            } catch (e: ApiException) {
                loadError = e.message
            }
            // Numbers they've paid from, including payments made on the web portal and pay link
            val paidFrom = runCatching {
                apiCall { app.api.paymentRecords(customerType = "pppoe", customer = id, pageSize = 100) }.results
            }.getOrNull().orEmpty().sortedByDescending { it.createdAt }.map { it.mpesaPhone }
            val registered = customer?.phone ?: runCatching { apiCall { app.api.customer(id) }.phone }.getOrNull()
            app.payerPhones.remember(id, paidFrom)
            phones = PayerPhones.merge(listOf(registered), app.payerPhones.get(id))
            if (phone.isBlank()) phone = phones.firstOrNull()?.let(::displayPhone) ?: registered.orEmpty()
        }
    }

    /** Fixed amount for the prompt: what the pay page asks for (amount due, or one plan period). */
    val amount: Double? get() = page?.suggestedAmount?.let(::parseMoney)?.takeIf { it > 0 }

    fun send() {
        val t = token ?: return
        val number = mpesaPhone(phone)
        val value = amount
        when {
            number == null -> toasts.show("Enter a Safaricom number, e.g. 0712 345 678")
            value == null -> toasts.show("There's no amount to collect")
            state == PromptState.Sending || state == PromptState.Waiting -> Unit
            else -> {
                state = PromptState.Sending
                message = null
                viewModelScope.launch {
                    try {
                        val result = apiCall { app.api.initiatePayment(t, PayInitiateRequest(moneyString(value), number)) }
                        app.payerPhones.remember(id, listOf(number))
                        phones = PayerPhones.merge(listOf(number), phones)
                        sentTo = number
                        val checkout = result.checkoutRequestId
                        if (checkout.isNullOrBlank()) {
                            state = PromptState.Unknown
                            message = result.detail ?: "Prompt sent."
                        } else {
                            state = PromptState.Waiting
                            message = result.detail ?: "Prompt sent."
                            watch(t, checkout)
                        }
                    } catch (e: ApiException) {
                        state = PromptState.Failed
                        message = e.message
                    }
                }
            }
        }
    }

    fun reset() {
        poll?.cancel()
        state = PromptState.Idle
        message = null
    }

    /** Polls the payment for up to three minutes. */
    private fun watch(token: String, checkout: String) {
        poll?.cancel()
        poll = viewModelScope.launch {
            repeat(36) {
                delay(5_000)
                val s = runCatching { apiCall { app.api.payStatus(token, checkout) } }.getOrNull() ?: return@repeat
                when {
                    s.paid || s.status == "confirmed" -> {
                        state = PromptState.Paid
                        message = "Paid ${s.amount?.let { ksh(parseMoney(it)) } ?: ""}".trim()
                        app.customers.customers.refreshAsync()
                        app.payments.payments.refreshAsync()
                        return@launch
                    }
                    s.status == "failed" || s.status == "cancelled" -> {
                        state = PromptState.Failed
                        message = "The customer cancelled, or the payment failed."
                        return@launch
                    }
                }
            }
            state = PromptState.Unknown
            message = "No answer yet. The payment will still show on the customer's account if they complete it."
        }
    }

    companion object {
        /** The last path segment of the pay link (`…/p/{code}` or `…/pay/{token}`). */
        fun payToken(link: String): String? =
            link.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() && !it.contains(':') }
    }
}

@Composable
fun MpesaPromptScreen(onDone: () -> Unit) {
    val vm = containerViewModel { app, handle -> MpesaPromptViewModel(app, handle) }
    val list by vm.customers.collectAsStateWithLifecycle()
    val customer = list.items.firstOrNull { it.id == vm.id }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val page = vm.page

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BeamCard(shape = BeamShapes.CardLarge, padding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InitialsAvatar(customer?.name ?: page?.customerName ?: "?", vm.id, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(customer?.name ?: page?.customerName ?: "Customer", style = BeamType.RowTitle)
                    Text(listOfNotNull(page?.planName ?: customer?.planName, customer?.accountCode).joinToString(" · "), style = BeamType.Meta)
                }
            }
        }

        val error = vm.loadError
        if (page == null) {
            if (error != null) EmptyState("Can't prompt this customer", error, actionLabel = "Try again", onAction = vm::load, topPadding = 30.dp)
            else Text("Loading…", style = BeamType.Small.copy(color = BeamColors.TextMuted), modifier = Modifier.padding(8.dp))
            return@Column
        }

        // Amount: fixed, shown as a locked field
        BeamCard(shape = BeamShapes.CardLarge, padding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Amount", style = BeamType.Label)
            Text(vm.amount?.let(::ksh) ?: "Nothing to pay", style = BeamType.Hero)
            Text(
                when {
                    parseMoney(page.dueBalance) > 0 -> "Amount due on the account. It can't be changed here."
                    else -> "One ${page.planCycle?.ifBlank { null } ?: "plan"} period of ${page.planName ?: "their plan"}. It can't be changed here."
                },
                style = BeamType.Meta,
            )
            val rows = listOfNotNull(
                page.dueBalance?.let { "Owing" to ksh(parseMoney(it)) },
                page.creditBalance?.takeIf { parseMoney(it) > 0 }?.let { "Credit" to ksh(parseMoney(it)) },
            )
            rows.forEachIndexed { i, (l, v) -> InfoRow(l, v, showDivider = i < rows.lastIndex) }
        }

        BeamCard(shape = BeamShapes.CardLarge, padding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FormField("M-Pesa number", vm.phone, { vm.phone = it.filter { c -> c.isDigit() || c == '+' || c == ' ' }.take(16) }, keyboardType = KeyboardType.Phone, placeholder = "0712 345 678")
            if (vm.phones.isNotEmpty()) {
                val registered = mpesaPhone(customer?.phone)
                val labels = vm.phones.map { p -> displayPhone(p) + if (p == registered) "  ·  account phone" else "  ·  paid before" }
                DropdownField(
                    "Numbers they've paid with (${vm.phones.size})",
                    labels.getOrNull(vm.phones.indexOf(mpesaPhone(vm.phone))) ?: "Choose a saved number",
                    labels,
                    { label -> vm.phones.getOrNull(labels.indexOf(label))?.let { vm.phone = displayPhone(it) } },
                )
            }
            Text("The customer gets a prompt on this phone and enters their M-Pesa PIN. Numbers used here are saved for next time.", style = BeamType.Meta)
        }

        if (!page.canPay) {
            Text("Online payment isn't available for this account right now.", style = BeamType.Small.copy(color = BeamColors.Danger))
        }

        when (vm.state) {
            PromptState.Idle, PromptState.Sending -> GreenButton(
                if (vm.state == PromptState.Sending) "Sending…" else "Send M-Pesa prompt",
                { if (mpesaPhone(vm.phone) == null) vm.send() else confirm = true },
                enabled = page.canPay && vm.amount != null && vm.state == PromptState.Idle,
                height = 52.dp,
            )
            else -> PromptStatus(vm, onDone)
        }
        BottomSpacer()
    }

    if (confirm) {
        ConfirmDialog(
            "Send M-Pesa prompt?",
            "${vm.amount?.let(::ksh)} to ${displayPhone(vm.phone)}. The customer will be asked for their M-Pesa PIN.",
            "Send prompt",
            onConfirm = { confirm = false; vm.send() },
            onDismiss = { confirm = false },
            danger = false,
        )
    }
}

@Composable
private fun PromptStatus(vm: MpesaPromptViewModel, onDone: () -> Unit) {
    val (label, tone) = when (vm.state) {
        PromptState.Waiting -> "Waiting for PIN" to Tones.Orange
        PromptState.Paid -> "Paid" to Tones.Green
        PromptState.Failed -> "Not paid" to Tones.Red
        else -> "Sent" to Tones.Blue
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(BeamColors.Surface, BeamShapes.CardLarge)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tag(label, tone, large = true)
            vm.sentTo?.let { Text(displayPhone(it), style = BeamType.Meta) }
        }
        vm.message?.let { Text(it, style = BeamType.Body) }
        if (vm.state == PromptState.Waiting) Text("Checking every few seconds…", style = BeamType.Meta)
        when (vm.state) {
            PromptState.Paid -> GreenButton("Done", onDone, height = 48.dp)
            PromptState.Waiting -> Unit
            else -> SecondaryButton("Send another prompt", vm::reset, bold = true)
        }
    }
}
