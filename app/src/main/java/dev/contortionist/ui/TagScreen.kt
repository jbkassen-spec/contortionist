package dev.contortionist.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.contortionist.nfc.Step
import dev.contortionist.nfc.Sticker
import dev.contortionist.nfc.TagContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class NfcPower { MISSING, OFF, ON }

/** What will be written to the next tag, if anything. */
data class PendingWrite(val title: String, val overwrite: Boolean = false, val problem: String? = null)

data class TagState(
    val power: NfcPower = NfcPower.ON,
    val stickers: List<Sticker> = emptyList(),
    val lastRead: TagContent? = null,
    val pending: PendingWrite? = null,
)

interface TagActions {
    fun save(sticker: Sticker)
    fun delete(sticker: Sticker)
    fun write(sticker: Sticker)
    fun test(sticker: Sticker)
    fun copyLastRead()
    fun setOverwrite(on: Boolean)
    fun cancelWrite()
    fun openNfcSettings()
}

@Composable
fun TagScreen(state: TagState, actions: TagActions) {
    var editing by remember { mutableStateOf<Sticker?>(null) }
    editing?.let { sticker ->
        BackHandler { editing = null }
        StickerEditor(sticker, isNew = state.stickers.none { it.id == sticker.id }, onCancel = { editing = null },
            onSave = { actions.save(it); editing = null }, onDelete = { actions.delete(it); editing = null })
        return
    }
    state.pending?.let { WriteDialog(it, actions) }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading("Stickers that do things", when (state.power) {
                NfcPower.ON -> "Hold any NFC tag to the back of your phone to read it."
                NfcPower.OFF -> "NFC is switched off."
                NfcPower.MISSING -> "This phone has no NFC, so it cannot read or write tags."
            })
            if (state.power == NfcPower.OFF) OutlinedButton(actions::openNfcSettings) { Text("Open NFC settings") }
        }
        state.lastRead?.let { item { ReadTag(it, actions) } }
        items(state.stickers, key = { it.id }) { sticker ->
            Panel(Modifier.animateItem(), onClick = { editing = sticker }) {
                Text(sticker.name, style = MaterialTheme.typography.titleMedium)
                Text(sticker.steps.joinToString("\n") { it.label }, style = MaterialTheme.typography.bodyMedium, color = Mist)
                Row {
                    TextButton({ actions.write(sticker) }, enabled = state.power == NfcPower.ON) { Text("Write to a tag") }
                    TextButton({ actions.test(sticker) }) { Text("Try it now") }
                }
            }
        }
        item {
            Pill("New sticker", Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                editing = Sticker(Sticker.newId(), "", emptyList())
            }
        }
    }
}

@Composable
private fun ReadTag(tag: TagContent, actions: TagActions) = Panel {
    Text("Last tag", style = MaterialTheme.typography.titleMedium, color = Snow)
    val records = tag.records
    if (records.isEmpty()) Text(if (tag.capacity == null) "No readable data on this tag." else "This tag is empty.")
    records.forEach { Text(it) }
    val details = listOfNotNull(
        "Serial ${tag.serial}", tag.technologies.joinToString(", "),
        tag.writable?.let { if (it) "Can be changed" else "Locked" },
    )
    Text(details.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = Mist)
    if (tag.capacity != null && tag.capacity > 0) {
        val used = tag.message?.byteArrayLength ?: 0
        Level(used.toFloat() / tag.capacity)
        Text("$used of ${tag.capacity} bytes used", style = MaterialTheme.typography.bodySmall, color = Mist)
    }
    if (records.isNotEmpty()) TextButton(actions::copyLastRead) { Text("Copy data to another tag") }
}

@Composable
private fun WriteDialog(pending: PendingWrite, actions: TagActions) = AlertDialog(
    onDismissRequest = actions::cancelWrite,
    title = { Text(pending.title) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Hold the tag to the back of your phone.")
            if (pending.problem != null) Text(pending.problem, color = Coral)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Replace existing data", Modifier.weight(1f))
                Switch(pending.overwrite, actions::setOverwrite)
            }
        }
    },
    confirmButton = { TextButton(actions::cancelWrite) { Text("Cancel") } },
)

