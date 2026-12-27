package com.slideindex.app.launcher

import android.content.Intent
import com.slideindex.app.gesture.GestureAction
import com.slideindex.app.gesture.GestureActionType
import com.slideindex.app.gesture.LaunchWindowMode
import com.slideindex.app.gesture.SlotPickerKind
import com.slideindex.app.gesture.sanitizeForSlotPicker
import com.slideindex.app.gesture.normalized

enum class QuickLauncherItemType(val id: Int) {
    APP(0),
    SHORTCUT(1),
    WIDGET(2),
    FOLDER(3),
    ACTION(4),
    ;

    companion object {
        fun fromId(id: Int): QuickLauncherItemType =
            entries.firstOrNull { it.id == id } ?: APP
    }
}

/**
 * 应用条目 / 启动动作的目标：主实例（user 0）或某个分身空间。
 *
 * 编码只用于 payload 字符串：主实例保持裸包名（旧数据完全兼容），
 * 分身追加 `\u0002<userId>`；包名本身不可能包含控制字符，解析无歧义。
 */
data class AppTarget(
    val packageName: String,
    val cloneUserId: Int = 0,
) {
    val isClone: Boolean get() = cloneUserId > 0

    companion object {
        private const val CLONE_SEP = "\u0002"

        fun encode(packageName: String, cloneUserId: Int): String =
            if (cloneUserId > 0) "$packageName$CLONE_SEP$cloneUserId" else packageName

        fun parse(payload: String): AppTarget {
            if (payload.isEmpty()) return AppTarget(payload)
            val sep = payload.lastIndexOf(CLONE_SEP)
            if (sep <= 0 || sep >= payload.lastIndex) return AppTarget(payload)
            val userId = payload.substring(sep + 1).toIntOrNull()
            if (userId == null || userId <= 0) return AppTarget(payload)
            return AppTarget(payload.substring(0, sep), userId)
        }
    }
}

/** 快速启动器长按菜单里的一项：自定义名称 + 动作 + 窗口模式。 */
data class QuickLauncherMenuItem(
    val label: String = "",
    val actionPayload: String = "",
    val launchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
)

