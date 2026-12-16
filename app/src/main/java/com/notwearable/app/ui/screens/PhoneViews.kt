package com.notwearable.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.R
import com.notwearable.app.classic.Phonebook
import com.notwearable.app.dial.DialPad
import com.notwearable.app.dial.OutgoingMessage
import com.notwearable.app.dial.Recipient
import com.notwearable.app.dial.SearchIndex
import com.notwearable.app.dial.DialTarget
import com.notwearable.app.dial.Targets
import com.notwearable.app.dial.quickReplyChoices
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.Spinner
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import com.notwearable.app.ui.theme.isSmallWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the Phone screen is showing besides its list. */
internal sealed interface PhoneView {
    data object Main : PhoneView
    data object Keypad : PhoneView
    data object PickRecipient : PhoneView
    data class Choose(val contact: Phonebook.Contact, val messaging: Boolean) : PhoneView
    data class Compose(val to: Recipient) : PhoneView
    data class Confirm(val to: Recipient, val text: String) : PhoneView
}

/** The keypad and the steps of a new message. [call] dials a number; [show] moves on. */
@Composable
internal fun PhoneViews(view: PhoneView, book: Phonebook, show: (PhoneView) -> Unit, call: (String) -> Unit) {
    BackHandler {
        // Back from the last step only returns to writing while nothing has been sent
        if (view is PhoneView.Confirm && OutgoingMessage.state.value == OutgoingMessage.State.Idle) {
            show(PhoneView.Compose(view.to))
        } else {
            show(PhoneView.Main)
        }
    }
    when (view) {
        PhoneView.Main -> Unit
        PhoneView.Keypad -> KeypadView(
            onCall = call,
            onMessage = { number -> DialPad.forMessage(number)?.let { show(PhoneView.Compose(Recipient(it, it))) } },
            onBack = { show(PhoneView.Main) }
        )
        PhoneView.PickRecipient -> PickRecipientView(book, show)
        is PhoneView.Choose -> {
            val contact = view.contact
            val targets = if (view.messaging) Targets.forMessage(contact.phones, contact.emails)
            else Targets.forCall(contact.phones)
            ChooseTargetView(contact.name, targets, onBack = { show(PhoneView.Main) }) { target ->
                if (view.messaging) {
                    show(PhoneView.Compose(Recipient(contact.name, target.value)))
                } else {
                    show(PhoneView.Main)
                    call(target.value)
                }
            }
        }
        is PhoneView.Compose -> ComposeView(view.to, show)
        is PhoneView.Confirm -> ConfirmView(view.to, view.text, show)
    }
}

// Search

private const val MAX_RESULTS = 40

/** What a search found; [more] when there are further matches than are listed. */
internal data class SearchHits(val contacts: List<Phonebook.Contact>, val more: Boolean)

/** The [contacts] that match [query], worked out off the main thread. Null while it's working. */
@Composable
internal fun rememberSearchHits(contacts: List<Phonebook.Contact>, query: String): SearchHits? {
    val wanted = query.isNotBlank()
    val index by produceState<SearchIndex<Phonebook.Contact>?>(null, contacts, wanted) {
        // Only built once someone searches
        value = if (wanted) withContext(Dispatchers.Default) { SearchIndex(contacts, { it.name }, { it.phones }) } else null
    }
    val hits by produceState<SearchHits?>(null, index, query) {
        val ready = index
        value = if (ready == null || query.isBlank()) null else withContext(Dispatchers.Default) {
            val found = ready.search(query, MAX_RESULTS + 1)
            SearchHits(found.take(MAX_RESULTS), found.size > MAX_RESULTS)
        }
    }
    return hits
}

