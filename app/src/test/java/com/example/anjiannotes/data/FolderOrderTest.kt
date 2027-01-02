package com.example.anjiannotes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 收藏夹手动排序的回归契约。
 *
 * 旧实现有两个会让「上移 / 下移 / 置顶」静默失效的缺陷：
 * 1) 交换相邻两项的 sortOrder —— 两项 sortOrder 相同（同毫秒创建或历史数据重复）时交换是空操作；
 * 2) 新建收藏夹直接以 System.currentTimeMillis() 作 sortOrder —— 同毫秒创建即产生相同值。
 * 这里把「新键严格递增」与「重复键下仍能移动」两条契约固化下来。
 */
class FolderOrderTest {

    private fun folder(id: Long, sortOrder: Long, createdAt: Long = sortOrder) =
        FolderEntity(id = id, name = "收藏夹$id", createdAt = createdAt, sortOrder = sortOrder)

    @Test
    fun nextSortOrder_strictlyGreaterThanEveryExistingValue() {
        val existing = listOf(folder(1, 0), folder(2, 100), folder(3, 100))
        // 即使当前时间恰好等于最大值（同毫秒创建），新键也必须更大。
        assertEquals(101L, nextFolderSortOrder(existing, now = 100L))
        assertEquals(101L, nextFolderSortOrder(existing, now = 1L))
        // 时钟正常前进时直接取当前时间。
        assertEquals(5_000L, nextFolderSortOrder(existing, now = 5_000L))
    }

    @Test
    fun nextSortOrder_handlesEmptyAndSaturation() {
        assertEquals(10L, nextFolderSortOrder(emptyList(), now = 10L))
        assertEquals(Long.MAX_VALUE, nextFolderSortOrder(listOf(folder(1, Long.MAX_VALUE)), now = 10L))
        // 距离上限只差 1 时不再 +1（避免溢出成负数，反而排到最前）。
        assertEquals(Long.MAX_VALUE, nextFolderSortOrder(listOf(folder(1, Long.MAX_VALUE - 1)), now = 10L))
    }

    @Test
    fun reorder_movesDownAndUpAcrossDuplicateSortOrders() {
        // 三项 sortOrder 全部相同：旧实现的交换是空操作，新实现必须真的换位。
        val duplicated = listOf(folder(1, 7, createdAt = 1), folder(2, 7, createdAt = 2), folder(3, 7, createdAt = 3))

        val down = requireNotNull(reorderedFolders(duplicated, folderId = 1, offset = +1))
        assertEquals(listOf(2L, 1L, 3L), down.map { it.id })

        val up = requireNotNull(reorderedFolders(duplicated, folderId = 3, offset = -1))
        assertEquals(listOf(1L, 3L, 2L), up.map { it.id })
    }

    @Test
    fun moveToFront_worksAcrossDuplicateSortOrders() {
        // 三项 sortOrder 与 createdAt 全部相同：旧实现用「最小值 - 1」写回，置顶是空操作。
        val duplicated = listOf(folder(1, 0, createdAt = 0), folder(2, 0, createdAt = 0), folder(3, 0, createdAt = 0))

        val moved = requireNotNull(movedFolderToFront(duplicated, folderId = 3))
        assertEquals(listOf(3L, 1L, 2L), moved.map { it.id })
        assertNull("已经在最前时无需移动", movedFolderToFront(duplicated, folderId = 1))
        assertNull("不存在的收藏夹不移动", movedFolderToFront(duplicated, folderId = 99))
    }

    @Test
    fun reorder_returnsNullWhenMoveIsOutOfRange() {
        val folders = listOf(folder(1, 1), folder(2, 2))
        assertNull("第一项不能再上移", reorderedFolders(folders, folderId = 1, offset = -1))
        assertNull("最后一项不能再下移", reorderedFolders(folders, folderId = 2, offset = +1))
        assertNull("不存在的收藏夹不移动", reorderedFolders(folders, folderId = 99, offset = -1))
    }

    @Test
    fun reorder_tieBreaksByCreatedAtThenIdAndIsStable() {
        // sortOrder 与 createdAt 都相同的两项按 id 兜底，顺序确定且可重复。
        val folders = listOf(folder(2, 3, createdAt = 3), folder(1, 3, createdAt = 3), folder(3, 0, createdAt = 0))
        // 排序后为 [3, 1, 2]：sortOrder 0 的在前，两个 (3, 3) 按 id 兜底。
        assertEquals(listOf(3L, 1L, 2L), folders.sortedWith(FolderDisplayOrder).map { it.id })
        val moved = requireNotNull(reorderedFolders(folders, folderId = 2, offset = -1))
        assertEquals(listOf(3L, 2L, 1L), moved.map { it.id })

        // 重排结果写回为 0..n-1 后再次排序，必须与移动后的顺序一致（写回不会改变顺序）。
        val renumbered = moved.mapIndexed { index, item -> item.copy(sortOrder = index.toLong()) }
        assertEquals(listOf(3L, 2L, 1L), renumbered.sortedWith(FolderDisplayOrder).map { it.id })
    }

    @Test
    fun reorder_preservesEveryFolderExactlyOnce() {
        val folders = (1L..5L).map { folder(it, it * 10) }
        val moved = requireNotNull(reorderedFolders(folders, folderId = 5, offset = -1))
        assertEquals(folders.size, moved.size)
        assertEquals(folders.map { it.id }.toSet(), moved.map { it.id }.toSet())
        assertTrue("移动只改变顺序，不改变内容", moved.all { it in folders })
    }
}
