package com.saif.downloader

import android.app.DownloadManager
import java.net.URI

internal enum class TransferSort(val label: String) {
    DEFAULT("Default order"), NAME("Name A–Z"), SIZE("Largest first"), SPEED("Fastest first")
}

internal fun List<Transfer>.matchingTransfers(
    search: String, status: String, kind: String, sort: TransferSort
): List<Transfer> {
    val term = search.trim()
    val matches = filter { row ->
        val visible = when (status) {
            "Active" -> row.active
            "Queued" -> row.status == DownloadManager.STATUS_PENDING
            "Paused" -> row.status == DownloadManager.STATUS_PAUSED
            "Completed" -> row.complete
            "Failed" -> row.failed
            else -> true
        }
        visible && (kind == "All types" || kind == row.kind.label) &&
            (term.isEmpty() || row.name.contains(term, true) || row.site.contains(term, true) ||
                runCatching { URI(row.url).host.orEmpty().contains(term, true) }.getOrDefault(false))
    }
    return when (sort) {
        TransferSort.DEFAULT -> matches
        TransferSort.NAME -> matches.sortedBy { it.name.lowercase() }
        TransferSort.SIZE -> matches.sortedByDescending { if (it.total > 0) it.total else if (it.complete) it.bytes else -1L }
        TransferSort.SPEED -> matches.sortedByDescending { it.speed }
    }
}

// System-managed downloads have positive IDs and cannot use StreamStore controls.
internal fun List<Transfer>.batchIds(resume: Boolean): List<Long> =
    filter { it.id < 0 && if (resume) it.pausedStream else it.status == DownloadManager.STATUS_RUNNING }
        .map { it.id }