/** The search button, the contacts (all of them, or what matches), and a note when needed. */
internal fun ScalingLazyListScope.contactItems(
    contacts: List<Phonebook.Contact>,
    query: String,
    hits: SearchHits?,
    book: Phonebook,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onPick: (Phonebook.Contact) -> Unit,
    calls: Boolean = true
) {
    item { CapsuleButton(if (query.isBlank()) "Search" else "Search Again", color = null) { onSearch() } }
    if (query.isNotBlank()) {
        item { Footnote("Results for “$query”") }
        item { CapsuleButton("Clear Search", color = null) { onClear() } }
    }
    val shown = if (query.isBlank()) contacts else hits?.contacts
    if (shown == null) {
        item { Spinner(size = 20.dp) }
        return
    }
    items(shown.size) { i ->
        val contact = shown[i]
        val detail = contact.phones.firstOrNull() ?: contact.emails.firstOrNull() ?: ""
        val others = contact.phones.size - 1
        PersonRow(
            contact.name, if (others > 0) "$detail +$others" else detail, Color.White, book.photoFile(contact), calls
        ) { onPick(contact) }
    }
    if (query.isNotBlank() && shown.isEmpty()) item { Footnote("No contacts match.") }
    if (query.isNotBlank() && hits?.more == true) item { Footnote("Say more of the name to narrow it down.") }
}

// Keypad

@Composable
private fun KeypadView(onCall: (String) -> Unit, onMessage: (String) -> Unit, onBack: () -> Unit) {
    var number by remember { mutableStateOf("") }
    val small = isSmallWatch
    WatchList(null, SystemColors.Green) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (number.isEmpty()) "Number" else DialPad.visible(number),
                    Modifier.weight(1f),
                    color = if (number.isEmpty()) MaterialTheme.colors.onSurfaceVariant else Color.White,
                    style = NumberStyle.copy(
                        fontSize = if (number.length > 10) 18.sp else 24.sp, textDirection = TextDirection.Ltr
                    ),
                    textAlign = TextAlign.Center, maxLines = 1
                )
                if (number.isNotEmpty()) {
                    Key("⌫", "Delete", 34, onLong = { number = "" }) { number = DialPad.backspace(number) }
                }
            }
        }
        DialPad.ROWS.forEach { row ->
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { key ->
                        Key(
                            key.toString(), if (key == '0') "0, hold for +" else null, if (small) 42 else 48,
                            onLong = if (key == '0') ({ number = DialPad.pressZeroLong(number) }) else null
                        ) { number = DialPad.press(number, key) }
                    }
                }
            }
        }
        item {
            CapsuleButton("Call", color = SystemColors.Green, icon = R.drawable.ic_phone, enabled = DialPad.isDialable(number)) {
                onCall(number)
            }
        }
        item {
            CapsuleButton("Message", color = null, enabled = DialPad.forMessage(number) != null) { onMessage(number) }
        }
        item { Footnote("Hold 0 for +.") }
        item { CapsuleButton("Back", color = null) { onBack() } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Key(label: String, description: String?, size: Int, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(SystemColors.Platter)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .semantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = NumberStyle.copy(fontSize = if (size < 40) 16.sp else 21.sp))
    }
}

// Choosing and writing

@Composable
private fun ChooseTargetView(name: String, targets: List<DialTarget>, onBack: () -> Unit, onPick: (DialTarget) -> Unit) {
    WatchList(null, SystemColors.Green) {
        item { Heading(name) }
        item { Footnote("Which one?") }
        items(targets.size) { i ->
            val target = targets[i]
            CapsuleButton(target.label, color = null) { onPick(target) }
        }
        item { CapsuleButton("Back", color = null) { onBack() } }
    }
}

