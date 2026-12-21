package com.slideindex.app.overlay

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickLauncherScrollHandlerTest {

    @Test
    fun pageCommitOffsetCompensation_leftPanel_advancesWithPositiveOffset() {
        assertEquals(
            200f,
            QuickLauncherScrollHandler.pageCommitOffsetCompensation(
                delta = 1,
                pageWidth = 200f,
                side = PanelSide.LEFT,
            ),
            0.01f,
        )
        assertEquals(
            -200f,
            QuickLauncherScrollHandler.pageCommitOffsetCompensation(
                delta = -1,
                pageWidth = 200f,
                side = PanelSide.LEFT,
            ),
            0.01f,
        )
    }

    @Test
    fun pageCommitOffsetCompensation_rightPanel_invertsDirection() {
        assertEquals(
            -200f,
            QuickLauncherScrollHandler.pageCommitOffsetCompensation(
                delta = 1,
                pageWidth = 200f,
                side = PanelSide.RIGHT,
            ),
            0.01f,
        )
        assertEquals(
            200f,
            QuickLauncherScrollHandler.pageCommitOffsetCompensation(
                delta = -1,
                pageWidth = 200f,
                side = PanelSide.RIGHT,
            ),
            0.01f,
        )
    }

    @Test
    fun computePageCommitDelta_leftPanel_advancesWhenSwipedLeftPastThreshold() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = -50f,
            panelWidth = 200f,
            pageIndex = 0,
            pageCount = 3,
            side = PanelSide.LEFT,
        )

        assertEquals(1, delta)
    }

    @Test
    fun computePageCommitDelta_leftPanel_retreatsWhenSwipedRightPastThreshold() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = 50f,
            panelWidth = 200f,
            pageIndex = 2,
            pageCount = 3,
            side = PanelSide.LEFT,
        )

        assertEquals(-1, delta)
    }

    @Test
    fun computePageCommitDelta_rightPanel_advancesWhenSwipedRightPastThreshold() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = 50f,
            panelWidth = 200f,
            pageIndex = 0,
            pageCount = 3,
            side = PanelSide.RIGHT,
        )

        assertEquals(1, delta)
    }

    @Test
    fun computePageCommitDelta_rightPanel_retreatsWhenSwipedLeftPastThreshold() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = -50f,
            panelWidth = 200f,
            pageIndex = 2,
            pageCount = 3,
            side = PanelSide.RIGHT,
        )

        assertEquals(-1, delta)
    }

    @Test
    fun computePageCommitDelta_staysWhenBelowThreshold() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = -10f,
            panelWidth = 200f,
            pageIndex = 0,
            pageCount = 3,
        )

        assertEquals(0, delta)
    }

    @Test
    fun computePageCommitDelta_wrapsForwardPastLastPage() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = -50f,
            panelWidth = 200f,
            pageIndex = 2,
            pageCount = 3,
        )

        assertEquals(1, delta)
    }

    @Test
    fun computePageCommitDelta_wrapsBackwardBeforeFirstPage() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = 50f,
            panelWidth = 200f,
            pageIndex = 0,
            pageCount = 3,
            side = PanelSide.LEFT,
        )

        assertEquals(-1, delta)
    }

    @Test
    fun computePageCommitDelta_singlePageNeverCommits() {
        val delta = QuickLauncherScrollHandler.computePageCommitDelta(
            offset = -50f,
            panelWidth = 200f,
            pageIndex = 0,
            pageCount = 1,
        )

        assertEquals(0, delta)
    }

    @Test
    fun wrapPageIndex_wrapsBothDirections() {
        assertEquals(0, QuickLauncherScrollHandler.wrapPageIndex(3, 3))
        assertEquals(0, QuickLauncherScrollHandler.wrapPageIndex(-3, 3))
        assertEquals(2, QuickLauncherScrollHandler.wrapPageIndex(-1, 3))
        assertEquals(1, QuickLauncherScrollHandler.wrapPageIndex(4, 3))
        assertEquals(0, QuickLauncherScrollHandler.wrapPageIndex(5, 0))
    }

    @Test
    fun resolvePagedHit_currentPageIsSecond_pageDoesNotShiftBackToFirst() {
        // 评审反例：3 页、当前第 1 页、LEFT 侧、dragOffset=-50、panelWidth=200，
        // 手指在当前页中心（left+100）→ relativeX=150 → 层号 0，应命中当前第 1 页。
        val hit = QuickLauncherScrollHandler.resolvePagedHit(
            touchX = 100f,
            panelLeft = 0f,
            panelWidth = 200f,
            dragOffset = -50f,
            currentPageIndex = 1,
            pageCount = 3,
        )

        assertEquals(1, hit.pageIndex)
        assertEquals(150f, hit.xInPage, 0.01f)
    }

    @Test
    fun resolvePagedHit_previousPageWrapsFromFirstToLast() {
        // 当前第 0 页向右拖（offset=+50），触摸落在上一页（层号 -1）→ 环形绕回最后一页。
        val hit = QuickLauncherScrollHandler.resolvePagedHit(
            touchX = 10f,
            panelLeft = 0f,
            panelWidth = 200f,
            dragOffset = 50f,
            currentPageIndex = 0,
            pageCount = 3,
        )

        assertEquals(2, hit.pageIndex)
        assertEquals(160f, hit.xInPage, 0.01f)
    }

    @Test
    fun resolvePagedHit_nextPageWrapsFromLastToFirst() {
        // 当前第 2 页向左拖（offset=-50），触摸落在下一页（层号 +1）→ 环形绕回第 0 页。
        val hit = QuickLauncherScrollHandler.resolvePagedHit(
            touchX = 150f,
            panelLeft = 0f,
            panelWidth = 200f,
            dragOffset = -50f,
            currentPageIndex = 2,
            pageCount = 3,
        )

        assertEquals(0, hit.pageIndex)
        assertEquals(200f, hit.xInPage, 0.01f)
    }

    @Test
    fun resolvePagedHit_coversCurrentPagesZeroOneTwoInBothDirections() {
        val panelWidth = 200f
        val pageCount = 3
        for (current in 0 until pageCount) {
            for (raw in -1..1) {
                val dragOffset = -raw * 50f
                // 落在第 raw 层的正中：层中心相对当前页 = raw*200 + 100，抵消 dragOffset 得触摸点。
                val touchX = raw * panelWidth + 100f + dragOffset
                val hit = QuickLauncherScrollHandler.resolvePagedHit(
                    touchX = touchX,
                    panelLeft = 0f,
                    panelWidth = panelWidth,
                    dragOffset = dragOffset,
                    currentPageIndex = current,
                    pageCount = pageCount,
                )
                assertEquals(
                    "current=$current raw=$raw",
                    QuickLauncherScrollHandler.wrapPageIndex(current + raw, pageCount),
                    hit.pageIndex,
                )
                assertEquals("current=$current raw=$raw", 100f, hit.xInPage, 0.01f)
            }
        }
    }

    @Test
    fun resolvePagedHit_rawEqualsPageCountStillWrapsToCurrentPage() {
        // 极端情况下层号等于页数（等价于绕回一整圈）：应回到当前页，页内 x 正确。
        val hit = QuickLauncherScrollHandler.resolvePagedHit(
            touchX = 449f,
            panelLeft = 0f,
            panelWidth = 200f,
            dragOffset = -50f,
            currentPageIndex = 2,
            pageCount = 3,
        )

        assertEquals(1, hit.pageIndex)
        assertEquals(49f, hit.xInPage, 0.01f)
    }

    @Test
    fun prewarmPageOrder_wrapsNeighboursAtBothEnds() {
        assertEquals(listOf(0, 1, 2), QuickLauncherScrollHandler.prewarmPageOrder(0, 3))
        assertEquals(listOf(2, 0, 1), QuickLauncherScrollHandler.prewarmPageOrder(2, 3))
        // 两页时下一页与上一页是同一页，不应重复出现。
        assertEquals(listOf(0, 1), QuickLauncherScrollHandler.prewarmPageOrder(0, 2))
        assertEquals(listOf(0), QuickLauncherScrollHandler.prewarmPageOrder(5, 1))
        assertEquals(emptyList<Int>(), QuickLauncherScrollHandler.prewarmPageOrder(0, 0))
    }

    @Test
    fun adjacentPagesForDrag_lastPageForwardRevealsFirstPage() {
        val layers = QuickLauncherScrollHandler.adjacentPagesForDrag(
            dragOffset = -40f,
            currentPageIndex = 2,
            pageCount = 3,
            pageWidth = 200f,
            side = PanelSide.LEFT,
        )

        assertEquals(1, layers.size)
        assertEquals(0, layers[0].pageIndex)
        assertEquals(160f, layers[0].translateX, 0.01f)
    }

    @Test
    fun adjacentPagesForDrag_firstPageBackwardRevealsLastPage() {
        val layers = QuickLauncherScrollHandler.adjacentPagesForDrag(
            dragOffset = 40f,
            currentPageIndex = 0,
            pageCount = 3,
            pageWidth = 200f,
            side = PanelSide.LEFT,
        )

        assertEquals(1, layers.size)
        assertEquals(2, layers[0].pageIndex)
        assertEquals(-160f, layers[0].translateX, 0.01f)
    }

    @Test
    fun adjacentPagesForDrag_leftPanel_revealsNextPageToTheRight() {
        val layers = QuickLauncherScrollHandler.adjacentPagesForDrag(
            dragOffset = -40f,
            currentPageIndex = 0,
            pageCount = 3,
            pageWidth = 200f,
            side = PanelSide.LEFT,
        )

        assertEquals(1, layers.size)
        assertEquals(1, layers[0].pageIndex)
        assertEquals(160f, layers[0].translateX, 0.01f)
    }

    @Test
    fun adjacentPagesForDrag_rightPanel_revealsNextPageToTheLeft() {
        val layers = QuickLauncherScrollHandler.adjacentPagesForDrag(
            dragOffset = 40f,
            currentPageIndex = 0,
            pageCount = 3,
            pageWidth = 200f,
            side = PanelSide.RIGHT,
        )

        assertEquals(1, layers.size)
        assertEquals(1, layers[0].pageIndex)
        assertEquals(-160f, layers[0].translateX, 0.01f)
    }

    @Test
    fun computeEdgePageZone_leftPanel_outerEdgeIsPreviousPage() {
        val panel = RectF(0f, 0f, 100f, 100f)

        assertEquals(
            -1,
            QuickLauncherScrollHandler.computeEdgePageZone(
                touchX = 5f,
                panelRect = panel,
                side = PanelSide.LEFT,
                edgePx = 14f,
            ),
        )
    }

    @Test
    fun computeEdgePageZone_leftPanel_innerEdgeIsNextPage() {
        val panel = RectF(0f, 0f, 100f, 100f)

        assertEquals(
            1,
            QuickLauncherScrollHandler.computeEdgePageZone(
                touchX = 95f,
                panelRect = panel,
                side = PanelSide.LEFT,
                edgePx = 14f,
            ),
        )
    }

    @Test
    fun computeEdgePageZone_rightPanel_invertsEdges() {
        val panel = RectF(0f, 0f, 100f, 100f)

        assertEquals(
            1,
            QuickLauncherScrollHandler.computeEdgePageZone(
                touchX = 5f,
                panelRect = panel,
                side = PanelSide.RIGHT,
                edgePx = 14f,
            ),
        )
        assertEquals(
            -1,
            QuickLauncherScrollHandler.computeEdgePageZone(
                touchX = 95f,
                panelRect = panel,
                side = PanelSide.RIGHT,
                edgePx = 14f,
            ),
        )
    }

    @Test
    fun isWithinTapSlop_allowsSmallMovement() {
        assertTrue(QuickLauncherManagementTouchHandler.isWithinTapSlop(3f, 4f, 24f))
    }

    @Test
    fun isWithinTapSlop_rejectsLargeMovement() {
        assertFalse(QuickLauncherManagementTouchHandler.isWithinTapSlop(30f, 0f, 24f))
    }
}
