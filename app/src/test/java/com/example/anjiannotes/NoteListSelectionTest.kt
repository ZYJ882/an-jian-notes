package com.example.anjiannotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 列表批量选择的可见性收敛：切收藏夹、双栏删除或恢复备份导致列表变化后，
 * 选中集只能包含仍在当前列表里的笔记 id，避免顶栏计数与批量操作作用到不可见的条目。
 */
class NoteListSelectionTest {
    @Test
    fun keepsOnlyIdsStillPresentInVisibleList() {
        assertEquals(
            setOf(1L),
            retainVisibleSelection(selectedNoteIds = setOf(1L, 2L, 3L), visibleNoteIds = setOf(1L, 4L))
        )
    }

    @Test
    fun allSelectedStillVisible_isUnchanged() {
        assertEquals(
            setOf(1L, 2L),
            retainVisibleSelection(selectedNoteIds = setOf(1L, 2L), visibleNoteIds = setOf(1L, 2L, 3L))
        )
    }

    @Test
    fun emptyListOrEmptySelection_yieldsEmptySelection() {
        assertTrue(retainVisibleSelection(selectedNoteIds = setOf(1L, 2L), visibleNoteIds = emptySet()).isEmpty())
        assertTrue(retainVisibleSelection(selectedNoteIds = emptySet(), visibleNoteIds = setOf(1L)).isEmpty())
    }
}