@Composable
private fun PickRecipientView(book: Phonebook, show: (PhoneView) -> Unit) {
    val context = LocalContext.current
    val contacts by book.contacts.collectAsState()
    val reachable = remember(contacts) { contacts.filter { Targets.forMessage(it.phones, it.emails).isNotEmpty() } }
    var query by remember { mutableStateOf("") }
    val hits = rememberSearchHits(reachable, query)
    val search = rememberTextEntry("Name or number") { query = it }
    val type = rememberTextEntry("Number") { typed ->
        val number = DialPad.forMessage(typed)
        // Letters are dropped by cleaning, so a name typed here must not turn into a number
        if (number != null && SearchIndex.looksLikeNumber(typed)) show(PhoneView.Compose(Recipient(number, number)))
        else Toast.makeText(context, "That isn't a number. Use Search for a name.", Toast.LENGTH_LONG).show()
    }
    WatchList("New Message", SystemColors.Green) {
        item { CapsuleButton("Type a Number", color = null) { type() } }
        contactItems(
            reachable, query, hits, book, onSearch = search, onClear = { query = "" }, calls = false,
            onPick = { contact ->
                val targets = Targets.forMessage(contact.phones, contact.emails)
                if (targets.size == 1) show(PhoneView.Compose(Recipient(contact.name, targets[0].value)))
                else show(PhoneView.Choose(contact, messaging = true))
            }
        )
        item { CapsuleButton("Back", color = null) { show(PhoneView.Main) } }
    }
}

@Composable
private fun ComposeView(to: Recipient, show: (PhoneView) -> Unit) {
    val context = LocalContext.current
    val replies = remember { quickReplyChoices(context) }
    fun confirm(text: String) {
        OutgoingMessage.dismiss()
        show(PhoneView.Confirm(to, text))
    }
    val write = rememberTextEntry("Message") { confirm(it) }
    WatchList(null, SystemColors.Green) {
        item { Heading(to.name) }
        to.detail?.let { item { Footnote(it) } }
        item { CapsuleButton("Speak or Type", icon = R.drawable.ic_mic) { write() } }
        item { SectionHeader("Quick Replies") }
        items(replies.size) { i -> CapsuleButton(replies[i], color = null) { confirm(replies[i]) } }
        item { CapsuleButton("Back", color = null) { show(PhoneView.Main) } }
    }
}

/** Shows who and what before anything is sent, then how it went. */
@Composable
private fun ConfirmView(to: Recipient, text: String, show: (PhoneView) -> Unit) {
    val context = LocalContext.current
    val state by OutgoingMessage.state.collectAsState()
    var started by remember(to, text) { mutableStateOf(false) }
    fun send() {
        if (OutgoingMessage.send(context, to, text)) started = true
        else Toast.makeText(context, "The last message is still sending.", Toast.LENGTH_SHORT).show()
    }
    fun leave(next: PhoneView) {
        OutgoingMessage.dismiss()
        show(next)
    }
    WatchList(null, SystemColors.Green) {
        item { Heading(to.name) }
        to.detail?.let { item { Footnote(it) } }
        item { Footnote(text, Color.White) }
        if (!started) {
            item { CapsuleButton("Send", color = SystemColors.Green) { send() } }
            item { CapsuleButton("Cancel", color = null) { leave(PhoneView.Compose(to)) } }
        } else {
            val now = state
            if (now is OutgoingMessage.State.Sending) item { Spinner(size = 24.dp) }
            OutgoingMessage.summary(now)?.let {
                val failed = now is OutgoingMessage.State.NotSent || now is OutgoingMessage.State.Unsure
                item { Footnote(it, if (failed) SystemColors.Orange else Color.White) }
            }
            // Only when it certainly didn't go, so it can't arrive twice
            if (now is OutgoingMessage.State.NotSent) item { CapsuleButton("Send Again", color = null) { send() } }
            if (now !is OutgoingMessage.State.Sending) item { CapsuleButton("Done", color = null) { leave(PhoneView.Main) } }
        }
    }
}

/** A contact's name over a step, in whichever direction it is written. */
@Composable
private fun Heading(name: String) {
    Text(
        name, Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        style = MaterialTheme.typography.title3.copy(textDirection = TextDirection.Content),
        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
    )
}
