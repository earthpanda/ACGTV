package com.earthpanda.acgtv

internal class ComicGridAdapter(
    pt: (Number) -> Int,
    onClick: (Int, Comic) -> Unit,
    onBoundary: (Int, Int) -> Boolean,
    animateFocus: () -> Boolean,
    suppressFocus: () -> Boolean,
    scheduleCovers: () -> Unit,
    onFocused: (Int) -> Unit,
) : PosterGridAdapter<Comic>(pt, onClick, onBoundary, animateFocus, suppressFocus, scheduleCovers, onFocused) {
    fun submitList(comics: List<Comic>, onCommitted: () -> Unit) = submitItems(comics.map {
        PosterItem(it, it.id, it.title, it.cover, it.authors, it.source.name,
            if (it.source == Source.DOGE) "https://dogemanga.com/" else "")
    }, onCommitted)
}
