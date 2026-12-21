package com.slideindex.app.widget

/**
 * 小组件面板环形分页的纯下标换算（不依赖 View，可直接单测）。
 *
 * 多页时适配器把每个逻辑页重复 [LOOP_COPIES] 份，RecyclerView 看到的是虚拟下标，
 * 业务侧一律用逻辑页号（0 until pageCount）：
 * - [logicalIndexAt]：虚拟下标 → 逻辑页号（环形取模，负数也安全）；
 * - [virtualPositionFor]：逻辑页号 → 中间副本的虚拟下标（初始定位 / 重锚目标）；
 * - [needsReanchor]：是否已靠近适配器真实边界，需要在空闲时无动画跳回中间副本。
 */
internal object WidgetPanelLoopPaging {
    /** 每个逻辑页在适配器里重复的份数。配合空闲重锚，实际可无限翻。 */
    const val LOOP_COPIES = 12

    fun loopEnabled(pageCount: Int): Boolean = pageCount > 1

    fun adapterItemCount(pageCount: Int, copies: Int = LOOP_COPIES): Int =
        if (loopEnabled(pageCount)) pageCount * copies else pageCount.coerceAtLeast(0)

    fun logicalIndexAt(virtualPosition: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return ((virtualPosition % pageCount) + pageCount) % pageCount
    }

    fun virtualPositionFor(logicalIndex: Int, pageCount: Int, copies: Int = LOOP_COPIES): Int {
        if (pageCount <= 0) return 0
        val clamped = logicalIndex.coerceIn(0, pageCount - 1)
        if (!loopEnabled(pageCount)) return clamped
        return (copies / 2) * pageCount + clamped
    }

    /** 离适配器两端不足 2 个逻辑页副本时返回 true，调用方应重锚回中间副本。 */
    fun needsReanchor(virtualPosition: Int, pageCount: Int, copies: Int = LOOP_COPIES): Boolean {
        if (!loopEnabled(pageCount) || copies < 4) return false
        val total = pageCount * copies
        val margin = pageCount * 2
        return virtualPosition < margin || virtualPosition >= total - margin
    }
}
