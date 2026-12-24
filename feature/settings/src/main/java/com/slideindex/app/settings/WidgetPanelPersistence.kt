package com.slideindex.app.settings

import com.slideindex.app.widget.WidgetPanelPage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class WidgetPanelPersistence @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val applicationScope: CoroutineScope,
) {
    // 串行化所有整页写盘：多个 schedulePersist 并发时若不排队，后发起的旧快照可能先落盘、
    // 或先发起的新快照被旧快照覆盖（表现为刚加入的条目随机消失）。按调用顺序落盘即可消除该竞态。
    private val writeMutex = Mutex()

    fun schedulePersist(pages: List<WidgetPanelPage>) {
        val stack = Throwable().stackTrace.drop(1).take(12)
            .joinToString(" | ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        android.util.Log.w(
            "WidgetPanelProbe",
            "⑨ schedulePersist count=${pages.sumOf { it.items.size }} ids=" +
                pages.flatMap { p -> p.items.map { it.appWidgetId.toString() } }.joinToString(",") +
                "\n    caller=$stack",
        )
        applicationScope.launch {
            writeMutex.withLock {
                settingsRepository.setWidgetPanelPages(pages)
            }
        }
    }

    suspend fun persistNow(pages: List<WidgetPanelPage>) {
        writeMutex.withLock {
            settingsRepository.setWidgetPanelPages(pages)
        }
    }

    /** 事务内删除单个条目，避免浮层滞后整页快照覆盖掉其它新增条目。 */
    fun scheduleRemoveItem(pageId: Long, appWidgetId: Int) {
        applicationScope.launch {
            writeMutex.withLock {
                settingsRepository.removeWidgetPanelItem(pageId, appWidgetId)
            }
        }
    }
}