data class QuickLauncherItem(
    val type: QuickLauncherItemType,
    val payload: String,
    val label: String = "",
    /**
     * 蜂窝启动器专用：以 pitch（图标大小 + 间距）为单位的相对坐标，原点 = 面板锚点 / 预览卡中心。
     *
     * 存的是归一化位置而不是像素：改图标大小、间距或屏幕密度时会等比缩放，不会错位。
     * 两个都是 NaN 表示"还没摆过"，读取时由 [HoneycombLauncherCodec.resolvePositions] 补一个空位。
     * 其他面板（快速启动器 / 圆环 / 文件夹）不使用，[QuickLauncherItemCodec] 的通用编码里也不包含。
     */
    val posX: Float = Float.NaN,
    val posY: Float = Float.NaN,
    /** 单击覆盖动作负载（空串表示使用条目默认目标）。 */
    val clickActionPayload: String = "",
    val clickLaunchMode: Int = LAUNCH_MODE_FOLLOW_GLOBAL,
    /** 旧版单长按动作负载（兼容旧数据；新数据用 [longPressMenuItems]）。 */
    val longPressActionPayload: String = "",
    val longPressLaunchMode: Int = LAUNCH_MODE_FOLLOW_GLOBAL,
    /** 长按弹出的快捷菜单列表；空列表且旧字段为空时沿用全局长按策略。 */
    val longPressMenuItems: List<QuickLauncherMenuItem> = emptyList(),
    /** 长按菜单相对图标位置的左右偏移（dp，正数向右）。 */
    val menuOffsetXDp: Int = 0,
    /** 长按菜单相对图标位置的上下偏移（dp，正数向下；旧字段，已改用 [menuPlacement]）。 */
    val menuOffsetYDp: Int = 0,
    /** 长按菜单弹出方向：0 = 图标上方，1 = 图标下方。 */
    val menuPlacement: Int = MENU_PLACEMENT_ABOVE,
    /** 长按菜单触发方式：false = 松手触发（默认），true = 达到长按时长立即触发。 */
    val menuTriggerImmediate: Boolean = false,
    /** 图标上划覆盖动作负载（空串表示不拦截上划）。 */
    val swipeUpActionPayload: String = "",
    val swipeUpLaunchMode: Int = LAUNCH_MODE_FOLLOW_GLOBAL,
    /** 图标下划覆盖动作负载（空串表示不拦截下划）。 */
    val swipeDownActionPayload: String = "",
    val swipeDownLaunchMode: Int = LAUNCH_MODE_FOLLOW_GLOBAL,
    /** 图标双击覆盖动作负载（空串表示不启用双击槽，单击保持零延迟）。 */
    val doubleClickActionPayload: String = "",
    val doubleClickLaunchMode: Int = LAUNCH_MODE_FOLLOW_GLOBAL,
) {
    /** 是否已经有摆放位置（蜂窝专用）。 */
    val hasPosition: Boolean
        get() = !posX.isNaN() && !posY.isNaN() && posX.isFinite() && posY.isFinite()

    val isFolder: Boolean get() = type == QuickLauncherItemType.FOLDER

    /** 是否配置了任何格子覆盖槽（决定是否需要写入扩展字段）。 */
    val hasSlotConfig: Boolean
        get() = clickActionPayload.isNotEmpty() ||
            clickLaunchMode != LAUNCH_MODE_FOLLOW_GLOBAL ||
            longPressActionPayload.isNotEmpty() ||
            longPressLaunchMode != LAUNCH_MODE_FOLLOW_GLOBAL ||
            longPressMenuItems.isNotEmpty() ||
            menuOffsetXDp != 0 ||
            menuOffsetYDp != 0 ||
            menuPlacement != MENU_PLACEMENT_ABOVE ||
            menuTriggerImmediate ||
            swipeUpActionPayload.isNotEmpty() ||
            swipeUpLaunchMode != LAUNCH_MODE_FOLLOW_GLOBAL ||
            swipeDownActionPayload.isNotEmpty() ||
            swipeDownLaunchMode != LAUNCH_MODE_FOLLOW_GLOBAL ||
            doubleClickActionPayload.isNotEmpty() ||
            doubleClickLaunchMode != LAUNCH_MODE_FOLLOW_GLOBAL

    /** 仅 APP 条目有意义；其他类型返回 null。 */
    val appTarget: AppTarget?
        get() = if (type == QuickLauncherItemType.APP) AppTarget.parse(payload) else null

    fun folderItems(): List<QuickLauncherItem> =
        if (type == QuickLauncherItemType.FOLDER) QuickLauncherFolderCodec.decodeFolderPayload(payload) else emptyList()

    fun withFolderItems(items: List<QuickLauncherItem>): QuickLauncherItem =
        if (type == QuickLauncherItemType.FOLDER) copy(payload = QuickLauncherFolderCodec.encodeFolderPayload(items)) else this

    fun withFolderLabel(newLabel: String): QuickLauncherItem =
        copy(label = newLabel)

    /** 生效的长按菜单：新列表优先，旧版单长按动作自动折算成一项。 */
    fun effectiveLongPressMenuItems(): List<QuickLauncherMenuItem> {
        if (longPressMenuItems.isNotEmpty()) return longPressMenuItems
        if (longPressActionPayload.isNotBlank()) {
            return listOf(
                QuickLauncherMenuItem(
                    label = "",
                    actionPayload = longPressActionPayload,
                    launchMode = longPressLaunchMode,
                )
            )
        }
        return emptyList()
    }

    /** 只更新覆盖槽；其余字段（含蜂窝坐标与文件夹 payload）保持不变。 */
    fun withSlotConfig(
        clickActionPayload: String = this.clickActionPayload,
        clickLaunchMode: Int = this.clickLaunchMode,
        longPressActionPayload: String = this.longPressActionPayload,
        longPressLaunchMode: Int = this.longPressLaunchMode,
        longPressMenuItems: List<QuickLauncherMenuItem> = this.longPressMenuItems,
        menuOffsetXDp: Int = this.menuOffsetXDp,
        menuOffsetYDp: Int = this.menuOffsetYDp,
        menuPlacement: Int = this.menuPlacement,
        menuTriggerImmediate: Boolean = this.menuTriggerImmediate,
        swipeUpActionPayload: String = this.swipeUpActionPayload,
        swipeUpLaunchMode: Int = this.swipeUpLaunchMode,
        swipeDownActionPayload: String = this.swipeDownActionPayload,
        swipeDownLaunchMode: Int = this.swipeDownLaunchMode,
        doubleClickActionPayload: String = this.doubleClickActionPayload,
        doubleClickLaunchMode: Int = this.doubleClickLaunchMode,
    ): QuickLauncherItem = copy(
        clickActionPayload = clickActionPayload,
        clickLaunchMode = clickLaunchMode,
        longPressActionPayload = longPressActionPayload,
        longPressLaunchMode = longPressLaunchMode,
        longPressMenuItems = longPressMenuItems,
        menuOffsetXDp = menuOffsetXDp,
        menuOffsetYDp = menuOffsetYDp,
        menuPlacement = menuPlacement,
        menuTriggerImmediate = menuTriggerImmediate,
        swipeUpActionPayload = swipeUpActionPayload,
        swipeUpLaunchMode = swipeUpLaunchMode,
        swipeDownActionPayload = swipeDownActionPayload,
        swipeDownLaunchMode = swipeDownLaunchMode,
        doubleClickActionPayload = doubleClickActionPayload,
        doubleClickLaunchMode = doubleClickLaunchMode,
    )

    companion object {
        const val LAUNCH_MODE_FOLLOW_GLOBAL = 0
        const val LAUNCH_MODE_FULLSCREEN = 1
        const val LAUNCH_MODE_FREEFORM = 5
        const val MENU_PLACEMENT_ABOVE = 0
        const val MENU_PLACEMENT_BELOW = 1
        fun app(packageName: String, label: String = "", cloneUserId: Int = 0) =
            QuickLauncherItem(
                QuickLauncherItemType.APP,
                AppTarget.encode(packageName, cloneUserId),
                label,
            )

        fun folder(label: String = "", items: List<QuickLauncherItem> = emptyList()) =
            QuickLauncherItem(
                QuickLauncherItemType.FOLDER,
                QuickLauncherFolderCodec.encodeFolderPayload(items),
                label,
            )

        fun shortcut(componentFlat: String, label: String = "") =
            QuickLauncherItem(QuickLauncherItemType.SHORTCUT, componentFlat, label)

        fun intentShortcut(intentUri: String, label: String = "", hostPackage: String? = null) =
            QuickLauncherItem(
                QuickLauncherItemType.SHORTCUT,
                "${QuickLauncherItemCodec.INTENT_PAYLOAD_PREFIX}${
                    QuickLauncherItemCodec.encodeIntentPayloadBody(intentUri, hostPackage)
                }",
                label,
            )

        fun intentShortcuts(intentUris: List<String>, label: String = "", hostPackage: String? = null) =
            QuickLauncherItem(
                QuickLauncherItemType.SHORTCUT,
                "${QuickLauncherItemCodec.INTENT_LIST_PAYLOAD_PREFIX}${
                    intentUris.joinToString(QuickLauncherItemCodec.INTENT_LIST_SEP) {
                        QuickLauncherItemCodec.encodeIntentPayloadBody(it, hostPackage)
                    }
                }",
                label,
            )

        fun dynamicShortcut(packageName: String, shortcutId: String, label: String = "") =
            QuickLauncherItem(
                QuickLauncherItemType.SHORTCUT,
                "$packageName${QuickLauncherItemCodec.SHORTCUT_PAYLOAD_SEP}$shortcutId",
                label,
            )

        fun action(action: GestureAction, label: String = "") =
            QuickLauncherItem(
                QuickLauncherItemType.ACTION,
                QuickLauncherItemCodec.encodeActionPayload(
                    action.sanitizeForSlotPicker(SlotPickerKind.QuickLauncher),
                ),
                label,
            )

        fun widget(appWidgetId: Int, label: String = "") =
            QuickLauncherItem(QuickLauncherItemType.WIDGET, appWidgetId.toString(), label)
    }
}

