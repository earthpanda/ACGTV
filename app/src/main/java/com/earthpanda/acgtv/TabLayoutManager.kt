package com.earthpanda.acgtv

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Directional navigation positions a tab before requesting its focus. */
internal class TabLayoutManager(context: Context) : LinearLayoutManager(context, HORIZONTAL, false) {
    override fun onRequestChildFocus(parent: RecyclerView, state: RecyclerView.State, child: View, focused: View?) = true
    override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean) = false
}
