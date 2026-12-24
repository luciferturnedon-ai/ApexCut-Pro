package com.apexcut.editor.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import kotlin.math.max

/**
 * Safe, bounded multi-track video/image frame provider with LRU caching.
 * Avoids exceeding hardware MediaCodec decoder limits when 3–8 video tracks are stacked simultaneously
 * on Android tablets, while delivering frame-accurate pairs (frameA, frameB) for GPU Frame Blending
 * and Optical Flow slow motion!
 */
class FrameProvider(
    private val context: Context,
    cacheBytes: Int = 64 * 1024 * 1024 // 64 MB frame cache
) {

    private val frameCache = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val retrievers = mutableMapOf<String, MediaMetadataRetriever>()

    @Synchronized
    fun getImageBitmap(asset: MediaAsset, maxLongSide: Int): Bitmap? {
        val key = "img:${asset.id}:$maxLongSide"
        frameCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        return runCatching {
            val uri = Uri.parse(asset.uri)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (longest / sample > maxLongSide * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val scaled = scaleDownIfNeeded(raw, maxLongSide)
            frameCache.put(key, scaled)
            scaled
        }.getOrNull()
    }

    @Synchronized
    fun getVideoFrame(
        asset: MediaAsset,
        timeUs: Long,
        maxLongSide: Int,
        exact: Boolean = false
    ): Bitmap? {
        if (asset.mediaType == MediaType.IMAGE) return getImageBitmap(asset, maxLongSide)
        if (asset.uri.startsWith("demo://")) return null

        // Quantize to ~33ms buckets during preview or 16ms during exact export
        val bucketStepUs = if (exact) 16_000L else 33_000L
        val bucketUs = (timeUs.coerceIn(0L, asset.durationUs) / bucketStepUs) * bucketStepUs
        val key = "vid:${asset.id}:$maxLongSide:$bucketUs"
        frameCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val retriever = getOrCreateRetriever(asset) ?: return null
        val option = if (exact) {
            MediaMetadataRetriever.OPTION_CLOSEST
        } else {
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        }
        val raw = runCatching { retriever.getFrameAtTime(bucketUs, option) }
            .getOrNull()
            ?: runCatching { retriever.getFrameAtTime(bucketUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
            ?: return null

        val scaled = scaleDownIfNeeded(raw, maxLongSide)
        if (scaled !== raw) raw.recycle()
        frameCache.put(key, scaled)
        return scaled
    }

    private fun getOrCreateRetriever(asset: MediaAsset): MediaMetadataRetriever? {
        retrievers[asset.id]?.let { return it }
        return runCatching {
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(context, Uri.parse(asset.uri))
            retrievers[asset.id] = mmr
            mmr
        }.getOrNull()
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxLongSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxLongSide || maxLongSide <= 0) return src
        val ratio = maxLongSide.toFloat() / longest.toFloat()
        val w = (src.width * ratio).toInt().coerceAtLeast(2)
        val h = (src.height * ratio).toInt().coerceAtLeast(2)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    @Synchronized
    fun clearCache() {
        frameCache.evictAll()
    }

    @Synchronized
    fun release() {
        retrievers.values.forEach { runCatching { it.release() } }
        retrievers.clear()
        frameCache.evictAll()
    }
}