object QuickLauncherFolderCodec {
    private const val FOLDER_ITEM_SEP = "\u001A"
    private const val FOLDER_FIELD_SEP = "\u0019"

    fun encodeFolderPayload(items: List<QuickLauncherItem>): String {
        if (items.isEmpty()) return ""
        val validItems = items.filter { it.type != QuickLauncherItemType.FOLDER }
        if (validItems.isEmpty()) return ""
        return validItems.joinToString(FOLDER_ITEM_SEP) { item ->
            val base = "${item.type.id}$FOLDER_FIELD_SEP${item.payload}$FOLDER_FIELD_SEP${item.label}"
            if (item.hasSlotConfig) {
                "$base$FOLDER_FIELD_SEP${QuickLauncherItemCodec.encodeSlotFields(item)}"
            } else {
                base
            }
        }
    }

    fun decodeFolderPayload(payload: String): List<QuickLauncherItem> {
        if (payload.isBlank()) return emptyList()
        return payload.split(FOLDER_ITEM_SEP).mapNotNull { raw ->
            if (raw.isBlank()) return@mapNotNull null
            val parts = raw.split(FOLDER_FIELD_SEP, limit = 4)
            if (parts.size < 3) return@mapNotNull null
            val typeId = parts[0].toIntOrNull() ?: return@mapNotNull null
            if (typeId == QuickLauncherItemType.FOLDER.id) return@mapNotNull null
            val type = QuickLauncherItemType.fromId(typeId)
            val itemPayload = parts[1]
            val slots = parts.getOrNull(3)?.let { QuickLauncherItemCodec.decodeSlotFields(it) }
            val label = if (slots == null && parts.size == 4) {
                "${parts[2]}$FOLDER_FIELD_SEP${parts[3]}"
            } else {
                parts[2]
            }
            QuickLauncherItemCodec.withSlotFields(
                type = type,
                payload = itemPayload,
                label = label,
                slots = slots,
            )
        }
    }
}

object QuickLauncherItemCodec {
    private const val SEP = "\u001E"
    const val SHORTCUT_PAYLOAD_SEP = "\u001C"
    const val INTENT_PAYLOAD_PREFIX = "i:"
    const val INTENT_LIST_PAYLOAD_PREFIX = "is:"
    const val INTENT_LIST_SEP = "\u001F"

    /** 「启动应用」动作正文里包名与启动形态 id 的分隔符。 */
    const val LAUNCH_WINDOW_MODE_SEP = "\u001D"

    /** 扩展槽字段转义符；旧数据不会包含它，可安全区分转义序列。 */
    private const val SLOT_ESC = "\u0018"
    private val SLOT_ESCAPES = mapOf(
        '\u0018' to '0',
        '\u0019' to '1',
        '\u001A' to '2',
        '\u001E' to '3',
        '\u001F' to '4',
        '\u001B' to '5',
        '\u001C' to '6',
        '\u001D' to '7',
    )
    private const val MENU_ITEM_SEP = "\u001B"
    private const val MENU_FIELD_SEP = "\u001C"
    private val SLOT_UNESCAPES = SLOT_ESCAPES.entries.associate { (k, v) -> v to k }

    data class SlotFields(
        val clickActionPayload: String = "",
        val clickLaunchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        val longPressActionPayload: String = "",
        val longPressLaunchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        val swipeUpActionPayload: String = "",
        val swipeUpLaunchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        val swipeDownActionPayload: String = "",
        val swipeDownLaunchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        val longPressMenuItems: List<QuickLauncherMenuItem> = emptyList(),
        val menuOffsetXDp: Int = 0,
        val menuOffsetYDp: Int = 0,
        val menuPlacement: Int = QuickLauncherItem.MENU_PLACEMENT_ABOVE,
        val menuTriggerImmediate: Boolean = false,
        val doubleClickActionPayload: String = "",
        val doubleClickLaunchMode: Int = QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
    )

    private fun escapeSlotField(value: String): String {
        if (value.none { it in SLOT_ESCAPES }) return value
        return buildString(value.length + 8) {
            for (ch in value) {
                val escaped = SLOT_ESCAPES[ch]
                if (escaped != null) append(SLOT_ESC).append(escaped) else append(ch)
            }
        }
    }

