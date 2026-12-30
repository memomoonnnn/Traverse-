package org.fossify.gallery.index

import kotlin.math.abs

internal enum class Detail(val side: Int) { QUICK(64), STANDARD(256), FINE(512) }
internal enum class Similarity(val minimum: Int) { STRICT(98), NORMAL(95), BROAD(90) }
internal enum class AlbumComparison { WITHIN, BETWEEN, BOTH }

internal data class SimilarOptions(
    val albums: Set<String>,
    val comparison: AlbumComparison,
    val detail: Detail,
    val similarity: Similarity
) {
    init {
        require(albums.isNotEmpty() && albums.all { it.startsWith('/') })
        require(comparison == AlbumComparison.WITHIN || albums.size > 1)
    }

    fun accepts(a: String, b: String) = a in albums && b in albums && when (comparison) {
        AlbumComparison.WITHIN -> a == b
        AlbumComparison.BETWEEN -> a != b
        AlbumComparison.BOTH -> true
    }
}

internal data class SimilarPair(val first: CleanupItem, val second: CleanupItem, val score: Int)

// 8 x 8 mean colours for retrieval only. Never infer a match from these averages alone.
internal class ImageSignature(val aspect: Double, val colors: ByteArray) {
    init { require(colors.size == 256 && aspect > 0) }

    private val quadrants = IntArray(4).also { values ->
        for (i in 0 until 64) {
            val p = i * 4
            values[i / 32 * 2 + i % 8 / 4] += (channel(p) + 2 * channel(p + 1) + channel(p + 2)) / 4
        }
        for (i in values.indices) values[i] /= 16
    }

    private fun channel(i: Int) = colors[i].toInt() and 255

    // A bin is wider than twice the tolerance. Probe both sides of each boundary.
    fun bins(tolerance: Int, visit: (Int) -> Unit) {
        fun range(i: Int) = ((quadrants[i] - tolerance).coerceAtLeast(0) / 32)..
            ((quadrants[i] + tolerance).coerceAtMost(255) / 32)
        for (a in range(0)) for (b in range(1)) for (c in range(2)) for (d in range(3)) {
            visit(((a * 8 + b) * 8 + c) * 8 + d)
        }
    }

    fun close(other: ImageSignature): Boolean {
        if (abs(aspect / other.aspect - 1) > 0.03) return false
        var sum = 0
        for (i in colors.indices) {
            sum += abs(channel(i) - other.channel(i))
            if (sum > 8 * colors.size) return false
        }
        return true
    }

    companion object {
        fun from(aspect: Double, pixels: IntArray): ImageSignature {
            require(pixels.size == 64 * 64)
            val sums = IntArray(256)
            pixels.forEachIndexed { i, pixel ->
                val cell = (i / 512 * 8 + i % 64 / 8) * 4
                for (k in 0..3) sums[cell + k] += (pixel ushr (8 * k)) and 255
            }
            return ImageSignature(aspect, ByteArray(256) { (sums[it] / 64).toByte() })
        }
    }
}

// Penalize a changed patch even if the rest of the frame is identical. An 8px patch
// covers a smaller fraction of the original at higher detail levels.
internal fun similarityScore(a: IntArray, b: IntArray, detail: Detail): Int {
    val side = detail.side
    require(a.size == side * side && b.size == a.size)
    var sum = 0L
    var peak = 0
    for (y in 0 until side step 8) for (x in 0 until side step 8) {
        var local = 0
        for (dy in 0..7) {
            val start = (y + dy) * side + x
            for (i in start until start + 8) {
                val left = a[i]
                val right = b[i]
                if (left == right) continue
                var delta = 0
                for (shift in 0..3) {
                    val bits = shift * 8
                    delta = maxOf(delta, abs((left ushr bits and 255) - (right ushr bits and 255)))
                }
                local += delta
            }
        }
        peak = maxOf(peak, local)
        sum += local
    }
    // This is a ranking score, not a probability or a claim of byte equality.
    val penalty = maxOf(sum.toDouble() / a.size / 1.6, peak / (64.0 * 6))
    return (100 - kotlin.math.ceil(penalty).toInt()).coerceAtLeast(0)
}

internal data class SignedImage(val item: CleanupItem, val signature: ImageSignature)

internal class SimilarFinder(
    private val options: SimilarOptions,
    private val checkpoint: () -> Unit,
    private val compare: (CleanupItem, CleanupItem) -> Int?
) {
    private val bins = hashMapOf<Int, MutableList<SignedImage>>()
    private val matches = arrayListOf<SimilarPair>()
    private var comparisons = 0
    var limited = false
        private set

    // Feed one complete directory at a time. Cross-only scans never search the current album.
    fun album(folder: String, images: Sequence<SignedImage>) {
        if (folder !in options.albums || limited) return
        if (options.comparison == AlbumComparison.WITHIN) bins.clear()
        val pending = arrayListOf<SignedImage>()
        fun add(image: SignedImage) = image.signature.bins(0) { bins.getOrPut(it) { arrayListOf() }.add(image) }
        for (image in images) {
            checkpoint()
            val item = image.item
            if (item.album != folder) continue
            image.signature.bins(15) { bin ->
                for (old in bins[bin].orEmpty()) {
                    if (limited) break
                    checkpoint()
                    val other = old.item
                    if (item.stamp.device == other.stamp.device && item.stamp.inode == other.stamp.inode) continue
                    if (!options.accepts(folder, other.album) || !image.signature.close(old.signature)) continue
                    // Uniform frames and repeated exports can otherwise produce quadratic output.
                    if (matches.size >= 2000 || comparisons >= 20000) {
                        limited = true
                        break
                    }
                    comparisons++
                    val score = compare(other, item) ?: continue
                    if (score >= options.similarity.minimum) matches.add(SimilarPair(other, item, score))
                }
            }
            if (limited) return
            if (options.comparison == AlbumComparison.BETWEEN) pending.add(image) else add(image)
        }
        pending.forEach(::add)
    }

    fun results() = matches.sortedByDescending { it.score }
}
