package com.earthpanda.acgtv

import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

internal class CatalogFooterAdapter(
    private val pt: (Number) -> Int,
    private val retry: () -> Unit,
) : RecyclerView.Adapter<CatalogFooterAdapter.Holder>() {
    private var loading = false
    private var error: String? = null

    fun submit(loading: Boolean, error: String?) {
        if (this.loading == loading && this.error == error) return
        val wasVisible = itemCount > 0
        this.loading = loading
        this.error = error
        when {
            !wasVisible && itemCount > 0 -> notifyItemInserted(0)
            wasVisible && itemCount == 0 -> notifyItemRemoved(0)
            wasVisible -> notifyItemChanged(0)
        }
    }

    class Holder(val row: LinearLayout, val spinner: LoadingIndicator,
                 val status: TextView, val retryButton: TextView) : RecyclerView.ViewHolder(row)

    override fun getItemCount() = if (loading || !error.isNullOrBlank()) 1 else 0
    override fun getItemViewType(position: Int) = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = LinearLayout(parent.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, pt(24))
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
        val spinner = LoadingIndicator(parent.context, pt, compact = true)
        val status = TextView(parent.context).apply {
            setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(0xFF9BA2AD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 17f)
        }
        val retryButton = TextView(parent.context).apply {
            setSingleLine()
            text = "重试加载更多"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 20f)
            gravity = Gravity.CENTER
            setPadding(pt(16), 0, pt(16), 0)
            isFocusable = true; isClickable = true; disableDefaultFocusHighlight()
            setOnFocusChangeListener { view, focused ->
                view.background = TvFocusStyle.background(pt, focused, normalColor = 0xFF2B2D33.toInt())
            }
            background = TvFocusStyle.background(pt, false, normalColor = 0xFF2B2D33.toInt())
            setOnClickListener { retry() }
        }
        row.addView(spinner, LinearLayout.LayoutParams(pt(32), pt(32)))
        row.addView(status, LinearLayout.LayoutParams(0, pt(48), 1f))
        row.addView(retryButton, LinearLayout.LayoutParams(-2, pt(48)).apply { marginStart = pt(16) })
        return Holder(row, spinner, status, retryButton)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.spinner.visibility = if (loading) View.VISIBLE else View.GONE
        holder.status.text = if (loading) "" else error.orEmpty()
        holder.retryButton.visibility = if (!error.isNullOrBlank() && !loading) View.VISIBLE else View.GONE
    }
}
