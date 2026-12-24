package com.earthpanda.acgtv

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

internal data class NovelLeaf(val left: String = "", val right: String = "", val image: String? = null, val offset: Int = 0)

internal object NovelPaginator {
    fun layout(blocks: List<NovelBlock>, paint: TextPaint, width: Int, height: Int, leading: Float): List<NovelLeaf> {
        require(width > 0 && height > 0)
        val result = ArrayList<NovelLeaf>(); val pending = StringBuilder(); var offset = 0
        fun flushText() {
            if (pending.isEmpty()) return
            val text = pending.toString(); pending.setLength(0)
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setLineSpacing(0f, leading)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build()
            var line = 0; val columns = ArrayList<Pair<String, Int>>()
            while (line < layout.lineCount) {
                if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                val start = layout.getLineStart(line); val top = layout.getLineTop(line)
                var endLine = line
                while (endLine < layout.lineCount && layout.getLineBottom(endLine) - top <= height - paint.fontSpacing * 0.3f) endLine++
                if (endLine == line) endLine++
                val end = if (endLine < layout.lineCount) layout.getLineStart(endLine) else text.length
                columns.add(text.substring(start, end) to (offset + start)); line = endLine
            }
            check(columns.joinToString("") { it.first } == text)
            columns.chunked(2).forEach { pair -> result.add(NovelLeaf(pair[0].first, pair.getOrNull(1)?.first.orEmpty(), offset = pair[0].second)) }
            offset += text.length
        }
        blocks.forEach { block -> when (block) {
            is NovelBlock.Text -> { if (pending.isNotEmpty()) pending.append("\n\n"); pending.append("\u3000\u3000").append(block.value) }
            is NovelBlock.Image -> { flushText(); result.add(NovelLeaf(image = block.url, offset = offset)); offset++ }
        } }
        flushText(); return result
    }
}
