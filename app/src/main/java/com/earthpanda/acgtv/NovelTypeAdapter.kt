package com.earthpanda.acgtv

import android.graphics.Color
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

internal class NovelTypeAdapter(
    private val ui: NovelUi, val items: List<NovelCategory>,
    private val select: (NovelCategory, Boolean) -> Unit, private val down: () -> Unit, private val left: () -> Unit,
    private val underlined: Boolean = false, private val up: (() -> Unit)? = null,
) : RecyclerView.Adapter<NovelTypeAdapter.Holder>() {
    var selected: String = items.first().id
    class Holder(val text: TextView) : RecyclerView.ViewHolder(text)
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val text = ui.button("") {}.apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ui.pt(51)).apply { marginEnd = ui.pt(5) }
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PT, if (underlined) 27f else 22f); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
            setPadding(ui.pt(26), 0, ui.pt(26), 0)
            maxWidth = ui.pt(420)
        }
        val holder = Holder(text)
        fun current() = holder.bindingAdapterPosition.takeIf { it >= 0 }?.let(items::getOrNull)
        text.setOnClickListener { current()?.let { select(it, true) } }
        text.setOnFocusChangeListener { _, focus -> current()?.let { if (focus) select(it, false); style(text, it) } }
        text.setOnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false
            else when {
                key == KeyEvent.KEYCODE_DPAD_DOWN -> { down(); true }
                key == KeyEvent.KEYCODE_DPAD_UP && up != null -> { up.invoke(); true }
                key == KeyEvent.KEYCODE_DPAD_LEFT && holder.bindingAdapterPosition == 0 -> { left(); true }
                else -> false
            }
        }; return holder
    }
    private fun style(text: TextView, category: NovelCategory) {
        text.isSelected = selected == category.id
        val background = ui.shape(if (underlined) Color.TRANSPARENT else if (text.isSelected) 0xFF34415B.toInt() else 0xFF1D222D.toInt(), 10, Color.WHITE.takeIf { text.hasFocus() })
        text.background = if (underlined && text.isSelected) android.graphics.drawable.LayerDrawable(arrayOf(background, ui.shape(0xFFC2D0FF.toInt(), 2))).apply {
            setLayerGravity(1, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
            setLayerWidth(1, ui.pt(32)); setLayerHeight(1, ui.pt(3))
        } else background
        if (underlined) text.typeface = if (text.isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        text.setTextColor(if (text.isSelected || text.hasFocus()) 0xFFE3EAFF.toInt() else ui.muted)
    }
    override fun onBindViewHolder(holder: Holder, position: Int) { holder.text.text = items[position].label; style(holder.text, items[position]) }
    fun refresh(list: RecyclerView) { for (i in 0 until list.childCount) (list.getChildViewHolder(list.getChildAt(i)) as? Holder)?.takeIf { it.bindingAdapterPosition >= 0 }?.let { style(it.text, items[it.bindingAdapterPosition]) } }
}
