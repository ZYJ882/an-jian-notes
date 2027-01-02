package com.example.anjiannotes.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

const val DEFAULT_FOLDER_ID = 1L
/** 仅用于界面筛选的内置收藏夹，不会写入 folders 表或改变笔记原有 folderId。 */
const val STARRED_FOLDER_ID = -1L
/** 仅用于全局检索的界面筛选值，不写入 notes 表。 */
const val ALL_FOLDERS_ID = -2L

val STARRED_FOLDER = FolderEntity(
    id = STARRED_FOLDER_ID,
    name = "星标笔记",
    createdAt = Long.MIN_VALUE,
    sortOrder = Long.MIN_VALUE
)

// 索引名与 MIGRATION_6_7 / MIGRATION_7_8 中 CREATE INDEX 使用的名字保持一致：
// Room 升级校验会逐字段比对实体声明的索引与数据库实际索引，名字不同即视为 schema 不匹配。
@Entity(
    tableName = "folders",
    indices = [Index(value = ["sortOrder", "createdAt"], name = "idx_folders_sortOrder")]
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val sortOrder: Long = System.currentTimeMillis(),
    /** 最近一次在抽屉中点开该收藏夹的时间；0 表示从未点开。保留字段：收藏夹列表当前按手动基准顺序（sortOrder）排序，不读取该值。 */
    val lastOpenedAt: Long = 0
)

val DEFAULT_FOLDER = FolderEntity(
    id = DEFAULT_FOLDER_ID,
    name = "默认收藏夹",
    createdAt = 0,
    sortOrder = 0
)

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["folderId"], name = "idx_notes_folderId"),
        Index(value = ["isPinned"], name = "idx_notes_isPinned")
    ]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "",
    val content: String = "",
    val color: Long = 0xFFF5F0E8,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isTopPinned: Boolean = false,
    val isMarkdown: Boolean = false,
    val folderId: Long = DEFAULT_FOLDER_ID,
    /** 最近一次从列表打开该笔记的时间；0 表示从未打开，供“最近打开置顶”排序使用。 */
    val lastOpenedAt: Long = 0
)

/** 搜索关键词拆分：空格、逗号和常见中文分隔符。正则预编译，避免每次搜索输入重复编译。 */
internal val SearchTermSplitPattern = Regex("[\\s,，;；、]+")

/** 连续空白归一化。预编译，供搜索摘要与阅读摘要复用。 */
internal val SearchWhitespacePattern = Regex("\\s+")

/** 标题命中时正文摘要的取样窗口：只压缩窗口内空白，不再对整篇正文做字典扫描。 */
private const val SearchSnippetSampleWindow = 256

/** 将空格、逗号和常见中文分隔符视为多个独立关键词。 */
internal fun parseSearchTerms(query: String): List<String> =
    query.trim().split(SearchTermSplitPattern)
        .filter(String::isNotBlank)

/**
 * 转义 LIKE 通配符：`%`、`_` 与转义符 `\` 本身。
 *
 * 旧实现把关键词原样拼进 `LIKE '%' || :query || '%'`：搜 `%` 会命中全部笔记，
 * 搜 `_` 会把任意一个字当作通配。这里把三个字符逐个加上 `\`，配合 SQL 里的
 * `ESCAPE '\'` 后，搜索一律按字面匹配。
 */
internal fun escapeLikePattern(value: String): String {
    if (value.none { it == '\\' || it == '%' || it == '_' }) return value
    val builder = StringBuilder(value.length + 8)
    value.forEach { character ->
        when (character) {
            '\\' -> builder.append("\\\\")
            '%', '_' -> builder.append('\\').append(character)
            else -> builder.append(character)
        }
    }
    return builder.toString()
}

/** 每个关键词可出现在标题或正文中；所有关键词都命中才保留该笔记。 */
internal fun NoteEntity.matchesSearchTerms(terms: List<String>): Boolean =
    terms.all { term ->
        title.contains(term, ignoreCase = true) || content.contains(term, ignoreCase = true)
    }

/** 搜索结果的正文命中位置与阅读摘要；标题命中但正文未命中时正文位置为空。 */
internal data class NoteSearchMatch(
    val contentOffset: Int?,
    val snippet: String
)