    private fun unescapeSlotField(value: String): String {
        if (SLOT_ESC !in value) return value
        return buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == SLOT_ESC[0] && i + 1 < value.length) {
                    val unescaped = SLOT_UNESCAPES[value[i + 1]]
                    if (unescaped != null) {
                        append(unescaped)
                        i += 2
                        continue
                    }
                }
                append(ch)
                i++
            }
        }
    }

    private fun encodeMenuItems(items: List<QuickLauncherMenuItem>): String =
        items.joinToString(MENU_ITEM_SEP) { entry ->
            listOf(
                escapeSlotField(entry.label),
                escapeSlotField(entry.actionPayload),
                entry.launchMode.toString(),
            ).joinToString(MENU_FIELD_SEP)
        }

    private fun decodeMenuItems(raw: String): List<QuickLauncherMenuItem> {
        if (raw.isEmpty()) return emptyList()
        return raw.split(MENU_ITEM_SEP).mapNotNull { part ->
            val fields = part.split(MENU_FIELD_SEP, limit = 3)
            if (fields.size != 3) return@mapNotNull null
            val payload = unescapeSlotField(fields[1])
            if (payload.isBlank()) return@mapNotNull null
            QuickLauncherMenuItem(
                label = unescapeSlotField(fields[0]),
                actionPayload = payload,
                launchMode = fields[2].toIntOrNull() ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            )
        }
    }

    /** 8 个固定槽字段 + 长按菜单列表 + 菜单显示参数 + 双击槽字段，按固定顺序以 [SEP] 拼接，供面板条目与文件夹子项共用。 */
    fun encodeSlotFields(item: QuickLauncherItem): String = listOf(
        escapeSlotField(item.clickActionPayload),
        item.clickLaunchMode.toString(),
        escapeSlotField(item.longPressActionPayload),
        item.longPressLaunchMode.toString(),
        escapeSlotField(item.swipeUpActionPayload),
        item.swipeUpLaunchMode.toString(),
        escapeSlotField(item.swipeDownActionPayload),
        item.swipeDownLaunchMode.toString(),
        encodeMenuItems(item.longPressMenuItems),
        item.menuOffsetXDp.toString(),
        item.menuOffsetYDp.toString(),
        item.menuPlacement.toString(),
        if (item.menuTriggerImmediate) "1" else "0",
        escapeSlotField(item.doubleClickActionPayload),
        item.doubleClickLaunchMode.toString(),
    ).joinToString(SEP)

    fun decodeSlotFields(raw: String): SlotFields? {
        val parts = raw.split(SEP)
        if (parts.size !in 8..15) return null
        return SlotFields(
            clickActionPayload = unescapeSlotField(parts[0]),
            clickLaunchMode = parts[1].toIntOrNull() ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            longPressActionPayload = unescapeSlotField(parts[2]),
            longPressLaunchMode = parts[3].toIntOrNull() ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            swipeUpActionPayload = unescapeSlotField(parts[4]),
            swipeUpLaunchMode = parts[5].toIntOrNull() ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            swipeDownActionPayload = unescapeSlotField(parts[6]),
            swipeDownLaunchMode = parts[7].toIntOrNull() ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
            longPressMenuItems = parts.getOrNull(8)?.let { decodeMenuItems(it) }.orEmpty(),
            menuOffsetXDp = parts.getOrNull(9)?.toIntOrNull() ?: 0,
            menuOffsetYDp = parts.getOrNull(10)?.toIntOrNull() ?: 0,
            menuPlacement = parts.getOrNull(11)?.toIntOrNull() ?: QuickLauncherItem.MENU_PLACEMENT_ABOVE,
            menuTriggerImmediate = parts.getOrNull(12)?.let { it == "1" } ?: false,
            doubleClickActionPayload = parts.getOrNull(13)?.let { unescapeSlotField(it) }.orEmpty(),
            doubleClickLaunchMode = parts.getOrNull(14)?.toIntOrNull()
                ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        )
    }

    fun withSlotFields(
        type: QuickLauncherItemType,
        payload: String,
        label: String,
        slots: SlotFields?,
    ): QuickLauncherItem = QuickLauncherItem(
        type = type,
        payload = payload,
        label = label,
        clickActionPayload = slots?.clickActionPayload.orEmpty(),
        clickLaunchMode = slots?.clickLaunchMode ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        longPressActionPayload = slots?.longPressActionPayload.orEmpty(),
        longPressLaunchMode = slots?.longPressLaunchMode ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        longPressMenuItems = slots?.longPressMenuItems.orEmpty(),
        menuOffsetXDp = slots?.menuOffsetXDp ?: 0,
        menuOffsetYDp = slots?.menuOffsetYDp ?: 0,
        menuPlacement = slots?.menuPlacement ?: QuickLauncherItem.MENU_PLACEMENT_ABOVE,
        menuTriggerImmediate = slots?.menuTriggerImmediate ?: false,
        swipeUpActionPayload = slots?.swipeUpActionPayload.orEmpty(),
        swipeUpLaunchMode = slots?.swipeUpLaunchMode ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        swipeDownActionPayload = slots?.swipeDownActionPayload.orEmpty(),
        swipeDownLaunchMode = slots?.swipeDownLaunchMode ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
        doubleClickActionPayload = slots?.doubleClickActionPayload.orEmpty(),
        doubleClickLaunchMode = slots?.doubleClickLaunchMode ?: QuickLauncherItem.LAUNCH_MODE_FOLLOW_GLOBAL,
    )

    fun encode(item: QuickLauncherItem): String {
        // 文件夹 payload 里嵌着子项编码（含 SEP 等控制符）：外层必须转义，
        // 否则外层按 SEP 拆分时会截断 payload，文件夹标题变乱码、子项槽位丢失。
        val payload = if (item.type == QuickLauncherItemType.FOLDER) escapeSlotField(item.payload) else item.payload
        val base = listOf(item.type.id, payload, item.label).joinToString(SEP)
        return if (item.hasSlotConfig) "$base$SEP${encodeSlotFields(item)}" else base
    }

    fun decode(raw: String): QuickLauncherItem? {
        val parts = raw.split(SEP, limit = 4)
        if (parts.size < 3) return null
        val typeId = parts[0].toIntOrNull() ?: return null
        val type = QuickLauncherItemType.fromId(typeId)
        // 旧版文件夹 payload 未转义，里面一定带原始 FOLDER 分隔符（\u0019/\u001A）；
        // 新版整段转义后不会出现原始 \u0019/\u001A。命中旧格式时用首尾 SEP 还原完整 payload 与 label。
        if (type == QuickLauncherItemType.FOLDER &&
            (raw.contains('\u0019') || raw.contains('\u001A'))
        ) {
            val firstSep = raw.indexOf(SEP)
            val lastSep = raw.lastIndexOf(SEP)
            if (firstSep > 0 && lastSep > firstSep) {
                val legacyPayload = raw.substring(firstSep + 1, lastSep)
                val legacyLabel = raw.substring(lastSep + 1)
                return withSlotFields(type, legacyPayload, legacyLabel, null)
            }
        }
        val slots = parts.getOrNull(3)?.let { decodeSlotFields(it) }
        val label = if (slots == null && parts.size == 4) {
            "${parts[2]}$SEP${parts[3]}"
        } else {
            parts[2]
        }
        val payload = if (type == QuickLauncherItemType.FOLDER) {
            unescapeSlotField(parts[1])
        } else {
            parts[1]
        }
        return withSlotFields(type, payload, label, slots)
    }

    fun encodeActionPayload(action: GestureAction): String =
        "${action.type.id}$SHORTCUT_PAYLOAD_SEP${encodeActionBody(action)}"

    fun parseActionPayload(payload: String): GestureAction? {
        val index = payload.indexOf(SHORTCUT_PAYLOAD_SEP)
        if (index < 0) return parseStrippedActionPayload(payload)
        val typeId = payload.substring(0, index).toIntOrNull() ?: return null
        val body = payload.substring(index + 1)
        val type = GestureActionType.fromId(typeId)
        return decodeActionBody(type, body)?.normalized()
    }

    /**
     * 兼容被历史 bug 洗掉分隔符的动作负载。
     *
     * 2026-12 的小组件页面编码（WidgetPanelCodec）曾把 `intentUri` 里的 `\u001C` 删掉，
     * 使动作负载从 `<typeId>\u001C<正文>` 变成 `<typeId><正文>`；更早的格子动作只存数字 `typeId`。
     * 这里仅恢复**无歧义**的一类：开头只有一位数字（typeId 只可能是它），其余是正文（可为空）。
     * 多位数字开头时无法区分「typeId 前缀」和「正文开头的数字」，不猜，返回 null，避免误执行别的动作。
     */
    private fun parseStrippedActionPayload(payload: String): GestureAction? {
        if (payload.isEmpty() || !payload[0].isDigit()) return null
        if (payload.length > 1 && payload[1].isDigit()) return null
        val type = GestureActionType.fromStoredId(payload[0] - '0') ?: return null
        if (type == GestureActionType.NONE) return null
        return decodeActionBody(type, payload.substring(1))?.normalized()
    }

    /**
     * 动作正文编码。除「启动应用」外与 `action.payload` 一致；
     * 「启动应用」按 `包名[\u0002userId][\u001D启动形态]` 编码：克隆 id 在前、启动形态在后，
     * 旧数据两种后缀都没有，按「主实例 + 跟随全局」解析。
     *
     * 自带动作类型字段的编码器（如 [com.slideindex.app.gesture.GestureRuleCodec]）应直接复用本函数，
     * 不要另写一份正文编码，否则「启动应用」的启动形态会在该存储路径上静默丢失。
     */
    fun encodeActionBody(action: GestureAction): String {
        if (action !is GestureAction.LaunchApp) return action.payload
        val body = AppTarget.encode(action.packageName, action.cloneUserId)
        val mode = action.windowMode
        if (mode == LaunchWindowMode.FOLLOW_GLOBAL) return body
        return "$body$LAUNCH_WINDOW_MODE_SEP${mode.id}"
    }

    /** [encodeActionBody] 的逆操作；无后缀或后缀畸形时按主实例 / [LaunchWindowMode.FOLLOW_GLOBAL] 解析。 */
    fun decodeActionBody(type: GestureActionType, body: String): GestureAction? {
        if (type != GestureActionType.LAUNCH_APP) return GestureAction.from(type, body)
        var payload = body
        var mode = LaunchWindowMode.FOLLOW_GLOBAL
        val modeIndex = payload.lastIndexOf(LAUNCH_WINDOW_MODE_SEP)
        if (modeIndex > 0) {
            val modeId = payload.substring(modeIndex + 1).toIntOrNull()
            val parsedMode = modeId?.let(LaunchWindowMode::fromId)
            if (parsedMode != null && parsedMode.id == modeId) {
                mode = parsedMode
            }
            // 与旧版一致：后缀畸形也剥掉，只按剩余正文解析（否则包名里会混进启动形态）。
            payload = payload.substring(0, modeIndex)
        }
        val target = AppTarget.parse(payload)
        return GestureAction.LaunchApp(target.packageName, mode, target.cloneUserId)
    }

    fun sanitizeOverlayTapItem(item: QuickLauncherItem): QuickLauncherItem = when (item.type) {
        QuickLauncherItemType.ACTION -> {
            val action = parseActionPayload(item.payload)?.sanitizeForSlotPicker(SlotPickerKind.OverlayTap)
                ?: return item
            item.copy(payload = encodeActionPayload(action))
        }
        QuickLauncherItemType.FOLDER -> item.withFolderItems(
            item.folderItems().map { sanitizeOverlayTapItem(it) },
        )
        else -> item
    }

    fun sanitizeOverlayTapItems(items: List<QuickLauncherItem>): List<QuickLauncherItem> =
        items.map { sanitizeOverlayTapItem(it) }

    fun sanitizeQuickLauncherItem(item: QuickLauncherItem): QuickLauncherItem = when (item.type) {
        QuickLauncherItemType.ACTION -> {
            val action = parseActionPayload(item.payload)
                ?.sanitizeForSlotPicker(SlotPickerKind.QuickLauncher)
                ?: return item
            item.copy(payload = encodeActionPayload(action))
        }
        QuickLauncherItemType.FOLDER -> item.withFolderItems(
            item.folderItems().map { sanitizeQuickLauncherItem(it) },
        )
        else -> item
    }

    fun sanitizeQuickLauncherItems(items: List<QuickLauncherItem>): List<QuickLauncherItem> =
        items.map { sanitizeQuickLauncherItem(it) }

    fun actionKey(action: GestureAction): String = encodeActionPayload(action)

    /**
     * 把已编码内容里指向 [removedPanelId] 的「打开快速启动器」动作改写到 [fallbackPanelId]。
     *
     * 设置层里同一个动作有两种落库形态，都要覆盖：
     * - 动作负载：`<动作 id>\u001C<面板 id>`（快速启动器条目、伸展面板、悬浮球手势等）
     * - 手势规则相邻字段：`<动作 id>\u001F<面板 id>`（GestureRuleCodec 的字段分隔符）
     *
     * 只做精确匹配：命中后面板 id 之后出现的字符不能仍属于 id 字符，
     * 避免把「同前缀但更长」的面板 id 误伤。
     */
    fun remapPanelReferences(raw: String, removedPanelId: String, fallbackPanelId: String): String {
        if (raw.isEmpty() || removedPanelId.isEmpty() || removedPanelId == fallbackPanelId) return raw
        if (removedPanelId !in raw) return raw
        var result = raw
        for (separator in PANEL_REFERENCE_SEPARATORS) {
            result = replacePanelReference(result, separator, removedPanelId, fallbackPanelId)
        }
        return result
    }

    fun remapPanelReferences(
        values: Set<String>,
        removedPanelId: String,
        fallbackPanelId: String,
    ): Set<String> {
        if (values.isEmpty()) return values
        if (removedPanelId.isEmpty() || removedPanelId == fallbackPanelId) return values
        if (values.none { removedPanelId in it }) return values
        return values.mapTo(LinkedHashSet(values.size)) {
            remapPanelReferences(it, removedPanelId, fallbackPanelId)
        }
    }

    private val PANEL_REFERENCE_SEPARATORS = listOf(SHORTCUT_PAYLOAD_SEP, LIST_SEP)

    private fun replacePanelReference(
        raw: String,
        separator: String,
        removedPanelId: String,
        fallbackPanelId: String,
    ): String {
        val replacement = "${GestureActionType.QUICK_LAUNCHER.id}$separator$fallbackPanelId"
        val needle = "${GestureActionType.QUICK_LAUNCHER.id}$separator$removedPanelId"
        var index = raw.indexOf(needle)
        if (index < 0) return raw
        val builder = StringBuilder(raw.length + replacement.length)
        var cursor = 0
        while (index >= 0) {
            val end = index + needle.length
            builder.append(raw, cursor, index)
            if (end >= raw.length || !isPanelIdChar(raw[end])) {
                builder.append(replacement)
            } else {
                // 命中的是「同前缀但更长」的面板 id，原样保留。
                builder.append(raw, index, end)
            }
            cursor = end
            index = raw.indexOf(needle, end)
        }
        builder.append(raw, cursor, raw.length)
        return builder.toString()
    }

    private fun isPanelIdChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '-' || char == '_'

    fun parseIntentPayload(payload: String): String? {
        if (!payload.startsWith(INTENT_PAYLOAD_PREFIX)) return null
        val body = payload.removePrefix(INTENT_PAYLOAD_PREFIX).takeIf { it.isNotBlank() } ?: return null
        return extractIntentUriFromBody(body)
    }

    fun parseIntentListPayload(payload: String): List<String>? {
        if (!payload.startsWith(INTENT_LIST_PAYLOAD_PREFIX)) return null
        return payload.removePrefix(INTENT_LIST_PAYLOAD_PREFIX)
            .split(INTENT_LIST_SEP)
            .mapNotNull { part -> part.takeIf { it.isNotBlank() }?.let { extractIntentUriFromBody(it) } }
            .takeIf { it.isNotEmpty() }
    }

    fun encodeIntentPayloadBody(intentUri: String, hostPackage: String? = null): String {
        if (hostPackage.isNullOrBlank()) return intentUri
        return "$hostPackage$SHORTCUT_PAYLOAD_SEP$intentUri"
    }

    private fun extractIntentUriFromBody(body: String): String {
        val sep = body.indexOf(SHORTCUT_PAYLOAD_SEP)
        if (sep <= 0) return body
        val prefix = body.substring(0, sep)
        if (prefix.contains('.') && !prefix.startsWith("#")) {
            return body.substring(sep + 1)
        }
        return body
    }

    private fun parseIntentHostPackage(payload: String): String? {
        if (!payload.startsWith(INTENT_PAYLOAD_PREFIX)) return null
        return parseIntentHostPackageBody(payload.removePrefix(INTENT_PAYLOAD_PREFIX))
    }

    private fun parseIntentHostPackageBody(body: String): String? {
        val sep = body.indexOf(SHORTCUT_PAYLOAD_SEP)
        if (sep <= 0) return null
        val prefix = body.substring(0, sep)
        return prefix.takeIf { it.contains('.') && !it.startsWith("#") }
    }

    fun shortcutItemKey(item: QuickLauncherItem): String? {
        if (item.type != QuickLauncherItemType.SHORTCUT) return null
        parseIntentListPayload(item.payload)?.let { uris ->
            return "intents:${uris.joinToString(INTENT_LIST_SEP)}"
        }
        parseIntentPayload(item.payload)?.let { return "intent:$it" }
        parseShortcutPayload(item.payload)?.let { (pkg, id) ->
            return shortcutKey(pkg, id)
        }
        return item.payload.takeIf { it.isNotBlank() }
    }

    fun shortcutToggleKey(packageName: String, shortcutId: String, intentUris: List<String>? = null): String {
        intentUris?.let { uris ->
            return if (uris.size == 1) "intent:${uris[0]}" else "intents:${uris.joinToString(INTENT_LIST_SEP)}"
        }
        return shortcutKey(packageName, shortcutId)
    }

    fun parseShortcutPayload(payload: String): Pair<String, String>? {
        val index = payload.indexOf(SHORTCUT_PAYLOAD_SEP)
        if (index <= 0 || index >= payload.lastIndex) return null
        val packageName = payload.substring(0, index)
        val shortcutId = payload.substring(index + 1)
        if (packageName.isBlank() || shortcutId.isBlank()) return null
        return packageName to shortcutId
    }

    fun resolveHostPackageName(
        payload: String,
        fallbackPackageForIntentUri: (String) -> String? = { null },
    ): String? {
        if (payload.startsWith(INTENT_PAYLOAD_PREFIX)) {
            parseIntentHostPackage(payload)?.let { return it }
            parseIntentPayload(payload)?.let { uri ->
                packageNameFromIntentUri(uri)?.let { return it }
                fallbackPackageForIntentUri(uri)?.let { return it }
            }
            return null
        }
        if (payload.startsWith(INTENT_LIST_PAYLOAD_PREFIX)) {
            val body = payload.removePrefix(INTENT_LIST_PAYLOAD_PREFIX)
            body.split(INTENT_LIST_SEP).firstOrNull { it.isNotBlank() }?.let { part ->
                parseIntentHostPackageBody(part)?.let { return it }
                extractIntentUriFromBody(part).let { uri ->
                    packageNameFromIntentUri(uri)?.let { return it }
                    fallbackPackageForIntentUri(uri)?.let { return it }
                }
            }
            return null
        }
        parseShortcutPayload(payload)?.first?.let { return it }
        if (payload.startsWith("c:")) {
            val componentFlat = payload.removePrefix("c:").substringBefore('\u001D')
            return packageNameFromComponentFlat(componentFlat)
        }
        if ('/' in payload) {
            return packageNameFromComponentFlat(payload.substringBefore('/'))
        }
        return null
    }

    private fun packageNameFromComponentFlat(componentFlat: String): String? =
        componentFlat.trim().takeIf { it.isNotBlank() }

    private fun packageNameFromIntentUri(uri: String): String? = runCatching {
        val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        intent.`package`?.takeIf { it.isNotBlank() }
            ?: intent.component?.packageName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: packageNameFromIntentUriText(uri)

    private fun packageNameFromIntentUriText(uri: String): String? {
        Regex("""(?:^|;)package=([^;]+)""").find(uri)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        Regex("""(?:^|;)component=([^;/]+)""").find(uri)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return null
    }

    fun shortcutKey(packageName: String, shortcutId: String): String =
        "$packageName$SHORTCUT_PAYLOAD_SEP$shortcutId"

    private const val LIST_SEP = "\u001F"

    fun encodeAll(items: List<QuickLauncherItem>): Set<String> =
        if (items.isEmpty()) emptySet() else setOf(items.joinToString(LIST_SEP) { encode(it) })

    fun decodeAll(raw: Set<String>): List<QuickLauncherItem> {
        if (raw.isEmpty()) return emptyList()
        return if (raw.size == 1) {
            decodeConcatenatedItems(raw.first())
        } else {
            raw.mapNotNull { decode(it) }
        }
    }

    /**
     * 多项 blob 用 [LIST_SEP] 拼接；项内 payload（如带显示名的 OPEN_LINK）也可能含 \\u001F，
     * 仅在「下一项」边界（[LIST_SEP] + typeId + [SEP]）处切开。
     */
    private fun decodeConcatenatedItems(blob: String): List<QuickLauncherItem> {
        if (blob.isBlank()) return emptyList()
        val splitIndices = mutableListOf<Int>()
        var searchFrom = 0
        while (searchFrom < blob.length) {
            val sepIndex = blob.indexOf(LIST_SEP, searchFrom)
            if (sepIndex < 0) break
            if (isEncodedItemBoundary(blob, sepIndex)) {
                splitIndices.add(sepIndex)
            }
            searchFrom = sepIndex + LIST_SEP.length
        }
        if (splitIndices.isEmpty()) {
            return listOfNotNull(decode(blob))
        }
        val items = mutableListOf<QuickLauncherItem>()
        var start = 0
        for (splitAt in splitIndices) {
            decode(blob.substring(start, splitAt))?.let { items.add(it) }
            start = splitAt + LIST_SEP.length
        }
        decode(blob.substring(start))?.let { items.add(it) }
        return items
    }

    private fun isEncodedItemBoundary(blob: String, listSepIndex: Int): Boolean {
        val afterListSep = listSepIndex + LIST_SEP.length
        if (afterListSep >= blob.length) return false
        val typeChar = blob[afterListSep]
        if (typeChar !in '0'..'9') return false
        val typeId = typeChar.code - '0'.code
        if (QuickLauncherItemType.entries.none { it.id == typeId }) return false
        val fieldSepIndex = afterListSep + 1
        return fieldSepIndex < blob.length && blob[fieldSepIndex] == SEP[0]
    }
}

