package com.earthpanda.acgtv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import java.security.MessageDigest

/** Transparent texels let the renderer filter rotated cover edges without clamping opaque pixels. */
internal class CoverEdgeInset(private val inset: Int) : BitmapTransformation() {
    private val key = "com.earthpanda.acgtv.CoverEdgeInset.v1:$inset".toByteArray(CHARSET)
    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        val width = toTransform.width; val height = toTransform.height
        val border = inset.coerceIn(0, (minOf(width, height) - 1).coerceAtLeast(0) / 2).toFloat()
        if (border == 0f) return toTransform
        val output = pool.get(width, height, Bitmap.Config.ARGB_8888)
        output.setHasAlpha(true); output.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(output)
        canvas.drawBitmap(toTransform, null, RectF(border, border, width - border, height - border),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.setBitmap(null)
        return output
    }
    override fun updateDiskCacheKey(messageDigest: MessageDigest) { messageDigest.update(key) }
    override fun equals(other: Any?) = other is CoverEdgeInset && inset == other.inset
    override fun hashCode() = 31 * CoverEdgeInset::class.java.name.hashCode() + inset
}
