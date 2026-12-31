package com.slideindex.app.overlay.layout

import com.slideindex.app.overlay.PanelSide

/** Minimal host surface for task switcher panel geometry. */
interface TaskSwitcherLayoutHost : OverlayPanelLayoutHost {
    /**
     * 任务切换器实际排版侧：默认等于 [side]；嵌入快速启动器面板时由宿主覆盖为
     * 快速启动器的实际布局侧（镜像到右侧时触发侧仍是左侧，不能沿用 side()）。
     */
    fun taskSwitcherLayoutSide(): PanelSide = side()
}
