package org.fossify.gallery.index

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.security.MessageDigest

// The index preserves fileKey across rescans but a replacement can reuse the same path.
@Entity(tableName = "image_signatures")
data class CachedSignature(
    @PrimaryKey val fileKey: Long, val version: String, val aspect: Double, val colors: ByteArray
)

@Entity(tableName = "image_scores")
data class CachedScore(@PrimaryKey val identity: String, val score: Int)

data class ImageRow(
    val fileKey: Long, val filename: String, val full_path: String, val size: Long,
    val version: String?, val aspect: Double?, val colors: ByteArray?
) {
    internal fun cached(current: String): ImageSignature? {
        if (current != version || aspect == null || aspect <= 0 || colors?.size != 256) return null
        return ImageSignature(aspect, colors)
    }
}

private fun cacheIdentity(input: String) =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).toHexString()

internal fun CleanupItem.imageVersion() = with(stamp) {
    cacheIdentity("1:$device:$inode:$size:$modified:$changed:$path")
}

// The threshold only filters scores. A different verification resolution must never reuse one.
internal fun scoreIdentity(a: String, b: String, detail: Detail) =
    cacheIdentity("${detail.side}:${minOf(a, b)}:${maxOf(a, b)}")
