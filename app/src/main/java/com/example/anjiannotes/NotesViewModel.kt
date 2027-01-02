package com.example.anjiannotes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.anjiannotes.data.ALL_FOLDERS_ID
import com.example.anjiannotes.data.AppSortingPreferences
import com.example.anjiannotes.data.BackupCodec
import com.example.anjiannotes.data.DEFAULT_FOLDER_ID
import com.example.anjiannotes.data.FolderSelectionPreferences
import com.example.anjiannotes.data.FolderEntity
import com.example.anjiannotes.data.MarkdownZipBackupCodec
import com.example.anjiannotes.data.NoteEntity
import com.example.anjiannotes.data.NoteFormatOverrideStore
import com.example.anjiannotes.data.NotePositionStore
import com.example.anjiannotes.data.NotesRepository
import com.example.anjiannotes.data.PlainTextBackupCodec
import com.example.anjiannotes.data.STARRED_FOLDER
import com.example.anjiannotes.data.WebDavBackupClient
import com.example.anjiannotes.data.WebDavConfig
import com.example.anjiannotes.data.WebDavRemoteSnapshot
import com.example.anjiannotes.data.WebDavConfigStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WebDavTask { IDLE, BACKUP, RESTORE }

/** 搜索输入防抖窗口（毫秒）。 */
private const val SEARCH_DEBOUNCE_MS = 180L

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NotesViewModel(
    private val repository: NotesRepository,
    private val webDavConfigStore: WebDavConfigStore,
    private val webDavBackupClient: WebDavBackupClient,
    private val folderSelectionPreferences: FolderSelectionPreferences,
    private val appSortingPreferences: AppSortingPreferences,
    // 笔记的阅读位置 / 光标 / 显示格式是本地界面偏好：删除笔记与恢复备份时由这里统一清理，
    // 避免 id 被 SQLite 复用时新笔记继承旧状态（之前只在详情页零散维护，删除路径完全没清）。
    private val notePositionStore: NotePositionStore,
    private val noteFormatOverrideStore: NoteFormatOverrideStore
) : ViewModel() {
    private val searchQuery = MutableStateFlow("")
    private val selectedFolderId = MutableStateFlow(folderSelectionPreferences.load())
    // WebDAV 配置解密要走 AndroidKeyStore（首次还要生成密钥），不能在主线程构造里同步做；
    // 先给空值，由 init 在 IO 线程读出后回填（见下方 compareAndSet：用户已保存的配置不会被覆盖）。
    private val configuredWebDav = MutableStateFlow<WebDavConfig?>(null)
    private val webDavTaskState = MutableStateFlow(WebDavTask.IDLE)
    private val noteSortByOpen = MutableStateFlow(appSortingPreferences.loadNoteListByRecentOpen())

    val query: StateFlow<String> = searchQuery.asStateFlow()
    val activeFolderId: StateFlow<Long> = selectedFolderId.asStateFlow()
    val isGlobalSearch: StateFlow<Boolean> = selectedFolderId
        .map { it == ALL_FOLDERS_ID }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), selectedFolderId.value == ALL_FOLDERS_ID)
    /** 设置项：笔记列表是否按“最近打开”置顶；关闭时按最近修改排序（原有默认）。 */
    val noteListSortByRecentOpen: StateFlow<Boolean> = noteSortByOpen.asStateFlow()
    val webDavConfig: StateFlow<WebDavConfig?> = configuredWebDav.asStateFlow()
    val webDavTask: StateFlow<WebDavTask> = webDavTaskState.asStateFlow()
    /** 抽屉收藏夹列表：星标入口固定在最前，其后按手动基准顺序（sortOrder 升序）。 */
    val folders: StateFlow<List<FolderEntity>> = repository.observeFolders()
        .map { folders -> listOf(STARRED_FOLDER) + folders }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notes: StateFlow<List<NoteEntity>> = combine(
        // 只在用户真正输入（非空关键词）时做 180ms 防抖：空关键词立即出列表。
        // 旧实现对「空查询」也同样等待 180ms，冷启动与清空搜索都要多等一次防抖窗口才刷新列表。
        searchQuery.debounce { query -> if (query.isBlank()) 0L else SEARCH_DEBOUNCE_MS },
        selectedFolderId,
        noteSortByOpen
    ) { query, folderId, sortByOpen -> Triple(query, folderId, sortByOpen) }
        .flatMapLatest { (query, folderId, sortByOpen) -> repository.observeNotes(query, folderId, sortByOpen) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { repository.ensureDefaultFolder() }
        viewModelScope.launch {
            val stored = withContext(Dispatchers.IO) { runCatching { webDavConfigStore.load() }.getOrNull() }
            // 只在用户尚未保存新配置（仍为空）时回填，避免慢一步的读取把刚保存的配置冲掉。
            if (stored != null) configuredWebDav.compareAndSet(null, stored)
        }
    }

    /**
     * 与 runCatching 的区别：取消异常照常向上传播。
     * 旧实现把 CancellationException 也当成业务失败，页面/进程回收时会误触发 onFailure 提示。
     */
    private suspend fun <T> runSafely(action: suspend () -> T): Result<T> = try {
        Result.success(action())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private fun <T> launchResult(
        fallbackMessage: String,
        onSuccess: (T) -> Unit,
        onFailure: (String) -> Unit,
        action: suspend () -> T
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { runSafely { action() } }
            result.onSuccess(onSuccess)
                .onFailure { onFailure(it.message ?: fallbackMessage) }
        }
    }

    /**
     * WebDAV 任务的唯一启动入口：先把状态从 IDLE 原子切换到目标态，抢占失败
     * 立即回报「忙碌」；成功后在 viewModelScope 内执行 block。
     *
     * 收口前 testWebDav / syncWebDav / previewWebDavRestore 三处各自复制了
     * 「compareAndSet + 同一句忙碌提示 + launch」；收口后新增任务只需指定目标态。
     * 各任务仍在自己的 block 内决定何时复位为 IDLE（预览态需保持到确认/取消，
     * 备份态在 finally 中复位），状态机语义不变。
     */
    private fun launchWebDavTask(
        task: WebDavTask,
        onFailure: (String) -> Unit,
        block: suspend () -> Unit
    ) {
        if (!webDavTaskState.compareAndSet(WebDavTask.IDLE, task)) {
            onFailure("已有 WebDAV 任务正在执行")
            return
        }
        viewModelScope.launch { block() }
    }

    private fun <T> launchDeferred(action: suspend () -> T): Deferred<T> {
        val result = CompletableDeferred<T>()
        viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.Default) { runSafely { action() } }
                outcome.onSuccess(result::complete)
                    .onFailure(result::completeExceptionally)
            } finally {
                // 作用域被取消（页面/进程回收）时也要给出终态，避免 await 方永久挂起。
                if (!result.isCompleted) result.completeExceptionally(CancellationException("保存任务已取消"))
            }
        }
        return result
    }

    /** 笔记被彻底删除后，清掉它在本地偏好里的阅读位置、光标与显示格式覆盖。 */
    private fun forgetNotePreferences(noteIds: Collection<Long>) {
        noteIds.forEach { id ->
            notePositionStore.remove(id)
            noteFormatOverrideStore.remove(id)
        }
    }

    private fun persistWebDavConfig(config: WebDavConfig): WebDavConfig = config.normalized().also { normalized ->
        webDavConfigStore.save(normalized)
        configuredWebDav.value = normalized
    }

    private fun runBulkNoteAction(
        ids: Collection<Long>,
        onComplete: (Int) -> Unit,
        action: suspend (Collection<Long>) -> Int
    ) {
        viewModelScope.launch {
            // 批量操作失败不能把异常抛回 viewModelScope（会直接崩溃）；与单条操作一致地吞掉并停止回调。
            val changed = withContext(Dispatchers.Default) { runSafely { action(ids) } }
            changed.onSuccess(onComplete)
        }
    }

    fun setSearchQuery(value: String) {
        searchQuery.value = value
    }

    fun selectFolder(folderId: Long) {
        selectedFolderId.value = folderId
        if (folderId != ALL_FOLDERS_ID) folderSelectionPreferences.save(folderId)
    }

    /** 打开笔记时刷新“最近打开”时间戳，供“最近打开置顶”排序使用。 */
    fun noteOpened(noteId: Long) {
        if (noteId <= 0) return
        viewModelScope.launch { runCatching { repository.touchNoteOpened(noteId) } }
    }

    fun setNoteListSortByRecentOpen(value: Boolean) {
        noteSortByOpen.value = value
        appSortingPreferences.saveNoteListByRecentOpen(value)
    }

    fun openGlobalSearch() {
        selectedFolderId.value = ALL_FOLDERS_ID
        searchQuery.value = ""
    }

    fun closeGlobalSearch() {
        if (selectedFolderId.value == ALL_FOLDERS_ID) {
            selectedFolderId.value = folderSelectionPreferences.load()
        }
    }

    fun createFolder(name: String, onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        launchResult("收藏夹创建失败，请重试", onSuccess, onFailure) {
            val id = repository.createFolder(name)
            selectFolder(id)
            name.trim()
        }
    }

    fun saveWebDavConfig(config: WebDavConfig, onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        launchResult("WebDAV 配置保存失败", { onSuccess() }, onFailure) {
            persistWebDavConfig(config)
        }
    }

    fun testWebDav(
        config: WebDavConfig,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchWebDavTask(WebDavTask.BACKUP, onFailure) {
            try {
                withContext(Dispatchers.Default) { webDavBackupClient.testConnection(config) }
                onSuccess()
            } catch (error: Throwable) {
                onFailure(error.message ?: "WebDAV 连接测试失败")
            } finally {
                webDavTaskState.value = WebDavTask.IDLE
            }
        }
    }

    fun syncWebDav(
        config: WebDavConfig,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchWebDavTask(WebDavTask.BACKUP, onFailure) {
            try {
                val message = withContext(Dispatchers.Default) {
                    val normalized = persistWebDavConfig(config)
                    val result = webDavBackupClient.syncIncremental(
                        config = normalized,
                        snapshot = repository.exportSnapshot(),
                        appVersion = BuildConfig.VERSION_NAME
                    )
                    "WebDAV 备份完成：上传 ${result.uploadedNotes} 条，跳过 ${result.skippedNotes} 条，修复 ${result.repairedNotes} 条，清理 ${result.deletedNotes} 条"
                }
                onSuccess(message)
            } catch (error: Throwable) {
                onFailure(error.message ?: "WebDAV 备份失败")
            } finally {
                webDavTaskState.value = WebDavTask.IDLE
            }
        }
    }

    fun previewWebDavRestore(
        config: WebDavConfig,
        onSuccess: (WebDavRemoteSnapshot) -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchWebDavTask(WebDavTask.RESTORE, onFailure) {
            try {
                onSuccess(withContext(Dispatchers.Default) { webDavBackupClient.fetchRemoteSnapshot(config) })
            } catch (error: Throwable) {
                onFailure(error.message ?: "WebDAV 恢复读取失败")
                webDavTaskState.value = WebDavTask.IDLE
            }
        }
    }

    fun cancelWebDavRestorePreview() {
        webDavTaskState.compareAndSet(WebDavTask.RESTORE, WebDavTask.IDLE)
    }

    fun confirmWebDavRestore(
        remote: WebDavRemoteSnapshot,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                // Room 的 restoreSnapshot 在单事务内替换数据；任何下载或校验失败都发生在事务之前。
                withContext(Dispatchers.Default) { repository.restoreSnapshot(remote.snapshot) }
                resetLocalStateAfterRestore()
                onSuccess("已恢复 ${remote.snapshot.notes.size} 条笔记和 ${remote.snapshot.folders.size} 个收藏夹")
            } catch (error: Throwable) {
                onFailure(error.message ?: "WebDAV 恢复失败，原有本地数据未修改")
            } finally {
                webDavTaskState.value = WebDavTask.IDLE
            }
        }
    }

    fun createBackup(onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        launchResult("备份导出失败", onSuccess, onFailure) {
            BackupCodec.encode(repository.exportSnapshot())
        }
    }

    fun createMarkdownZipBackup(onSuccess: (ByteArray) -> Unit, onFailure: (String) -> Unit) {
        launchResult("Markdown ZIP 备份导出失败", onSuccess, onFailure) {
            MarkdownZipBackupCodec.encode(repository.exportSnapshot(), BuildConfig.VERSION_NAME)
        }
    }

    fun restoreMarkdownZipBackup(payload: ByteArray, onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        restoreSnapshot(
            decode = { MarkdownZipBackupCodec.decode(payload) },
            onSuccess = onSuccess,
            onFailure = onFailure
        )
    }

    fun createTextBackup(onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        launchResult("TXT 备份导出失败", onSuccess, onFailure) {
            PlainTextBackupCodec.encode(repository.exportSnapshot())
        }
    }

    fun restoreBackup(rawBackup: String, onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        restoreSnapshot(
            decode = { BackupCodec.decode(rawBackup) },
            onSuccess = onSuccess,
            onFailure = onFailure
        )
    }

    fun restoreTextBackup(rawBackup: String, onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        restoreSnapshot(
            decode = { PlainTextBackupCodec.decode(rawBackup) },
            onSuccess = onSuccess,
            onFailure = onFailure
        )
    }

    private fun restoreSnapshot(
        decode: () -> com.example.anjiannotes.data.BackupSnapshot,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchResult("备份导入失败，请确认文件完整", onSuccess, onFailure) {
            val snapshot = decode()
            repository.restoreSnapshot(snapshot)
            resetLocalStateAfterRestore()
            "已恢复 ${snapshot.folders.size} 个收藏夹和 ${snapshot.notes.size} 条笔记"
        }
    }

    /**
     * 恢复备份后的统一收尾：整库 id 空间被重建，
     * - 显示格式覆盖与阅读 / 光标位置必须整表清空，否则旧笔记的偏好会落到同 id 的新笔记上；
     * - 当前收藏夹回到默认收藏夹，并通过 [selectFolder] 写回偏好（旧实现只改内存值，
     *   重启后又跳回一个可能已被备份覆盖掉的收藏夹，列表因此为空）；
     * - 清空搜索关键词，避免恢复出来的笔记被旧关键词过滤掉。
     */
    private fun resetLocalStateAfterRestore() {
        noteFormatOverrideStore.clear()
        notePositionStore.clear()
        searchQuery.value = ""
        selectFolder(DEFAULT_FOLDER_ID)
    }

    /**
     * 可等待的单次写入。编辑页以单一保存队列顺序调用它，只有 Room 确认写入后才会
     * 切换预览或离开详情页。正文不做 trim，确保 Markdown 换行、空格和代码块等
     * 原始书写内容不会被悄悄改写；即使最终标题和正文都为空，也会保存已编辑笔记的最终状态。
     */
    suspend fun saveNote(
        id: Long,
        title: String,
        content: String,
        color: Long,
        pinned: Boolean,
        topPinned: Boolean,
        markdown: Boolean,
        folderId: Long,
        createdAt: Long = System.currentTimeMillis()
    ): Long = repository.save(
        NoteEntity(
            id = id,
            title = title,
            content = content,
            color = color,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis(),
            isPinned = pinned,
            isTopPinned = topPinned,
            isMarkdown = markdown,
            folderId = folderId
        )
    )

    /**
     * 详情页把一次保存交给 ViewModel 作用域后立即得到可等待结果。
     * 页面在系统返回期间被提前销毁时，写入任务仍会继续完成；仍在详情页时则可 await 该结果，
     * 用于确认首次草稿已取得稳定的数据库 ID。
     */
    fun queueSaveNote(
        id: Long,
        title: String,
        content: String,
        color: Long,
        pinned: Boolean,
        topPinned: Boolean,
        markdown: Boolean,
        folderId: Long,
        createdAt: Long = System.currentTimeMillis()
    ): Deferred<Long> = launchDeferred {
        saveNote(id, title, content, color, pinned, topPinned, markdown, folderId, createdAt)
    }

    fun copyNoteToFolder(
        note: NoteEntity,
        folderId: Long,
        onSuccess: (Long) -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchResult("复制笔记失败", onSuccess, onFailure) {
            repository.save(
                note.copy(
                    id = 0L,
                    folderId = folderId,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    // 星标 / 置顶只更新对应的一列：不再整行 upsert。
    // 旧实现用卡片快照整行覆盖，双栏下若同一篇笔记正在编辑，这次写入会把尚未保存的
    // 新正文覆盖回旧内容（反之亦然）；单列 UPDATE 与正文、updatedAt 完全无关。
    fun toggleStar(note: NoteEntity) {
        viewModelScope.launch {
            runCatching { repository.setStarred(note.id, !note.isPinned) }
        }
    }

    fun toggleTopPin(note: NoteEntity) {
        viewModelScope.launch {
            runCatching { repository.setTopPinned(note.id, !note.isTopPinned) }
        }
    }

    fun setTopPinnedNotes(ids: Collection<Long>, isTopPinned: Boolean, onComplete: (Int) -> Unit) {
        runBulkNoteAction(ids, onComplete) { repository.setTopPinnedMany(it, isTopPinned) }
    }

    fun deleteFolder(
        folderId: Long,
        onSuccess: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        launchResult("收藏夹删除失败，请重试", onSuccess, onFailure) {
            val removedNoteIds = repository.deleteFolder(folderId)
            forgetNotePreferences(removedNoteIds)
            if (selectedFolderId.value == folderId) selectFolder(DEFAULT_FOLDER_ID)
            "收藏夹和其中笔记已删除"
        }
    }

    fun renameFolder(folderId: Long, name: String, onSuccess: (String) -> Unit, onFailure: (String) -> Unit) {
        launchResult("收藏夹重命名失败，请重试", onSuccess, onFailure) {
            repository.renameFolder(folderId, name)
            name.trim()
        }
    }

    fun moveFolderToTop(folderId: Long) {
        viewModelScope.launch { runCatching { repository.moveFolderToTop(folderId) } }
    }

    fun moveFolderUp(folderId: Long) {
        viewModelScope.launch { runCatching { repository.moveFolderByOffset(folderId, -1) } }
    }

    fun moveFolderDown(folderId: Long) {
        viewModelScope.launch { runCatching { repository.moveFolderByOffset(folderId, +1) } }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch {
            // runSafely：取消异常照常传播，不会在作用域销毁时被当成删除成功去清偏好。
            val deleted = runSafely { repository.delete(id) }.isSuccess
            if (deleted) forgetNotePreferences(listOf(id))
        }
    }

    fun deleteNotes(ids: Collection<Long>, onComplete: (Int) -> Unit) {
        runBulkNoteAction(
            ids = ids,
            onComplete = { changed ->
                // 只有真正删除成功后才清偏好：失败时笔记还在列表里，阅读位置不能丢。
                forgetNotePreferences(ids)
                onComplete(changed)
            },
            action = repository::deleteMany
        )
    }

    fun starNotes(ids: Collection<Long>, onComplete: (Int) -> Unit) {
        runBulkNoteAction(ids, onComplete, repository::starMany)
    }
}

class NotesViewModelFactory(
    private val repository: NotesRepository,
    private val webDavConfigStore: WebDavConfigStore,
    private val webDavBackupClient: WebDavBackupClient,
    private val folderSelectionPreferences: FolderSelectionPreferences,
    private val appSortingPreferences: AppSortingPreferences,
    private val notePositionStore: NotePositionStore,
    private val noteFormatOverrideStore: NoteFormatOverrideStore
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(NotesViewModel::class.java))
        return NotesViewModel(
            repository,
            webDavConfigStore,
            webDavBackupClient,
            folderSelectionPreferences,
            appSortingPreferences,
            notePositionStore,
            noteFormatOverrideStore
        ) as T
    }
}
