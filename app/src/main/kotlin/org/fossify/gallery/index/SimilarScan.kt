package org.fossify.gallery.index

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.engine.DiskCacheStrategy
import org.fossify.gallery.extensions.config
import org.fossify.gallery.helpers.TYPE_IMAGES
import java.io.File
import java.util.concurrent.ExecutionException

internal fun Context.similarAlbums(): List<DuplicateAlbum> {
    val visible = StorageVisibility(this)
    val protected = protectedAlbums
    val scope = indexScope()
    val indexed = libraryIndex.storageRead { it.imageAlbums(scope, TYPE_IMAGES) }
    return indexed.filter { it.folder !in protected && visible.folder(it.folder) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.folder.substringAfterLast('/') })
}

private data class Sample(val aspect: Double, val pixels: IntArray)

private class ImageSampler(private val app: Context) {
    private val recent = object : LinkedHashMap<Pair<CleanupItem, Int>, Sample>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<CleanupItem, Int>, Sample>) = size > 4
    }

    fun read(item: CleanupItem, side: Int): Sample? {
        val key = item to side
        val file = File(item.path)
        if (stamp(file) != item.stamp) return null
        recent[key]?.let { return it }
        // Use the gallery's orientation-aware decoders (including AVIF). Grid thumbnails may
        // be cropped. A scan must not evict the viewer's disk or memory cache.
        val manager = Glide.with(app)
        val target = manager.asBitmap().load(file).fitCenter().disallowHardwareConfig()
            .priority(Priority.LOW).skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
            .submit(side, side)
        return try {
            val bitmap = target.get()
            if (stamp(file) != item.stamp) return null
            val pixels = IntArray(side * side)
            val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            try {
                Canvas(square).drawBitmap(bitmap, null, Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
                square.getPixels(pixels, 0, side, 0, 0, side, side)
            } finally {
                square.recycle()
            }
            Sample(bitmap.width.toDouble() / bitmap.height, pixels).also { recent[key] = it }
        } catch (_: ExecutionException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            manager.clear(target)
        }
    }
}

internal class SimilarScan(
    private val app: Context,
    private val options: SimilarOptions,
    private val scope: String,
    private val checkpoint: () -> Unit,
    private val progress: (Int, Int) -> Unit
) {
    private val source = app.libraryIndex.storageRead { it }
    private val sampler = ImageSampler(app)
    private val signatures = arrayListOf<CachedSignature>()
    private val scores = arrayListOf<CachedScore>()
    private val failed = hashSetOf<String>()
    private var done = 0
    private var total = 0

    // Short database reads only. No gallery lock while decoding, pausing or browsing.
    private fun <T> read(block: (IndexDao) -> T) = app.libraryIndex.storageRead {
        check(it === source)
        block(it)
    }

    private fun flush() {
        if (signatures.isEmpty() && scores.isEmpty()) return
        read {
            if (signatures.isNotEmpty()) it.saveSignatures(signatures)
            if (scores.isNotEmpty()) it.saveScores(scores)
        }
        signatures.clear()
        scores.clear()
    }

    private fun validate() {
        checkpoint()
        check(app.canReadIndex() && app.indexScope(true) == scope)
        val visible = StorageVisibility(app)
        val protected = app.protectedAlbums
        check(options.albums.all { it !in protected && visible.folder(it) })
    }

    fun run(): CleanupReport {
        validate()
        val indexScope = app.indexScope()
        total = options.albums.sumOf { folder ->
            val album = read { it.album(folder) }
            check(album?.scope == indexScope)
            read { it.imageCount(folder, TYPE_IMAGES) }
        }
        progress(0, total)
        val finder = SimilarFinder(options, checkpoint, ::compare)
        try {
            for (folder in options.albums.sorted()) {
                if (finder.limited) break
                finder.album(folder, images(folder))
                flush()
            }
        } finally {
            // Finished work can be reused after cancellation or a new process.
            flush()
        }
        validate()
        read { it.trimScores(); it.pruneSignatures() }
        return CleanupReport(similar = finder.results(), skipped = failed.size, limited = finder.limited)
    }

    private fun images(folder: String): Sequence<SignedImage> = sequence {
        var after = ""
        val hidden = app.config.showHiddenMedia
        while (true) {
            checkpoint()
            check(app.indexScope(true) == scope && folder !in app.protectedAlbums && StorageVisibility(app).folder(folder))
            val page = read { it.imagePage(folder, after, TYPE_IMAGES) }
            if (page.isEmpty()) break
            for (row in page) {
                checkpoint()
                val file = File(row.full_path)
                if (file.parent == folder && (hidden || !file.name.startsWith('.'))) {
                    val image = sign(row, file)
                    if (image == null) failed.add(row.full_path) else yield(image)
                }
                progress(++done, maxOf(total, done))
                if (signatures.size >= 16) flush()
            }
            after = page.last().filename
            if (page.size < 128) break
        }
    }

    private fun sign(row: ImageRow, file: File): SignedImage? {
        val stamp = stamp(file)?.takeIf { it.size == row.size } ?: return null
        val item = CleanupItem(row.full_path, stamp, TYPE_IMAGES, false)
        val version = item.imageVersion()
        val cached = row.cached(version)
        if (cached != null) return SignedImage(item, cached)
        val sample = sampler.read(item, 64) ?: return null
        val signature = ImageSignature.from(sample.aspect, sample.pixels)
        signatures.add(CachedSignature(row.fileKey, version, signature.aspect, signature.colors))
        return SignedImage(item, signature)
    }

    private fun compare(a: CleanupItem, b: CleanupItem): Int? {
        if (a.path in failed || b.path in failed) return null
        val key = scoreIdentity(a.imageVersion(), b.imageVersion(), options.detail)
        read { it.score(key) }?.let { return it }
        fun pixels(item: CleanupItem): IntArray? {
            checkpoint()
            return sampler.read(item, options.detail.side)?.pixels ?: run { failed.add(item.path); null }
        }
        val score = similarityScore(pixels(a) ?: return null, pixels(b) ?: return null, options.detail)
        scores.add(CachedScore(key, score))
        if (scores.size >= 16) flush()
        return score
    }
}
