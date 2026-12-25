package com.saif.downloader

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer

private const val HEADER = "Velox links v1"
private const val MAX_BYTES = 2 * 1024 * 1024
private const val MAX_BOOKMARKS = 5000
private const val MAX_SHORTCUTS = 100

internal data class LinkBackup(val bookmarks: List<String>, val shortcuts: List<String>) {
    fun merge(incoming: LinkBackup): LinkBackup = LinkBackup(
        (bookmarks + incoming.bookmarks).distinct(),
        (shortcuts + incoming.shortcuts).distinct()
    ).also { it.encode() } // Keep the merged collection exportable.

    fun encode(): ByteArray {
        require(bookmarks.size <= MAX_BOOKMARKS && shortcuts.size <= MAX_SHORTCUTS)
        val output = ByteArrayOutputStream()
        fun line(value: String) {
            val bytes = (value + "\n").toByteArray()
            require(output.size() + bytes.size <= MAX_BYTES)
            output.write(bytes)
        }
        line(HEADER)
        bookmarks.forEach { line("bookmark\t" + checkedLink(it)) }
        shortcuts.forEach { line("shortcut\t" + checkedLink(it)) }
        return output.toByteArray()
    }
}

private fun checkedLink(value: String): String {
    require(value.length in 1..8192 && value.none { it.isISOControl() } && validatedUrl(value) == value)
    return value
}

internal fun readLinks(input: InputStream): LinkBackup {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(count > 0 && bytes.size() + count <= MAX_BYTES)
        bytes.write(buffer, 0, count)
    }
    val lines = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray()))
        .toString().lineSequence().iterator()
    require(lines.hasNext() && lines.next() == HEADER)
    val bookmarks = linkedSetOf<String>()
    val shortcuts = linkedSetOf<String>()
    var count = 0
    for (line in lines) {
        if (line.isEmpty()) continue
        require(++count <= MAX_BOOKMARKS + MAX_SHORTCUTS)
        val url = checkedLink(line.substringAfter('\t', ""))
        when (line.substringBefore('\t')) {
            "bookmark" -> bookmarks.add(url)
            "shortcut" -> shortcuts.add(url)
            else -> throw IllegalArgumentException("Unknown link type")
        }
        require(bookmarks.size <= MAX_BOOKMARKS && shortcuts.size <= MAX_SHORTCUTS)
    }
    return LinkBackup(bookmarks.toList(), shortcuts.toList())
}
