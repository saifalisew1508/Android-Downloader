package com.saif.downloader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun BackupScreen(settings: AppSettings, browser: GeckoBrowser) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<LinkBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var includeTabs by remember { mutableStateOf(false) }
    var payload by remember { mutableStateOf<ByteArray?>(null) }

    fun runTask(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                message = "Invalid link or backup limit exceeded. Use a Velox links v1 file up to 2 MB, 5,000 bookmarks and 100 shortcuts."
            } catch (_: Exception) {
                message = "Could not finish. Check the file and storage access."
            } finally {
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val bytes = payload
        payload = null
        if (uri != null && bytes == null) message = "Export interrupted. Choose Export again."
        if (uri != null && bytes != null) runTask {
            withContext(Dispatchers.IO) {
                checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            message = "Backup saved."
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask {
            pending = withContext(Dispatchers.IO) {
                checkNotNull(resolver.openInputStream(uri)).use { readLinks(it) }
            }
        }
    }
    val links = settings.savedLinks()
    val normal = browser.tabs.filterNot { it.privateMode }.mapNotNull { validatedUrl(it.url) }
    Text("${links.bookmarks.size} bookmarks · ${links.shortcuts.size} shortcuts", Modifier.padding(16.dp))
    Text("Save to a trusted folder outside Velox. The text file includes full URLs, which may contain private tokens. It excludes private tabs, history, cookies, passwords and downloaded files.", Modifier.padding(horizontal = 16.dp))
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(includeTabs, { includeTabs = it }, enabled = !busy && normal.isNotEmpty())
        Text("Include open regular tabs as bookmarks (${normal.size})")
    }
    Button(onClick = {
        runTask {
            val snapshot = if (includeTabs) links.copy(bookmarks = (links.bookmarks + normal).distinct()) else links
            payload = withContext(Dispatchers.Default) { snapshot.encode() }
            save.launch("Velox-links.txt")
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text("Export links") }
    OutlinedButton(onClick = {
        runTask { open.launch(arrayOf("text/plain", "application/octet-stream")) }
    }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text("Import links") }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message, Modifier.padding(16.dp))
    pending?.let { incoming ->
        val bookmarks = (incoming.bookmarks - links.bookmarks.toSet()).size
        val shortcuts = (incoming.shortcuts - links.shortcuts.toSet()).size
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Merge saved links?") },
            text = { Text("Add $bookmarks bookmarks and $shortcuts shortcuts. Existing links stay in place. Import only trusted backups. Home shortcuts can load site icons automatically.") },
            confirmButton = {
                TextButton(enabled = bookmarks + shortcuts > 0, onClick = {
                    pending = null
                    runTask {
                        val merged = withContext(Dispatchers.Default) { links.merge(incoming) }
                        settings.mergeLinks(links, merged)
                        message = "Added $bookmarks bookmarks and $shortcuts shortcuts."
                    }
                }) { Text("Merge") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Close") } })
    }
}