/** 是否在图标右下角显示快捷方式角标（蜂窝启动器、快速启动器共用）。 */
fun QuickLauncherItem.showsShortcutBadge(): Boolean =
    type == QuickLauncherItemType.SHORTCUT ||
        (type == QuickLauncherItemType.ACTION && payload.startsWith("action:"))

/**
 * 是否在图标右下角显示「运行宏」角标。
 *
 * 宏格子显示的是目标 App 的图标（见 `MacroTargetIconResolver`），
 * 不额外标一下就和「打开这个 App」长得一样；快捷方式 / Shell 命令各有自己的角标，
 * 宏属于同一类"有额外行为"的条目，所以用第三枚角标区分。
 */
fun QuickLauncherItem.showsMacroBadge(): Boolean {
    if (type != QuickLauncherItemType.ACTION) return false
    return QuickLauncherItemCodec.parseActionPayload(payload) is GestureAction.RunMacro
}

/**
 * 将索引 [from] 处的图标合并到索引 [target] 处的图标/文件夹中。
 * 若 [from] 本身是文件夹，则拒绝合并以防止嵌套。
 */
fun List<QuickLauncherItem>.mergeIntoFolder(
    from: Int,
    target: Int,
    defaultFolderLabel: String = "",
): List<QuickLauncherItem> {
    if (from == target || from !in indices || target !in indices) return this
    val fromItem = this[from]
    val targetItem = this[target]
    if (fromItem.isFolder) return this

    val mergedFolder = if (targetItem.isFolder) {
        targetItem.withFolderItems(targetItem.folderItems() + fromItem)
    } else {
        QuickLauncherItem.folder(
            label = defaultFolderLabel,
            items = listOf(targetItem, fromItem),
        )
    }

    return mapIndexedNotNull { index, item ->
        when (index) {
            from -> null
            target -> mergedFolder
            else -> item
        }
    }
}