internal fun NoteEntity.findSearchMatch(query: String): NoteSearchMatch? =
    findSearchMatch(parseSearchTerms(query))

internal fun NoteEntity.findSearchMatch(terms: List<String>): NoteSearchMatch? {
    if (terms.isEmpty() || !matchesSearchTerms(terms)) return null
    val contentOffset = terms.asSequence()
        .map { term -> content.indexOf(term, ignoreCase = true) }
        .firstOrNull { it >= 0 }
        ?.takeIf { it >= 0 }
    // 标题命中（正文未命中）时，只需正文开头的取样窗口即可生成摘要；
    // 只对窗口内的空白做归一化，避免每次搜索都对整篇正文执行一次全量替换。
    val headSnippet = content
        .take(SearchSnippetSampleWindow)
        .replace(SearchWhitespacePattern, " ")
        .trim()
        .take(92)
        // 极端边界回退：正文以超过取样窗口（256 字符）的连续空白开头时，
        // 窗口内全是空白、trim 后为空。此时才对整篇正文做一次归一化，
        // 保证摘要永不为空（该路径极罕见，全量替换的成本可接受）；
        // 正文本身为空（仅标题命中）时给出明确文案，避免卡片摘要区域空白。
        .ifBlank {
            if (content.isBlank()) "标题匹配" else content.replace(SearchWhitespacePattern, " ").trim().take(92)
        }
    val snippet = if (contentOffset != null) searchSnippet(content, contentOffset) else headSnippet
    return NoteSearchMatch(contentOffset, snippet)
}

internal fun searchSnippet(content: String, matchOffset: Int, maxLength: Int = 92): String {
    if (content.isBlank()) return "标题匹配"
    val start = (matchOffset - maxLength / 3).coerceAtLeast(0)
    val end = (start + maxLength).coerceAtMost(content.length)
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < content.length) "…" else ""
    return prefix + content.substring(start, end).replace(SearchWhitespacePattern, " ").trim() + suffix
}

/**
 * 收藏夹展示顺序：sortOrder → createdAt → id 三层兜底。
 * sortOrder 相同（同毫秒创建 / 历史重复值）时旧实现只比较到 createdAt，仍相同则顺序不确定。
 */
internal val FolderDisplayOrder: Comparator<FolderEntity> =
    compareBy({ it.sortOrder }, { it.createdAt }, { it.id })

/**
 * 新建收藏夹的 sortOrder：取「当前最大 sortOrder + 1」与当前时间的较大者。
 * 不变式：结果严格大于任何已有项的 sortOrder（除非已达 Long 上限），新收藏夹永远排在最后。
 */
internal fun nextFolderSortOrder(existing: List<FolderEntity>, now: Long): Long {
    val maxSortOrder = existing.maxOfOrNull { it.sortOrder } ?: 0L
    return if (maxSortOrder >= Long.MAX_VALUE - 1) Long.MAX_VALUE else maxOf(now, maxSortOrder + 1)
}

/**
 * 把 [folderId] 上移（offset = -1）或下移（offset = +1）后的完整顺序；越界或找不到返回 null。
 * 只负责「顺序」，写回 sortOrder 由仓库层在同一事务里完成。
 */
internal fun reorderedFolders(existing: List<FolderEntity>, folderId: Long, offset: Int): List<FolderEntity>? {
    val sorted = existing.sortedWith(FolderDisplayOrder)
    val index = sorted.indexOfFirst { it.id == folderId }
    val neighborIndex = index + offset
    if (index < 0 || neighborIndex !in sorted.indices) return null
    return sorted.toMutableList().apply { add(neighborIndex, removeAt(index)) }
}

/**
 * 把 [folderId] 移到最前后的完整顺序；已是最前或找不到返回 null。
 * 与 [reorderedFolders] 一样只负责顺序，仓库层按返回顺序重排为 0..n-1 写回——
 * 旧实现用「最小值 - 1」写回，最小 sortOrder 重复时（历史数据/同毫秒创建）置顶不生效。
 */
