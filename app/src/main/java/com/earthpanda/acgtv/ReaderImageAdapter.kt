package com.earthpanda.acgtv

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import kotlin.math.roundToInt

internal class ReaderImageAdapter(
    private val pages: List<Page>,
    private val pt: (Number) -> Int,
    private val pageWidth: Int,
    private val pageHeight: Int,
) : RecyclerView.Adapter<ReaderImageAdapter.Holder>() {
    private val heights = mutableMapOf<Int, Int>()
    private val imageWidth = minOf(pt(1296), pageWidth)
    private val decodeHeight = maxOf(pt(2200), pageHeight)

    inner class Holder(val frame: FrameLayout, val image: ImageView, val loading: LoadingIndicator, val error: TextView) : RecyclerView.ViewHolder(frame) {
        var boundIndex = RecyclerView.NO_POSITION
        var requested = false

        fun bind(index: Int) {
            clear()
            boundIndex = index
            frame.layoutParams.height = heights[index] ?: pageHeight
            frame.contentDescription = "图片 ${index + 1}"
            load()
        }

        fun load() {
            val index = boundIndex.takeIf { it in pages.indices } ?: return
            if (requested) return
            requested = true
            loading.visibility = View.VISIBLE; error.visibility = View.GONE
            val page = pages[index]
            val url = GlideUrl(page.url, LazyHeaders.Builder().addHeader("Referer", page.referer).build())
            val started = SystemClock.elapsedRealtime()
            Glide.with(image).load(url).diskCacheStrategy(DiskCacheStrategy.DATA).fitCenter().override(imageWidth, decodeHeight)
                .dontAnimate().listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                        if (boundIndex == index) { loading.visibility = View.GONE; error.visibility = View.VISIBLE }
                        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "reader_strip failed load_ms=${SystemClock.elapsedRealtime() - started}")
                        return false
                    }
                    override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?, dataSource: DataSource, isFirstResource: Boolean): Boolean {
                        if (boundIndex != index) return false
                        if (resource.intrinsicWidth > 0 && resource.intrinsicHeight > 0) {
                            val height = (imageWidth.toDouble() * resource.intrinsicHeight / resource.intrinsicWidth)
                                .roundToInt().coerceAtLeast(1)
                            heights[index] = height
                            frame.post {
                                if (boundIndex == index && frame.layoutParams.height != height) {
                                    frame.layoutParams = frame.layoutParams.apply { this.height = height }
                                }
                            }
                        }
                        loading.visibility = View.GONE; error.visibility = View.GONE
                        if (BuildConfig.DEBUG) Log.d("ACGTVPerf", "reader_strip load_ms=${SystemClock.elapsedRealtime() - started} source=$dataSource image=${resource.intrinsicWidth}x${resource.intrinsicHeight} viewport=${pageWidth}x$pageHeight")
                        return false
                    }
                }).into(image)
        }

        fun clear() {
            Glide.with(image).clear(image)
            image.setImageDrawable(null)
            requested = false
            loading.visibility = View.GONE
            error.visibility = View.GONE
        }
    }

    override fun getItemCount() = pages.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val frame = FrameLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pageHeight)
            setBackgroundColor(Color.BLACK)
        }
        val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.FIT_XY }
        val loading = LoadingIndicator(parent.context, pt)
        val error = TextView(parent.context).apply {
            text = "图片加载失败，点击或按确定重试"; setTextColor(Color.WHITE)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, 20f); gravity = Gravity.CENTER
            visibility = View.GONE
        }
        frame.addView(image, FrameLayout.LayoutParams(imageWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        frame.addView(loading, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        frame.addView(error, FrameLayout.LayoutParams(-1, -1))
        return Holder(frame, image, loading, error).also { holder ->
            frame.setOnClickListener { if (holder.error.visibility == View.VISIBLE) { holder.requested = false; holder.load() } }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(position)
    override fun onViewAttachedToWindow(holder: Holder) { super.onViewAttachedToWindow(holder); holder.load() }
    override fun onViewDetachedFromWindow(holder: Holder) { holder.clear(); super.onViewDetachedFromWindow(holder) }
    override fun onViewRecycled(holder: Holder) { holder.clear(); holder.boundIndex = RecyclerView.NO_POSITION; super.onViewRecycled(holder) }

    fun retryVisible(list: RecyclerView): Boolean {
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.bottom <= 0 || child.top >= list.height) continue
            val holder = list.getChildViewHolder(child) as? Holder ?: continue
            if (holder.error.visibility == View.VISIBLE) {
                holder.requested = false; holder.load(); return true
            }
        }
        return false
    }
}