/**
 * 用 [children] 替换索引 [index] 处文件夹的子项。
 * [index] 越界或不是文件夹时原样返回，避免调用方拿着过期索引改到别的条目上。
 */
fun List<QuickLauncherItem>.withFolderChildren(
    index: Int,
    children: List<QuickLauncherItem>,
): List<QuickLauncherItem> {
    if (index !in indices) return this
    val folder = this[index]
    if (!folder.isFolder) return this
    return toMutableList().also { it[index] = folder.withFolderItems(children) }
}

/** 重命名索引 [index] 处的文件夹；名称留空表示沿用默认文案。 */
fun List<QuickLauncherItem>.renameFolder(index: Int, name: String): List<QuickLauncherItem> {
    if (index !in indices) return this
    val folder = this[index]
    if (!folder.isFolder) return this
    return toMutableList().also { it[index] = folder.withFolderLabel(name) }
}

/** 解散索引 [index] 处的文件夹：子项按原顺序摊回根列表，空文件夹则直接移除。 */
fun List<QuickLauncherItem>.dissolveFolder(index: Int): List<QuickLauncherItem> {
    if (index !in indices) return this
    val folder = this[index]
    if (!folder.isFolder) return this
    return toMutableList().also { list ->
        list.removeAt(index)
        list.addAll(index, folder.folderItems())
    }
}

/**
 * 取 [folderIndex] 处文件夹的子项；索引越界或不是文件夹时返回自身（面板根列表）。
 * 添加流程用它把「已添加」状态与写入目标一起切到目标文件夹。
 */
fun List<QuickLauncherItem>.resolveFolderItems(folderIndex: Int): List<QuickLauncherItem> =
    if (folderIndex in indices && this[folderIndex].isFolder) this[folderIndex].folderItems() else this

/**
 * 把 [newItems] 写回 [folderIndex] 处文件夹；[folderIndex] 为负表示写面板根列表。
 * 索引失效（文件夹已被解散/删除）时原样返回，避免把子项写到根列表上。
 */
fun List<QuickLauncherItem>.withItemsAtFolder(
    folderIndex: Int,
    newItems: List<QuickLauncherItem>,
): List<QuickLauncherItem> {
    if (folderIndex < 0) return newItems
    if (folderIndex !in indices || !this[folderIndex].isFolder) return this
    return withFolderChildren(folderIndex, newItems)
}