internal fun movedFolderToFront(existing: List<FolderEntity>, folderId: Long): List<FolderEntity>? {
    val sorted = existing.sortedWith(FolderDisplayOrder)
    val index = sorted.indexOfFirst { it.id == folderId }
    if (index <= 0) return null
    return sorted.toMutableList().apply { add(0, removeAt(index)) }
}

@Dao
interface NoteDao {
    @Query(
        """
        SELECT * FROM notes
        WHERE (
            (:showStarred = 1 AND isPinned = 1)
            OR (:showAll = 1)
            OR (:showStarred = 0 AND :showAll = 0 AND folderId = :folderId)
        )
          AND (:query = ''
            OR title LIKE '%' || :query || '%' ESCAPE '\'
            OR content LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY isTopPinned DESC,
            CASE WHEN :sortByOpen = 1 AND lastOpenedAt > 0 THEN 0 ELSE 1 END,
            CASE WHEN :sortByOpen = 1 AND lastOpenedAt > 0 THEN -lastOpenedAt ELSE -updatedAt END
        """
    )
    fun observeNotes(
        query: String,
        folderId: Long,
        showStarred: Boolean,
        showAll: Boolean,
        sortByOpen: Boolean
    ): Flow<List<NoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: NoteEntity): Long

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("UPDATE notes SET isPinned = 1 WHERE id IN (:ids)")
    suspend fun starByIds(ids: List<Long>): Int

    /** 单条星标切换只改这一列：不再整行重写，避免覆盖同一条笔记尚未落盘的正文编辑。 */
    @Query("UPDATE notes SET isPinned = :isPinned WHERE id = :id")
    suspend fun setPinnedById(id: Long, isPinned: Boolean): Int

    @Query("UPDATE notes SET isTopPinned = :isTopPinned WHERE id IN (:ids)")
    suspend fun setTopPinnedByIds(ids: List<Long>, isTopPinned: Boolean): Int

    /** 单条置顶只改这一列，语义同 [setPinnedById]。 */
    @Query("UPDATE notes SET isTopPinned = :isTopPinned WHERE id = :id")
    suspend fun setTopPinnedForNote(id: Long, isTopPinned: Boolean): Int

    @Query("SELECT id FROM notes WHERE folderId = :folderId")
    suspend fun idsByFolder(folderId: Long): List<Long>

    @Query("DELETE FROM notes WHERE folderId = :folderId")
    suspend fun deleteByFolderId(folderId: Long): Int

    @Query("UPDATE notes SET lastOpenedAt = :timestamp WHERE id = :id")
    suspend fun touchLastOpened(id: Long, timestamp: Long)

    @Query("SELECT * FROM notes ORDER BY id ASC")
    suspend fun getAll(): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(notes: List<NoteEntity>)

    @Query("DELETE FROM notes")
    suspend fun clearAll()
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY sortOrder ASC, createdAt ASC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(folder: FolderEntity): Long

    @Query("SELECT * FROM folders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): FolderEntity?

    @Query("SELECT * FROM folders ORDER BY id ASC")
    suspend fun getAll(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(folders: List<FolderEntity>)

    @Query("DELETE FROM folders")
    suspend fun clearAll()

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun renameById(id: Long, name: String)

    @Query("UPDATE folders SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: Long, sortOrder: Long)
}

@Database(entities = [NoteEntity::class, FolderEntity::class], version = 8, exportSchema = false)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun folderDao(): FolderDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN isMarkdown INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS folders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, createdAt INTEGER NOT NULL, sortOrder INTEGER NOT NULL)")
                db.execSQL("INSERT OR IGNORE INTO folders (id, name, createdAt, sortOrder) VALUES (1, '默认收藏夹', 0, 0)")
                db.execSQL("ALTER TABLE notes ADD COLUMN folderId INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE notes_clean (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, color INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, isPinned INTEGER NOT NULL, isMarkdown INTEGER NOT NULL, folderId INTEGER NOT NULL)")
                db.execSQL("INSERT INTO notes_clean (id, title, content, color, createdAt, updatedAt, isPinned, isMarkdown, folderId) SELECT id, title, content, color, createdAt, updatedAt, isPinned, isMarkdown, folderId FROM notes")
                db.execSQL("DROP TABLE notes")
                db.execSQL("ALTER TABLE notes_clean RENAME TO notes")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN isTopPinned INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 新增“最近打开/使用”时间戳，旧行默认 0（从未打开），旧数据无需回填。
                db.execSQL("ALTER TABLE notes ADD COLUMN lastOpenedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE folders ADD COLUMN lastOpenedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 仅新增查询索引：加速列表按收藏夹/星标筛选与收藏夹手动排序，
                // 不新增列、不改表结构、不动任何数据，导入的旧备份不受影响。
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_folderId ON notes(folderId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_isPinned ON notes(isPinned)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_folders_sortOrder ON folders(sortOrder, createdAt)")
            }
        }

        // 2.14.0：索引正式写入 @Entity 声明（Room 升级校验会比对实体索引与库内索引）。
        // 全新安装由 createAllTables 直接建索引；历史库走到这里补齐：
        // - v6 升级：6→7 已建过，本条 IF NOT EXISTS 空转；
        // - v7 库（2.12.0/2.13.0 全新安装，实体当时未声明索引故无索引）：本条补齐。
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_folderId ON notes(folderId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_isPinned ON notes(isPinned)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_folders_sortOrder ON folders(sortOrder, createdAt)")
            }
        }
    }
}

