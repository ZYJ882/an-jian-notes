package com.example.anjiannotes.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 单篇笔记「显示格式」的手动覆盖。
 *
 * 数据库里只有 `isMarkdown` 一个布尔值，无法区分「从没手动选过」和「手动选了纯文本」：
 * 两种情况的 `isMarkdown` 都是 false，但前者应当继续按内容特征自动识别，后者必须保持纯文本。
 * 因此把用户在详情页菜单里的显式选择单独记在本地偏好中，读取时优先于存储标记 ——
 * 这样「切换为纯文本」在重新打开笔记后依然生效。
 *
 * 和阅读位置一样，这只是界面偏好：不进入 Room、备份或 WebDAV。
 */
class NoteFormatOverrideStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableRevision = MutableStateFlow(0)

    /**
     * 覆盖记录每发生一次实际变化就自增，供列表页把「手动显示格式」重新算进卡片摘要与
     * MD 角标（列表摘要缓存原本只按 note.updatedAt 失效，而详情页切换格式后要等自动保存
     * 落库才会刷新 updatedAt）。仅用于进程内刷新，不落盘。
     */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    /** 返回 [MARKDOWN] / [PLAIN]；从未手动选择过返回 null。 */
    fun load(noteId: Long): String? {
        if (noteId <= 0L) return null
        return preferences.getString(key(noteId), null)
    }

    fun save(noteId: Long, value: String) {
        if (noteId <= 0L) return
        val previous = preferences.getString(key(noteId), null)
        if (previous == value) return
        preferences.edit().putString(key(noteId), value).apply()
        mutableRevision.value += 1
    }

    /**
     * 删除笔记时一并清掉它的覆盖记录：SQLite 的 INTEGER PRIMARY KEY 在删除最大行后
     * 会把同一个 id 分配给下一条新笔记，不清理就会让新笔记继承旧的「纯文本 / Markdown」选择。
     */
    fun remove(noteId: Long) {
        if (noteId <= 0L) return
        if (!preferences.contains(key(noteId))) return
        preferences.edit().remove(key(noteId)).apply()
        mutableRevision.value += 1
    }

    /** 恢复备份会重建整库 id 空间：旧的覆盖记录可能落到同 id 的另一篇笔记上，整表清空。 */
    fun clear() {
        preferences.edit().clear().apply()
        mutableRevision.value += 1
    }

    /** 冷启动预热：读一个不存在的探测键，触发偏好文件首次加载。 */
    fun warmUp() {
        preferences.getString(WARMUP_PROBE_KEY, null)
    }

    private fun key(noteId: Long): String = "format.$noteId"

    companion object {
        const val MARKDOWN = "markdown"
        const val PLAIN = "plain"
        private const val PREFERENCES_NAME = "note_format_override_preferences"
        private const val WARMUP_PROBE_KEY = "__warmup_probe__"
    }
}
