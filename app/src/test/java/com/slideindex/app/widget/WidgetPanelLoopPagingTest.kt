package com.slideindex.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPanelLoopPagingTest {

    @Test
    fun loopDisabledForSinglePage() {
        assertFalse(WidgetPanelLoopPaging.loopEnabled(0))
        assertFalse(WidgetPanelLoopPaging.loopEnabled(1))
        assertTrue(WidgetPanelLoopPaging.loopEnabled(2))

        assertEquals(1, WidgetPanelLoopPaging.adapterItemCount(1))
        assertEquals(2, WidgetPanelLoopPaging.adapterItemCount(2))
        assertEquals(2 * WidgetPanelLoopPaging.LOOP_COPIES, WidgetPanelLoopPaging.adapterItemCount(2))
    }

    @Test
    fun logicalIndexAt_wrapsBothDirections() {
        assertEquals(0, WidgetPanelLoopPaging.logicalIndexAt(0, 3))
        assertEquals(1, WidgetPanelLoopPaging.logicalIndexAt(1, 3))
        assertEquals(2, WidgetPanelLoopPaging.logicalIndexAt(2, 3))
        assertEquals(0, WidgetPanelLoopPaging.logicalIndexAt(3, 3))
        assertEquals(2, WidgetPanelLoopPaging.logicalIndexAt(-1, 3))
        assertEquals(0, WidgetPanelLoopPaging.logicalIndexAt(0, 0))
    }

    @Test
    fun virtualPositionFor_anchorsToMiddleCopyAndRoundTrips() {
        val copies = WidgetPanelLoopPaging.LOOP_COPIES
        for (pageCount in 2..5) {
            for (logical in 0 until pageCount) {
                val pos = WidgetPanelLoopPaging.virtualPositionFor(logical, pageCount)
                assertEquals((copies / 2) * pageCount + logical, pos)
                assertEquals(logical, WidgetPanelLoopPaging.logicalIndexAt(pos, pageCount))
            }
        }
        // 单页时不复制，下标就是逻辑页号。
        assertEquals(0, WidgetPanelLoopPaging.virtualPositionFor(0, 1))
        assertEquals(0, WidgetPanelLoopPaging.virtualPositionFor(9, 0))
    }

    @Test
    fun needsReanchor_onlyNearAdapterEdges() {
        val copies = WidgetPanelLoopPaging.LOOP_COPIES
        for (pageCount in 2..5) {
            val total = pageCount * copies
            val middle = WidgetPanelLoopPaging.virtualPositionFor(0, pageCount)
            assertFalse(WidgetPanelLoopPaging.needsReanchor(middle, pageCount))
            // 中间副本向左右各翻约 4 圈仍不需要重锚。
            assertFalse(WidgetPanelLoopPaging.needsReanchor(middle + 3 * pageCount, pageCount))
            assertFalse(WidgetPanelLoopPaging.needsReanchor(middle - 3 * pageCount, pageCount))
            // 靠近两端需要重锚。
            assertTrue(WidgetPanelLoopPaging.needsReanchor(0, pageCount))
            assertTrue(WidgetPanelLoopPaging.needsReanchor(total - 1, pageCount))
            assertTrue(WidgetPanelLoopPaging.needsReanchor(pageCount * 2 - 1, pageCount))
            assertTrue(WidgetPanelLoopPaging.needsReanchor(total - pageCount * 2, pageCount))
        }
        // 单页不循环，永远不需要重锚。
        assertFalse(WidgetPanelLoopPaging.needsReanchor(0, 1))
    }
}