class NotesRepository(
    private val database: NotesDatabase,
    private val noteDao: NoteDao,
    private val folderDao: FolderDao
) {
    fun observeNotes(query: String, folderId: Long, sortByOpen: Boolean): Flow<List<NoteEntity>> {
        val terms = parseSearchTerms(query)
        return noteDao.observeNotes(
            // SQLite 的 LIKE 会把 % 与 _ 当通配符：先转义再传入，单个关键词也按字面匹配。
            query = escapeLikePattern(terms.firstOrNull().orEmpty()),
            folderId = folderId,
            showStarred = folderId == STARRED_FOLDER_ID,
            showAll = folderId == ALL_FOLDERS_ID,
            sortByOpen = sortByOpen
        ).map { notes ->
            if (terms.size < 2) notes else notes.filter { it.matchesSearchTerms(terms) }
        }
    }
    fun observeFolders(): Flow<List<FolderEntity>> = folderDao.observeFolders()

    /** 从列表打开笔记时刷新“最近打开”时间戳；失败不影响打开流程。 */
    suspend fun touchNoteOpened(noteId: Long) {
        if (noteId > 0) noteDao.touchLastOpened(noteId, System.currentTimeMillis())
    }

    /** 重命名收藏夹；星标为虚拟入口不可重命名。 */
    suspend fun renameFolder(folderId: Long, rawName: String) {
        val cleanedName = rawName.trim()
        require(cleanedName.isNotBlank()) { "请输入收藏夹名称" }
        require(folderId != STARRED_FOLDER_ID) { "该收藏夹不可重命名" }
        folderDao.renameById(folderId, cleanedName)
    }

    /** 置顶收藏夹：按展示顺序移到最前，并把整组顺序重排为 0..n-1（与上移/下移同一写回方式）。 */
    suspend fun moveFolderToTop(folderId: Long) {
        require(folderId != STARRED_FOLDER_ID) { "该收藏夹不可排序" }
        val reordered = movedFolderToFront(folderDao.getAll(), folderId) ?: return
        writeFolderOrder(reordered)
    }

    /**
     * 上移（offset = -1）或下移（offset = +1）收藏夹。
     *
     * 旧实现交换相邻两项的 sortOrder：同毫秒创建的两个收藏夹 sortOrder 相同（或历史数据里
     * 存在重复值）时，交换是个空操作，点「上移/下移」毫无反应。改为按展示顺序整体重排为
     * 连续的 0..n-1：无论历史数据是否重复，移动都一定生效，且顺序保持稳定。
     */
    suspend fun moveFolderByOffset(folderId: Long, offset: Int) {
        require(folderId != STARRED_FOLDER_ID) { "该收藏夹不可排序" }
        val reordered = reorderedFolders(folderDao.getAll(), folderId, offset) ?: return
        writeFolderOrder(reordered)
    }

    /** 把给定展示顺序在同一事务里写回为连续 sortOrder（0..n-1），避免重复键导致顺序漂移。 */
    private suspend fun writeFolderOrder(ordered: List<FolderEntity>) {
        database.withTransaction {
            ordered.forEachIndexed { position, folder ->
                folderDao.updateSortOrder(folder.id, position.toLong())
            }
        }
    }

    suspend fun ensureDefaultFolder() {
        folderDao.insert(DEFAULT_FOLDER)
    }

    /**
     * 新建收藏夹：sortOrder 取「当前最大值 + 1」与当前时间的较大者，保证新收藏夹永远排在最后
     * 且与已有项不重复（旧实现直接用 System.currentTimeMillis()，同毫秒创建的两个收藏夹
     * sortOrder 相同，之后的手动排序会静默失效）。
     */
    suspend fun createFolder(name: String): Long {
        val cleanedName = name.trim()
        require(cleanedName.isNotBlank()) { "请输入收藏夹名称" }
        val now = System.currentTimeMillis()
        val sortOrder = nextFolderSortOrder(folderDao.getAll(), now)
        val id = folderDao.insert(FolderEntity(name = cleanedName, createdAt = now, sortOrder = sortOrder))
        check(id > 0) { "收藏夹保存失败，请重试" }
        return id
    }

    suspend fun exportSnapshot(): BackupSnapshot = BackupSnapshot(
        folders = folderDao.getAll(),
        notes = noteDao.getAll()
    )

    suspend fun restoreSnapshot(snapshot: BackupSnapshot) {
        database.withTransaction {
            val folders = snapshot.folders.ifEmpty { listOf(DEFAULT_FOLDER) }.let { imported ->
                if (imported.any { it.id == DEFAULT_FOLDER_ID }) imported else listOf(DEFAULT_FOLDER) + imported
            }
            val validFolderIds = folders.map { it.id }.toSet()
            val notes = snapshot.notes.map { note ->
                if (note.folderId in validFolderIds) note else note.copy(folderId = DEFAULT_FOLDER_ID)
            }
            noteDao.clearAll()
            folderDao.clearAll()
            folderDao.insertAll(folders)
            noteDao.insertAll(notes)
        }
    }

    suspend fun save(note: NoteEntity): Long = noteDao.upsert(note)

    /**
     * 删除自定义收藏夹时，级联删除其中全部笔记，并返回被删笔记的 id：
     * 调用方据此清理这些笔记的阅读位置 / 显示格式等本地偏好，避免 id 被新笔记复用时继承旧状态。
     * 默认收藏夹与虚拟星标入口均不可删除。
     */
    suspend fun deleteFolder(folderId: Long): List<Long> {
        require(folderId != DEFAULT_FOLDER_ID && folderId != STARRED_FOLDER_ID) { "该收藏夹不可删除" }
        return database.withTransaction {
            val removedNoteIds = noteDao.idsByFolder(folderId)
            noteDao.deleteByFolderId(folderId)
            folderDao.deleteById(folderId)
            removedNoteIds
        }
    }

    suspend fun delete(id: Long) = noteDao.deleteById(id)

    /** 单条星标只更新 isPinned 一列（不动正文、不改 updatedAt），与列表卡片上的即时反馈对应。 */
    suspend fun setStarred(id: Long, isPinned: Boolean) = noteDao.setPinnedById(id, isPinned)

    /** 单条置顶只更新 isTopPinned 一列，语义同 [setStarred]。 */
    suspend fun setTopPinned(id: Long, isTopPinned: Boolean) = noteDao.setTopPinnedForNote(id, isTopPinned)

    private suspend fun applyToDistinctNoteIds(
        ids: Collection<Long>,
        action: suspend (List<Long>) -> Int
    ): Int {
        val distinctIds = ids.distinct()
        return if (distinctIds.isEmpty()) 0 else action(distinctIds)
    }

    suspend fun deleteMany(ids: Collection<Long>): Int = applyToDistinctNoteIds(ids, noteDao::deleteByIds)

    suspend fun starMany(ids: Collection<Long>): Int = applyToDistinctNoteIds(ids, noteDao::starByIds)

    suspend fun setTopPinnedMany(ids: Collection<Long>, isTopPinned: Boolean): Int =
        applyToDistinctNoteIds(ids) { noteDao.setTopPinnedByIds(it, isTopPinned) }
}
