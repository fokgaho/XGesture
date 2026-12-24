package com.slideindex.app.settings

import com.slideindex.app.widget.WidgetPanelPage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Singleton
class WidgetPanelPersistence @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val applicationScope: CoroutineScope,
) {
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
            settingsRepository.setWidgetPanelPages(pages)
        }
    }

    suspend fun persistNow(pages: List<WidgetPanelPage>) {
        settingsRepository.setWidgetPanelPages(pages)
    }
}