@Composable
private fun StickerEditor(
    start: Sticker, isNew: Boolean, onCancel: () -> Unit, onSave: (Sticker) -> Unit, onDelete: (Sticker) -> Unit,
) {
    var name by remember { mutableStateOf(start.name) }
    var steps by remember { mutableStateOf(start.steps) }
    var adding by remember { mutableStateOf<String?>(null) }
    val add = { step: Step -> steps = steps + step; adding = null }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading(if (isNew) "New sticker" else "Edit sticker")
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name, such as Front door") }, singleLine = true)
        }
        itemsIndexed(steps) { index, step ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(step.label, Modifier.weight(1f))
                    IconButton({ steps = steps.filterIndexed { at, _ -> at != index } }) {
                        Icon(Icons.Rounded.Close, "Remove ${step.label}")
                    }
                }
            }
        }
        item {
            Text("When I tap it, also", Modifier.padding(top = 8.dp), color = Mist)
            Choice("Open an app") { adding = "app" }
            Choice("Open a web page") { adding = "url" }
            Choice("Send a web request, for smart lights and plugs") { adding = "web" }
            Choice("Resume music") { add(Step.PlayMusic) }
            Choice("Switch the torch on or off") { add(Step.Torch) }
            Choice("Lock my PC") { add(Step.LockPc) }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Pill("Save", enabled = name.isNotBlank() && steps.isNotEmpty()) { onSave(start.copy(name = name.trim(), steps = steps)) }
                TextButton(onCancel) { Text("Cancel") }
                if (!isNew) TextButton({ onDelete(start) }) { Text("Delete", color = Coral) }
            }
        }
    }
    when (adding) {
        "app" -> AppPicker({ adding = null }, add)
        "url" -> WebDialog(isRequest = false, { adding = null }, add)
        "web" -> WebDialog(isRequest = true, { adding = null }, add)
    }
}

@Composable
private fun Choice(text: String, onClick: () -> Unit) =
    Key(Modifier.fillMaxWidth().padding(top = 8.dp), onClick) {
        Text(text, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp))
    }

@Composable
private fun WebDialog(isRequest: Boolean, onCancel: () -> Unit, onAdd: (Step) -> Unit) {
    var url by remember { mutableStateOf("") }
    var post by remember { mutableStateOf(isRequest) }
    var body by remember { mutableStateOf("") }
    val address = Step.webAddress(url)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (isRequest) "Web request" else "Web page") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    url, { url = it }, label = { Text("Address") }, singleLine = true,
                    placeholder = { Text(if (isRequest) "http://192.168.1.50/api/webhook/lights" else "example.com") },
                    isError = url.isNotBlank() && address == null,
                )
                if (isRequest) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use POST", Modifier.weight(1f))
                        Switch(post, { post = it })
                    }
                    if (post) OutlinedTextField(body, { body = it }, label = { Text("Data to send, optional") })
                }
            }
        },
        confirmButton = {
            TextButton({
                onAdd(if (isRequest) Step.WebRequest(address!!, post, if (post) body else "") else Step.OpenUrl(address!!))
            }, enabled = address != null) { Text("Add") }
        },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun AppPicker(onCancel: () -> Unit, onAdd: (Step) -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<Step.OpenApp>?>(null) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { installedApps(context) } }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Open which app?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (apps == null) item { Text("Loading your apps") }
                items(apps.orEmpty(), key = { it.packageName }) { app ->
                    Text(app.appName, Modifier.fillMaxWidth().clickable { onAdd(app) }.padding(vertical = 14.dp))
                }
            }
        },
        confirmButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

private fun installedApps(context: Context): List<Step.OpenApp> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return context.packageManager.queryIntentActivities(launcher, 0)
        .map { Step.OpenApp(it.activityInfo.packageName, it.loadLabel(context.packageManager).toString()) }
        .distinctBy { it.packageName }.filter { it.packageName != context.packageName }.sortedBy { it.appName.lowercase() }
}
