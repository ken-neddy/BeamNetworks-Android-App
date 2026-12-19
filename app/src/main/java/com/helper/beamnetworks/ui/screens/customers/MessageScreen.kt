package com.helper.beamnetworks.ui.screens.customers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.helper.beamnetworks.data.AppContainer
import com.helper.beamnetworks.data.api.AnnouncementCreate
import com.helper.beamnetworks.data.api.ApiException
import com.helper.beamnetworks.data.api.apiCall
import com.helper.beamnetworks.ui.components.BeamCard
import com.helper.beamnetworks.ui.components.BottomSpacer
import com.helper.beamnetworks.ui.components.EmptyState
import com.helper.beamnetworks.ui.components.FormField
import com.helper.beamnetworks.ui.components.InitialsAvatar
import com.helper.beamnetworks.ui.components.PrimaryButton
import com.helper.beamnetworks.ui.components.pressable
import com.helper.beamnetworks.ui.navigation.MessageRoute
import com.helper.beamnetworks.ui.navigation.containerViewModel
import com.helper.beamnetworks.ui.theme.BeamColors
import com.helper.beamnetworks.ui.theme.BeamShapes
import com.helper.beamnetworks.ui.theme.BeamType
import com.helper.beamnetworks.util.displayPhone
import kotlinx.coroutines.launch

/** Ready-made messages. `{name}` becomes the customer's first name. */
private val templates = listOf(
    "Payment reminder" to "Hi {name}, this is a friendly reminder that your Beam Networks internet payment is due. Please pay to stay connected. Thank you.",
    "Service restored" to "Hi {name}, your Beam Networks internet is back up. Please restart your router if you are still offline. Sorry for the trouble.",
    "Technician visit" to "Hi {name}, our technician will visit you today. Please make sure someone is home. Thank you, Beam Networks.",
    "Please call us" to "Hi {name}, please call Beam Networks when you are free. Thank you.",
    "Thank you" to "Hi {name}, we have received your payment. Thank you for choosing Beam Networks.",
)

/** Sends one customer a text through Beam's own SMS system, so it also shows in the SMS & email log. */
class MessageViewModel(private val app: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val id = handle.toRoute<MessageRoute>().id
    val customers = app.customers.customers.state
    val toasts = app.toasts

    var busy by mutableStateOf(false)
        private set

    init {
        app.customers.customers.ensureLoaded()
    }

    fun send(identityId: Int, name: String, subject: String, body: String, onDone: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                apiCall { app.api.sendAnnouncement(AnnouncementCreate(subject.trim(), body.trim(), listOf("sms"), "one", identityId)) }
                app.toasts.show("Message sent to $name")
                onDone()
            } catch (e: ApiException) {
                app.toasts.show(e.message ?: "Couldn't send the message")
            } finally {
                busy = false
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MessageScreen(onDone: () -> Unit) {
    val vm = containerViewModel { app, handle -> MessageViewModel(app, handle) }
    val list by vm.customers.collectAsStateWithLifecycle()
    val customer = list.items.firstOrNull { it.id == vm.id }
    var body by rememberSaveable { mutableStateOf("") }
    var subject by rememberSaveable { mutableStateOf("Message from Beam Networks") }

    if (customer == null) {
        EmptyState(if (list.loaded) "Customer not found" else "Loading…", "")
        return
    }
    val firstName = customer.name.substringBefore(' ')
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BeamCard(shape = BeamShapes.CardLarge, padding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InitialsAvatar(customer.name, customer.id, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(customer.name, style = BeamType.RowTitle)
                    Text("SMS to ${displayPhone(customer.phone)}", style = BeamType.Meta)
                }
            }
        }
        BeamCard(shape = BeamShapes.CardLarge, padding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Quick messages", style = BeamType.Label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                templates.forEach { (label, text) ->
                    val filled = text.replace("{name}", firstName)
                    MessageChip(label, selected = body == filled) { body = filled }
                }
            }
            FormField("Message", body, { body = it }, singleLine = false, placeholder = "Type a message, or pick a quick one above")
            Text(
                "${body.length} characters" + if (body.length > 160) " · ${(body.length + 152) / 153} SMS" else " · 1 SMS",
                style = BeamType.Meta,
            )
            FormField("Subject (for the SMS log)", subject, { subject = it })
            Text(
                "Sent as an SMS from Beam's system, so it is recorded in the SMS & email log and on this customer's Logs tab.",
                style = BeamType.Meta,
            )
        }
        val identity = customer.identityId
        if (identity == null) {
            Text("This customer has no messaging identity yet. Try again shortly.", style = BeamType.Small.copy(color = BeamColors.Danger))
        }
        PrimaryButton(
            if (vm.busy) "Sending…" else "Send SMS",
            {
                when {
                    body.isBlank() -> vm.toasts.show("Write a message first")
                    subject.isBlank() -> vm.toasts.show("Add a subject")
                    identity == null -> vm.toasts.show("This customer has no messaging identity yet")
                    else -> vm.send(identity, customer.name, subject, body, onDone)
                }
            },
            enabled = !vm.busy && identity != null,
        )
        BottomSpacer()
    }
}

@Composable
private fun MessageChip(label: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.Text(
        label,
        style = BeamType.PillTab.copy(color = if (selected) androidx.compose.ui.graphics.Color.White else BeamColors.TextSecondary),
        maxLines = 1,
        modifier = Modifier
            .pressable(BeamShapes.Pill, if (selected) BeamColors.Primary else BeamColors.InputFill, if (selected) BeamColors.PrimaryPressed else BeamColors.PressedNeutral, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
