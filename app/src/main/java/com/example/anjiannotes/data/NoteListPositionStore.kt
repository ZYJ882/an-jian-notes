package com.example.anjiannotes.data

import android.content.Context

/** 保存主页笔记列表在不同收藏夹/搜索列表中的滚动位置。 */
data class NoteListPosition(
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0
)

class NoteListPositionStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(listKey: String): NoteListPosition = NoteListPosition(
        firstVisibleItemIndex = preferences.getInt(indexKey(listKey), 0).coerceAtLeast(0),
        firstVisibleItemScrollOffset = preferences.getInt(offsetKey(listKey), 0).coerceAtLeast(0)
    )

    fun save(listKey: String, index: Int, offset: Int) {
        preferences.edit()
            .putInt(indexKey(listKey), index.coerceAtLeast(0))
            .putInt(offsetKey(listKey), offset.coerceAtLeast(0))
            .apply()
    }

    fun warmUp() {
        preferences.getInt(WARMUP_PROBE_KEY, -1)
    }

    private fun indexKey(listKey: String): String = "index.$listKey"
    private fun offsetKey(listKey: String): String = "offset.$listKey"

    private companion object {
        const val PREFERENCES_NAME = "note_list_position_preferences"
        const val WARMUP_PROBE_KEY = "__warmup_probe__"
    }
}
