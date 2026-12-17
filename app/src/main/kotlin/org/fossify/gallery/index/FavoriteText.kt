package org.fossify.gallery.index

import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal data class FavoriteImport(val paths: Set<String>, val skipped: Int)
internal data class ImportResult(val available: Int, val pending: Int, val skipped: Int)

// SQLite returns -1 for an ignored duplicate. Check availability before opening the transaction.
internal fun FavoriteImport.merge(available: Set<String>, insert: (List<String>) -> List<Long>): ImportResult {
    var added = 0
    var pending = 0
    var duplicates = 0
    paths.chunked(500).forEach { batch ->
        val ids = insert(batch)
        check(ids.size == batch.size)
        ids.forEachIndexed { index, id ->
            when {
                id == -1L -> duplicates++
                batch[index] in available -> added++
                else -> pending++
            }
        }
    }
    return ImportResult(added, pending, skipped + duplicates)
}

// Legacy backups are UTF-8 absolute paths, one per line. Spaces belong to the filename.
internal fun readFavoriteText(input: InputStream): FavoriteImport {
    val paths = linkedSetOf<String>()
    var skipped = 0
    input.bufferedReader(Charsets.UTF_8).useLines { lines ->
        lines.forEachIndexed { index, line ->
            val path = if (index == 0) line.removePrefix("\uFEFF") else line
            if (path.isBlank()) return@forEachIndexed
            if (!path.startsWith("/") || path.endsWith("/") || '\u0000' in path ||
                path.split('/').drop(1).any { it.isEmpty() || it == "." || it == ".." } ||
                !paths.add(path)
            ) skipped++
        }
    }
    return FavoriteImport(paths, skipped)
}

internal fun writeFavoriteText(output: OutputStream, paths: Iterable<String>) {
    output.bufferedWriter(Charsets.UTF_8).use { out ->
        for (path in paths) {
            out.write(path)
            out.write("\n")
        }
    }
}

// Iterate lazily so the scanner can stop between paths, including unavailable favorites.
internal fun favoriteFiles(
    paths: Set<String>,
    cancelled: () -> Boolean,
    onChecked: ((Int) -> Unit)?,
    visible: (File) -> Boolean
): Iterable<File> = sequence {
    for ((index, path) in paths.withIndex()) {
        if (cancelled()) return@sequence
        val file = File(path)
        if (visible(file)) yield(file)
        if (cancelled()) return@sequence
        onChecked?.invoke(index + 1)
    }
}.asIterable()
