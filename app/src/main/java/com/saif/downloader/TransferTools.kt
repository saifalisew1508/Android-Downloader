package com.saif.downloader

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun TransferTools(
    rows: List<Transfer>, filesOnly: Boolean, engine: DownloadEngine, refresh: () -> Unit,
    snack: SnackbarHostState, search: String, onSearch: (String) -> Unit,
    sort: TransferSort, onSort: (TransferSort) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun applyBatch(ids: List<Long>, resume: Boolean) {
        expanded = false
        busy = true
        scope.launch {
            val failures = try {
                withContext(Dispatchers.IO) {
                    ids.count { id ->
                        ensureActive()
                        try {
                            if (resume) engine.resumeStream(id) else engine.pauseStream(id)
                            false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            true
                        }
                    }
                }
            } finally {
                busy = false
                refresh()
            }
            if (failures > 0) snack.showSnackbar("Could not change $failures transfers. Check their status.")
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        if (searching || search.isNotEmpty()) {
            OutlinedTextField(search, onSearch, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("File name or site") },
                trailingIcon = { IconButton(onClick = { searching = false; onSearch("") }) {
                    Icon(Icons.Default.Close, "Close search")
                } })
        } else {
            Text("${rows.size} items · ${sort.label}", Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Search files") }
        }
        Box {
            IconButton(enabled = !busy, onClick = { expanded = true }) {
                Icon(Icons.Default.MoreVert, "Sort and manage transfers")
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                TransferSort.entries.filterNot { filesOnly && it == TransferSort.SPEED }.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) },
                        trailingIcon = { if (option == sort) Icon(Icons.Default.Check, null) },
                        onClick = { onSort(option); expanded = false })
                }
                if (!filesOnly) {
                    HorizontalDivider()
                    val running = rows.batchIds(false)
                    val paused = rows.batchIds(true)
                    DropdownMenuItem(text = { Text("Pause matching (${running.size})") },
                        enabled = running.isNotEmpty(), onClick = { applyBatch(running, false) })
                    DropdownMenuItem(text = { Text("Resume matching (${paused.size})") },
                        enabled = paused.isNotEmpty(), onClick = { applyBatch(paused, true) })
                }
            }
        }
    }
}
