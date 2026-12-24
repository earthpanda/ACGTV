package com.earthpanda.acgtv

import android.content.Context
import android.view.ViewGroup
import androidx.leanback.widget.VerticalGridView

internal fun createCatalogGrid(context: Context, pt: (Number) -> Int, navigation: GridNavigation) = VerticalGridView(context).apply {
    setNumColumns(1)
    setFocusScrollStrategy(VerticalGridView.FOCUS_SCROLL_ALIGNED)
    setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE)
    setWindowAlignmentOffsetPercent(50f); setItemAlignmentOffsetPercent(50f)
    setSmoothScrollByBehavior(navigation); setSmoothScrollMaxPendingMoves(3)
    setExtraLayoutSpace(pt(220))
    clipToPadding = false; clipChildren = false
    setPadding(pt(12), 0, pt(8), 0)
    setHasFixedSize(true); setItemViewCacheSize(2)
    recycledViewPool.setMaxRecycledViews(0, 4)
    itemAnimator = null
    descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
}
