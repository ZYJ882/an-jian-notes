package com.example.anjiannotes


import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.anjiannotes.data.ALL_FOLDERS_ID
import com.example.anjiannotes.data.DEFAULT_FOLDER_ID
import com.example.anjiannotes.data.FolderEntity
import com.example.anjiannotes.data.NoteEntity
import com.example.anjiannotes.data.NoteFormatOverrideStore
import com.example.anjiannotes.data.NotesRepository
import com.example.anjiannotes.data.STARRED_FOLDER_ID
import com.example.anjiannotes.data.WebDavRemoteSnapshot
import com.example.anjiannotes.ui.rememberTwoPane
import com.example.anjiannotes.ui.EditorSeed
import com.example.anjiannotes.ui.ImportReadResult
import com.example.anjiannotes.ui.LocalMarkdownFontFamily
import com.example.anjiannotes.ui.NoteFormatMode
import com.example.anjiannotes.ui.looksLikeMarkdown
import com.example.anjiannotes.ui.markdownToListPreview
import com.example.anjiannotes.ui.plainTextToListPreview
import com.example.anjiannotes.ui.readTextImport
import com.example.anjiannotes.ui.theme.AnJianTheme
import com.example.anjiannotes.ui.theme.AppearanceMode
import com.example.anjiannotes.ui.theme.MotionLevel
import com.example.anjiannotes.ui.theme.NoteFont
import com.example.anjiannotes.ui.theme.NotoSansSC
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class NoteExportPayload(
    val fileName: String,
    val content: String
)

/** 读取用户选中的文本文件（备份解码前统一走这里，UTF-8 与错误文案保持一致）。 */
private fun readTextFromUri(context: Context, uri: Uri, failure: String): String =
    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        ?: error(failure)

@Composable
private fun rememberNoteFontFamily(font: NoteFont, customPath: String?): FontFamily {
    return remember(font, customPath) {
        when (font) {
            NoteFont.DEFAULT -> NotoSansSC
            NoteFont.SONG -> FontFamily.Serif
            NoteFont.CUSTOM -> customPath?.let { path ->
                runCatching { FontFamily(Font(File(path))) }.getOrNull()
            } ?: NotoSansSC
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as AnJianApplication
        setContent {
            val appearanceMode by app.appearancePreferences.mode.collectAsStateWithLifecycle()
            val motionLevel by app.motionPreferences.level.collectAsStateWithLifecycle()
            val keepScreenOnWhileReading by app.readingPreferences.keepScreenOn.collectAsStateWithLifecycle()
            val keepListPosition by app.readingPreferences.keepListPosition.collectAsStateWithLifecycle()
            val noteFont by app.fontPreferences.font.collectAsStateWithLifecycle()
            val customFontPath by app.fontPreferences.customPath.collectAsStateWithLifecycle()
            var factory by remember { mutableStateOf<NotesViewModelFactory?>(null) }

            // 让 Activity 尽快交出主线程以绘制首帧；Room 与依赖组装在后台完成后再进入首页。
            LaunchedEffect(app) {
                factory = withContext(Dispatchers.Default) {
                    val database = app.database
                    NotesViewModelFactory(
                        NotesRepository(database, database.noteDao(), database.folderDao()),
                        app.webDavConfigStore,
                        app.webDavBackupClient,
                        app.folderSelectionPreferences,
                        app.appSortingPreferences,
                        app.notePositionStore,
                        app.noteFormatOverrideStore
                    )
                }
            }

            AnJianTheme(
                appearanceMode = appearanceMode,
                motionLevel = motionLevel,
                systemDarkTheme = isSystemInDarkTheme()
            ) {
                val viewModelFactory = factory
                if (viewModelFactory == null) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
                } else {
                    val notesViewModel: NotesViewModel = viewModel(factory = viewModelFactory)
                    CompositionLocalProvider(LocalMarkdownFontFamily provides rememberNoteFontFamily(noteFont, customFontPath)) {
                        NotesApp(
                            viewModel = notesViewModel,
                            appearanceMode = appearanceMode,
                            motionLevel = motionLevel,
                            keepScreenOnWhileReading = keepScreenOnWhileReading,
                            keepListPosition = keepListPosition,
                            noteFont = noteFont,
                            customFontPath = customFontPath,
                            externalFileUri = intent.data,
                            onAppearanceChange = app.appearancePreferences::setMode,
                            onMotionLevelChange = app.motionPreferences::setLevel,
                            onKeepScreenOnWhileReadingChange = app.readingPreferences::setKeepScreenOn,
                            onKeepListPositionChange = app.readingPreferences::setKeepListPosition,
                            onFontChange = app.fontPreferences::setFont,
                            onCustomFontPath = app.fontPreferences::setCustomPath
                        )
                    }
                }
            }
        }
    }
}

internal enum class InlineEditTarget { TITLE, CONTENT }
internal enum class DetailMode { PREVIEW, EDIT }
internal enum class AutoSaveState { IDLE, SAVING, SAVED }

/** 导出文件名清洗：剔除各平台文件系统保留字符。预编译，避免每次导出重复编译。 */
internal val ExportUnsafeFileNamePattern = Regex("[\\\\/:*?\\\"<>|]")

/** 新建草稿是否为空：标题与正文均无有效字符（含纯空白）即视为空，不应留下空笔记。 */
internal fun isNewDraftEmpty(draftTitle: String, draftContent: String): Boolean =
    draftTitle.isBlank() && draftContent.isBlank()

/**
 * 新建草稿离开详情页的策略：仅有有效内容的新建页才需要强制写入一次；
 * 空草稿一律不落库（未写入过直接返回，已写入过的空记录则删除）。
 */
internal fun shouldForceFinalDraftSave(
    isNewNote: Boolean,
    savedNoteId: Long,
    draftTitle: String,
    draftContent: String
): Boolean = isNewNote && savedNoteId == 0L && !isNewDraftEmpty(draftTitle, draftContent)

/**
 * 每次编辑事件同步生成的不可变保存快照，避免组合重绘前读取到旧文本。
 *
 * 快照里存「格式模式」而不是已经判定好的 `isMarkdown`：旧实现在每次按键（markEdited）时
 * 就对整篇正文重跑一遍 Markdown 特征识别，只为填这个布尔值；改为在真正落库的那一刻
 * （保存前）用当前模式解析一次，输入路径上的全文扫描从「每键一次」降为「每次保存一次」。
 */
internal data class NoteDraftSnapshot(
    val title: String,
    val content: String,
    val color: Long,
    val isPinned: Boolean,
    val isTopPinned: Boolean,
    val formatMode: NoteFormatMode,
    val folderId: Long
)

internal data class NoteListPreviewKey(
    val id: Long,
    val updatedAt: Long,
    val formatOverride: String? = null
)

/**
 * 列表预览与 MD 角标的格式判定：与详情页同源 —— 手动选择的显示格式优先于存储标记
 * 与内容特征。旧实现只认 `isMarkdown || looksLikeMarkdown`，详情页切到「纯文本」后，
 * 列表卡片仍会显示 MD 角标并按 Markdown 清洗摘要，两处看起来不是同一条笔记。
 */
internal fun noteUsesMarkdownPreview(
    note: NoteEntity,
    formatOverride: String? = null
): Boolean = when (formatOverride) {
    NoteFormatOverrideStore.MARKDOWN -> true
    NoteFormatOverrideStore.PLAIN -> false
    // 没手动选过：存了 Markdown 标记就按 Markdown，否则按正文特征自动识别。
    else -> note.isMarkdown || looksLikeMarkdown(note.content)
}

/**
 * 列表项离开并重新进入可视区时，Compose 可能需要重新组合该项。
 * 缓存已生成的轻量摘要，避免再次执行多轮 Markdown 正则替换。
 */
internal object NoteListPreviewCache {
    private const val MAX_ENTRIES = 128

    /** 一条摘要连同「是否按 Markdown 呈现」一起缓存：格式识别只做一次，卡片与摘要共用同一结论。 */
    private data class Entry(val text: String, val usesMarkdown: Boolean)

    private val values = object : LinkedHashMap<NoteListPreviewKey, Entry>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<NoteListPreviewKey, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    fun get(note: NoteEntity, formatOverride: String? = null): String = entry(note, formatOverride).text

    /** 列表卡片上的「MD」角标：与摘要同源，不再在每次重组时对正文重跑一遍格式识别。 */
    fun usesMarkdown(note: NoteEntity, formatOverride: String? = null): Boolean = entry(note, formatOverride).usesMarkdown

    private fun entry(note: NoteEntity, formatOverride: String?): Entry {
        // 手动格式覆盖进入缓存键：同一篇笔记切换「纯文本 / Markdown」后摘要与角标立即分属两套结果。
        val key = NoteListPreviewKey(note.id, note.updatedAt, formatOverride)
        return values[key] ?: createEntry(note, formatOverride).also { values[key] = it }
    }

    private fun createEntry(note: NoteEntity, formatOverride: String?): Entry {
        // 旧实现 get() 先为拼 key 调一次 noteUsesMarkdownPreview，createPreview() 里又调一次，
        // 同一条笔记同一次取摘要要做两遍全文特征扫描；现在只判定一次。
        val usesMarkdown = noteUsesMarkdownPreview(note, formatOverride)
        val text = if (usesMarkdown) {
            markdownToListPreview(note.content)
        } else {
            plainTextToListPreview(note.content)
        }
        return Entry(text, usesMarkdown)
    }
}

internal val NoteDateFormatter = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA)
}

internal sealed interface AppPage {
    data object List : AppPage
    data class Detail(
        val note: NoteEntity?,
        val seed: EditorSeed = EditorSeed(),
        val folderId: Long = DEFAULT_FOLDER_ID,
        val initialContentCursor: Int? = null,
        val initialPinned: Boolean = false
    ) : AppPage
    data object Settings : AppPage
    data object Appearance : AppPage
    data object Motion : AppPage
}

/**
 * 双栏模式下详情 pane 的离开意图。
 *
 * 详情页的离开必须经过自身的最终保存确认（finalizeAndLeave），因此「切换选中 /
 * 提升为整页 / 降级回双栏」都由宿主先记录意图、再请求离开，详情保存完成后回调
 * onBack 时统一应用，避免组合直接销毁导致防抖窗内的最后编辑丢失。
 */
internal sealed interface DetailExitIntent {
    /** 切换到另一篇笔记（双栏内点选）。 */
    data class Switch(val target: AppPage.Detail) : DetailExitIntent

    /** 窗口缩窄（旋转/分屏/合上折叠屏）：把双栏选中态提升为整页导航。 */
    data object Promote : DetailExitIntent

    /** 窗口展宽（旋转回来/展开折叠屏）：把整页导航降级回双栏选中态。 */
    data object Demote : DetailExitIntent
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesApp(
    viewModel: NotesViewModel,
    appearanceMode: AppearanceMode,
    motionLevel: MotionLevel,
    keepScreenOnWhileReading: Boolean,
    keepListPosition: Boolean,
    noteFont: NoteFont,
    customFontPath: String?,
    externalFileUri: Uri?,
    onAppearanceChange: (AppearanceMode) -> Unit,
    onMotionLevelChange: (MotionLevel) -> Unit,
    onKeepScreenOnWhileReadingChange: (Boolean) -> Unit,
    onKeepListPositionChange: (Boolean) -> Unit,
    onFontChange: (NoteFont) -> Unit,
    onCustomFontPath: (String) -> Unit
) {
    val context = LocalContext.current
    val notePositionStore = remember(context.applicationContext) {
        (context.applicationContext as AnJianApplication).notePositionStore
    }
    val formatOverrideStore = remember(context.applicationContext) {
        (context.applicationContext as AnJianApplication).noteFormatOverrideStore
    }
    // 详情页切换「显示格式」后，列表卡片的摘要与 MD 角标要立即跟随，而不是等自动保存落库。
    val formatOverrideRevision by formatOverrideStore.revision.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val noteListSortByOpen by viewModel.noteListSortByRecentOpen.collectAsStateWithLifecycle()
    val activeFolderId by viewModel.activeFolderId.collectAsStateWithLifecycle()
    val isGlobalSearch by viewModel.isGlobalSearch.collectAsStateWithLifecycle()
    val webDavConfig by viewModel.webDavConfig.collectAsStateWithLifecycle()
    val webDavTask by viewModel.webDavTask.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf<AppPage>(AppPage.List) }
    // 双栏（平板 ≥840dp）：selectedDetail 为详情 pane 当前选中目标（null = 空态占位）。
    // 切换选中/窗口变化引起的详情离开都先记录意图再请求离开（见 DetailExitIntent），
    // 由详情自身完成最终保存后于 onBack 统一应用，避免组合销毁丢失防抖窗内的编辑。
    val twoPane = rememberTwoPane()
    // 详情页的可选收藏夹列表（去掉虚拟的「星标笔记」入口）：列表变化时才重算，
    // 不再在每次重组时为整页 / 双栏两处各 filter 一遍。
    val detailFolders = remember(folders) { folders.filterNot { it.id == STARRED_FOLDER_ID } }
    var selectedDetail by remember { mutableStateOf<AppPage.Detail?>(null) }
    var pendingDetailIntent by remember { mutableStateOf<DetailExitIntent?>(null) }
    var detailLeaveRequest by remember { mutableStateOf(0) }
    // 编辑器保存作用域提升到 NotesApp：详情 pane 离开组合时，未落盘的防抖保存不随之取消
    // （queueSaveNote 本身在 viewModelScope 执行，写入与组合生命周期解耦）。
    val appEditorScope = rememberCoroutineScope()
    var showSearch by remember { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var noteToDelete by remember { mutableStateOf<NoteEntity?>(null) }
    var folderToDelete by remember { mutableStateOf<FolderEntity?>(null) }
    var folderMenuFor by remember { mutableStateOf<FolderEntity?>(null) }
    var folderToRename by remember { mutableStateOf<FolderEntity?>(null) }
    var folderToSort by remember { mutableStateOf<FolderEntity?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showBackupMenu by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var pendingBackupPayload by remember { mutableStateOf<String?>(null) }
    var pendingRestorePayload by remember { mutableStateOf<String?>(null) }
    var pendingTextBackupPayload by remember { mutableStateOf<String?>(null) }
    var pendingTextRestorePayload by remember { mutableStateOf<String?>(null) }
    var pendingMarkdownZipPayload by remember { mutableStateOf<ByteArray?>(null) }
    var pendingMarkdownZipRestorePayload by remember { mutableStateOf<ByteArray?>(null) }
    var pendingNoteExport by remember { mutableStateOf<NoteExportPayload?>(null) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var pendingWebDavRestore by remember { mutableStateOf<WebDavRemoteSnapshot?>(null) }
    val fileIoScope = rememberCoroutineScope()
    // 已删除笔记的墓碑集合：删除确认后，迟到的防抖保存（双栏切选中、整页返回时正在飞行的那次写入）
    // 不得把这条笔记再 upsert 回列表。恢复备份会重建整库 id 空间，届时清空。
    val deletedNoteIds = remember { mutableSetOf<Long>() }
    // 「从其他应用打开文件」只处理一次：旧实现只在 URI 变化时重跑，但 Activity 因字体缩放 /
    // 语言切换 / 进程重建再次创建时 Intent 仍是同一个 URI，会重复导入并多出一篇相同笔记。
    // 用可保存的状态记住已处理的 URI，重建后同样跳过。
    var handledExternalUri by rememberSaveable { mutableStateOf("") }

    fun <T> runFileOperation(
        failurePrefix: String,
        operation: () -> T,
        onSuccess: (T) -> Unit
    ) {
        fileIoScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(operation) }
            result.onSuccess(onSuccess)
                .onFailure { feedbackMessage = "$failurePrefix：${it.message ?: "无法读写文件"}" }
        }
    }

    fun writableFolderId(): Long = when (activeFolderId) {
        STARRED_FOLDER_ID, ALL_FOLDERS_ID -> DEFAULT_FOLDER_ID
        else -> activeFolderId
    }

    // 「关闭列表顶部搜索」的单一决策点：系统返回与右上角 × 共用，保证收起、
    // 清空关键词、退出全局搜索始终作为一个整体动作，不会各自漂移。
    fun closeListSearch() {
        showSearch = false
        viewModel.setSearchQuery("")
        if (isGlobalSearch) viewModel.closeGlobalSearch()
    }

    // 「清空双栏选中详情」的单一决策点：批量删除、单条删除确认命中当前 pane
    // 笔记时共用，选中态与离开意图/令牌一并归零，避免残留令牌重复触发保存。
    fun clearDetailPaneSelection() {
        selectedDetail = null
        pendingDetailIntent = null
        detailLeaveRequest = 0
    }

    /** 打开详情目标：单栏走整页导航；双栏先冲刷当前详情的未保存内容再切换选中。 */
    fun openDetailTarget(target: AppPage.Detail) {
        if (!twoPane) {
            page = target
            return
        }
        val current = selectedDetail
        // 同一篇已入库笔记的重复点选视为无变化：pane 已在展示该笔记，重新赋值会因
        // seed 变化重置详情 remember 状态，把编辑中的内容覆盖为旧快照。
        // 新草稿（note == null）之间或草稿与笔记之间一律走冲刷路径。
        val sameNote = current != null && target.note != null && current.note?.id == target.note?.id
        if (current != null && !sameNote) {
            pendingDetailIntent = DetailExitIntent.Switch(target)
            detailLeaveRequest += 1
        } else if (current == null) {
            selectedDetail = target
            pendingDetailIntent = null
        }
    }

    /** 详情离开后的善后与意图应用：整页导航与双栏 pane 共用。 */
    fun handleDetailBack(wasNewNote: Boolean, returnedFolderId: Long, returnedNoteId: Long) {
        if (wasNewNote && returnedNoteId > 0L) {
            // “已保存”仅会在 Room 写入完成后显示；返回时定位到新笔记所在收藏夹，
            // 并清除旧搜索条件，避免首个草稿因列表筛选而看似消失。
            if (activeFolderId != STARRED_FOLDER_ID && activeFolderId != returnedFolderId) {
                viewModel.selectFolder(returnedFolderId)
            }
            if (query.isNotBlank()) viewModel.setSearchQuery("")
        } else if (activeFolderId == STARRED_FOLDER_ID && returnedFolderId != STARRED_FOLDER_ID) {
            viewModel.selectFolder(returnedFolderId)
        }
        when (val intent = pendingDetailIntent) {
            null -> {
                // 详情自身发起离开（系统返回/返回箭头/专注模式退出后的返回）。
                // 双栏下 page 仍可能是 Detail（如从其他应用打开文件后由整页详情承载）：
                // 此时也必须回到列表，否则 page 永远停在 Detail，返回键变成死循环。
                selectedDetail = null
                if (!twoPane || page is AppPage.Detail) page = AppPage.List
            }
            is DetailExitIntent.Switch -> {
                // 与 Demote 同理：目标快照刷新为列表最新实体，避免展示点选瞬间的旧内容。
                val target = intent.target
                val latest = target.note?.id?.let { id -> notes.firstOrNull { it.id == id } }
                selectedDetail = target.copy(note = latest ?: target.note)
                page = AppPage.List
            }
            DetailExitIntent.Promote -> {
                // 新草稿不提升为整页：草稿已入库并出现在列表，点选即可打开；
                // 若用空 seed 重建详情会用空白内容覆盖已保存草稿的显示。
                val target = selectedDetail
                if (target != null && target.note != null) {
                    page = target
                } else {
                    selectedDetail = null
                    page = AppPage.List
                }
            }
            DetailExitIntent.Demote -> {
                // 整页导航持有的 NoteEntity 是打开时的快照，编辑已由 finalizeAndLeave
                // 落库；从当前列表 Flow 取最新实体替换，避免 pane 显示编辑前的旧内容。
                // 列表被筛选不含该笔记时回退旧快照（内容已在库中，不影响正确性）。
                val detail = page as? AppPage.Detail
                val latest = detail?.note?.id?.let { id -> notes.firstOrNull { it.id == id } }
                selectedDetail = detail?.copy(note = latest ?: detail.note)
                page = AppPage.List
            }
        }
        pendingDetailIntent = null
        detailLeaveRequest = 0
    }

    fun saveImportedDirectly(note: EditorSeed) {
        val folderId = writableFolderId()
        val pinned = activeFolderId == STARRED_FOLDER_ID
        fileIoScope.launch {
            runCatching {
                viewModel.queueSaveNote(
                    id = 0L,
                    title = note.title,
                    content = note.content,
                    color = 0xFFF5F0E8,
                    pinned = pinned,
                    topPinned = false,
                    markdown = note.formatMode.resolvesToMarkdown(note.content),
                    folderId = folderId
                ).await()
            }.onSuccess {
                // 与新建笔记返回列表同一原则：清掉旧关键词，避免刚导入的笔记被当前搜索条件
                // 过滤掉而「看似没有导入」。仅清关键词，不关闭搜索栏，用户可继续搜索。
                if (query.isNotBlank()) viewModel.setSearchQuery("")
                feedbackMessage = "已导入 1 条笔记"
            }.onFailure {
                feedbackMessage = "导入保存失败：${it.message ?: "无法保存笔记"}"
            }
        }
    }

    LaunchedEffect(externalFileUri) {
        val selectedUri = externalFileUri ?: return@LaunchedEffect
        val uriKey = selectedUri.toString()
        if (handledExternalUri == uriKey) return@LaunchedEffect
        handledExternalUri = uriKey
        runFileOperation("打开文件失败", { readTextImport(context, selectedUri) }) { result ->
            when (result) {
                is ImportReadResult.Success -> {
                    val folderId = writableFolderId()
                    val pinned = activeFolderId == STARRED_FOLDER_ID
                    fileIoScope.launch {
                        runCatching {
                            val createdAt = System.currentTimeMillis()
                            val markdown = result.note.formatMode.resolvesToMarkdown(result.note.content)
                            val id = viewModel.queueSaveNote(
                                id = 0L,
                                title = result.note.title,
                                content = result.note.content,
                                color = 0xFFF5F0E8,
                                pinned = pinned,
                                topPinned = false,
                                markdown = markdown,
                                folderId = folderId,
                                createdAt = createdAt
                            ).await()
                            // 走统一入口：双栏下放进详情 pane（当前已有别的笔记在编辑时先冲刷再切换），
                            // 单栏下仍是整页导航。旧实现直接改 page，双栏时会绕过详情 pane 的保存交接，
                            // 返回时 page 又停在 Detail，用户被卡在详情页出不来。
                            openDetailTarget(
                                AppPage.Detail(
                                    note = NoteEntity(
                                        id = id,
                                        title = result.note.title,
                                        content = result.note.content,
                                        color = 0xFFF5F0E8,
                                        createdAt = createdAt,
                                        updatedAt = createdAt,
                                        isPinned = pinned,
                                        isMarkdown = markdown,
                                        folderId = folderId
                                    ),
                                    folderId = folderId
                                )
                            )
                        }.onFailure {
                            feedbackMessage = "打开文件保存失败：${it.message ?: "无法保存笔记"}"
                        }
                    }
                }
                is ImportReadResult.Failure -> importError = result.message
            }
        }
    }

    val backupSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingBackupPayload
        pendingBackupPayload = null
        if (uri != null && payload != null) {
            runFileOperation("备份导出失败", {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
                    ?: error("无法写入所选位置")
            }) {
                feedbackMessage = "备份已导出"
            }
        }
    }

    val noteExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/*")
    ) { uri ->
        val payload = pendingNoteExport
        pendingNoteExport = null
        if (uri != null && payload != null) {
            runFileOperation("笔记导出失败", {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(payload.content)
                } ?: error("无法写入所选位置")
            }) {
                feedbackMessage = "笔记已导出"
            }
        }
    }
    fun launchNoteExport(title: String, content: String, markdown: Boolean) {
        val extension = if (markdown) "md" else "txt"
        val safeTitle = title.trim()
            .ifBlank { "未命名笔记" }
            .replace(ExportUnsafeFileNamePattern, "_")
            .take(80)
            .ifBlank { "未命名笔记" }
        pendingNoteExport = NoteExportPayload(
            fileName = "$safeTitle.$extension",
            content = content
        )
        noteExportLauncher.launch("$safeTitle.$extension")
    }

    // 详情页在「整页导航」与「双栏 pane」两个位置各挂一次，这里把两处逐字重复的回调收口成同一份实现。
    fun detailOnSave(
        id: Long,
        title: String,
        content: String,
        color: Long,
        pinned: Boolean,
        topPinned: Boolean,
        markdown: Boolean,
        folderId: Long,
        createdAt: Long
    ): Deferred<Long> {
        if (id != 0L && deletedNoteIds.contains(id)) {
            // 该笔记已被删除：丢弃这次迟到保存并返回原 id，让保存队列正常收束，而不是把行写回来。
            return CompletableDeferred(id)
        }
        return viewModel.queueSaveNote(id, title, content, color, pinned, topPinned, markdown, folderId, createdAt)
    }

    fun detailOnDiscardEmptyDraft(noteId: Long) {
        if (noteId > 0L) deletedNoteIds.add(noteId)
        viewModel.deleteNote(noteId)
    }

    fun detailOnCopyToFolder(note: NoteEntity, folderId: Long) {
        // note.id 仍是源笔记 id（ViewModel 落库时才把副本 id 置 0 重建）。
        val formatOverride = formatOverrideStore.load(note.id)
        viewModel.copyNoteToFolder(
            note = note,
            folderId = folderId,
            onSuccess = { newNoteId ->
                // 手动显示格式随副本保留：否则原文设为「纯文本」的笔记复制后会按内容特征
                // 重新被判成 Markdown，同一份内容在两个收藏夹里显示不同。
                if (formatOverride != null && newNoteId > 0L) {
                    formatOverrideStore.save(newNoteId, formatOverride)
                }
                feedbackMessage = "已复制到收藏夹"
            },
            onFailure = { feedbackMessage = "复制失败：$it" }
        )
    }

    // 详情页在「双栏 pane」与「整页导航」两处挂载，参数与回调逐字相同。收口成一个 Composable
    // lambda 后只需维护一份：新增详情回调、调整 folders / store 传参时不会再漏改其中一处。
    val detailPage: @Composable (AppPage.Detail) -> Unit = { detail ->
        NoteDetailPage(
            note = detail.note,
            seed = detail.seed,
            initialFolderId = detail.folderId,
            initialContentCursor = detail.initialContentCursor,
            initialPinned = detail.initialPinned,
            folders = detailFolders,
            positionStore = notePositionStore,
            formatOverrideStore = formatOverrideStore,
            keepScreenOnWhileReading = keepScreenOnWhileReading,
            editorScope = appEditorScope,
            leaveRequest = detailLeaveRequest,
            onBack = { returnedFolderId, returnedNoteId ->
                handleDetailBack(detail.note == null, returnedFolderId, returnedNoteId)
            },
            onSave = ::detailOnSave,
            onDelete = { target -> noteToDelete = target },
            onDiscardEmptyDraft = ::detailOnDiscardEmptyDraft,
            onExport = { title, content, markdown -> launchNoteExport(title, content, markdown) },
            onCopyToFolder = ::detailOnCopyToFolder
        )
    }

    val textBackupSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val payload = pendingTextBackupPayload
        pendingTextBackupPayload = null
        if (uri != null && payload != null) {
            runFileOperation("TXT 备份导出失败", {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
                    ?: error("无法写入所选位置")
            }) {
                feedbackMessage = "TXT 明文备份已导出"
            }
        }
    }

    val backupOpenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selectedUri ->
            runFileOperation("备份文件读取失败", { readTextFromUri(context, selectedUri, "无法读取所选文件") }) { raw ->
                pendingRestorePayload = raw
            }
        }
    }

    val textBackupOpenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selectedUri ->
            runFileOperation("TXT 备份文件读取失败", { readTextFromUri(context, selectedUri, "无法读取所选文件") }) { raw ->
                pendingTextRestorePayload = raw
            }
        }
    }

    val markdownZipSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val payload = pendingMarkdownZipPayload
        pendingMarkdownZipPayload = null
        if (uri != null && payload != null) {
            runFileOperation("ZIP 备份导出失败", {
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload) }
                    ?: error("无法写入所选位置")
            }) {
                feedbackMessage = "Markdown ZIP 备份已导出"
            }
        }
    }

    val markdownZipOpenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selectedUri ->
            runFileOperation("ZIP 备份读取失败", {
                context.contentResolver.openInputStream(selectedUri)?.use { it.readBytes() }
                    ?: error("无法读取所选文件")
            }) { payload ->
                pendingMarkdownZipRestorePayload = payload
            }
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selectedUri ->
            runFileOperation("导入失败", { readTextImport(context, selectedUri) }) { result ->
                when (result) {
                    is ImportReadResult.Success -> {
                        saveImportedDirectly(EditorSeed(result.note.title, result.note.content, result.note.formatMode))
                    }
                    is ImportReadResult.Failure -> importError = result.message
                }
            }
        }
    }

    // —— 系统返回逐级回退（手机 / 手表 / 平板一致，兼容 Android 13+ 预测性返回手势）——
    // 注册顺序即优先级从低到高：组合更深的处理器（列表页多选与抽屉、对话框独立窗口、
    // 详情页自身的分层返回）先于这里收到事件；本组只在对应层级没有更深层拦截时生效，
    // 保证任何二级状态按系统返回都是逐级回退，而不是直接退出应用。
    // 1) 双栏（平板/横屏宽屏）右栏有选中详情：返回先冲刷详情未保存内容并回空态，
    //    再按一次才退出应用。复用详情离开令牌（pendingDetailIntent 保持空意图，
    //    finalize 完成后 handleDetailBack 的空意图分支会清空选中；最终保存失败时
    //    详情不离开，令牌可重试）。
    BackHandler(enabled = twoPane && page is AppPage.List && selectedDetail != null) {
        detailLeaveRequest += 1
    }
    // 2) 设置层级：动效 / 外观 → 设置 → 列表。目标由纯函数 settingsBackTarget
    //    统一给出（见 BackNavigation.kt），与各设置页返回箭头共用同一决策点。
    BackHandler(
        enabled = page is AppPage.Settings || page is AppPage.Appearance || page is AppPage.Motion
    ) {
        page = settingsBackTarget(page)
    }
    // 3) 列表页搜索栏展开：返回先收起搜索并清空查询。抽屉与多选的返回处理注册在
    //    列表页内部（组合更深、优先级更高），抽屉开着或多选时优先关抽屉/退多选；
    //    顶部创建菜单与各对话框是弹出层，返回事件由其自身窗口消费，不经过这里。
    BackHandler(enabled = page is AppPage.List && showSearch) {
        closeListSearch()
    }

    // 双栏与整页随窗口互转：缩窄（旋转/退出分屏/合上折叠屏）把选中态提升为整页导航，
    // 展宽（旋转回来/进入分屏/展开折叠屏）把整页降级回双栏。两者都先请求详情完成
    // 最终保存（leaveRequest 令牌），保存完成后由 handleDetailBack 应用意图。
    LaunchedEffect(twoPane) {
        if (!twoPane && page is AppPage.List && selectedDetail != null) {
            pendingDetailIntent = DetailExitIntent.Promote
            detailLeaveRequest += 1
        } else if (twoPane && page is AppPage.Detail) {
            pendingDetailIntent = DetailExitIntent.Demote
            detailLeaveRequest += 1
        }
    }

    when (val currentPage = page) {
        AppPage.List -> NotesListPage(
            notes = notes,
            folders = folders,
            activeFolderId = activeFolderId,
            query = query,
            showSearch = showSearch,
            globalSearch = isGlobalSearch,
            onSearchToggle = {
                // 关闭走单一决策点，与系统返回行为一致；展开时进入全局搜索
                // （面向全部笔记，不受当前收藏夹限制，收藏夹仍可经抽屉单独浏览）。
                if (showSearch) {
                    closeListSearch()
                } else {
                    showSearch = true
                    viewModel.openGlobalSearch()
                }
            },
            onSearchChange = viewModel::setSearchQuery,
            onFolderSelected = viewModel::selectFolder,
            onCreateFolder = { showNewFolderDialog = true },
            onOpenSettings = { page = AppPage.Settings },
            createMenuExpanded = showCreateMenu,
            onCreateMenuExpanded = { showCreateMenu = it },
            onNewNote = {
                openDetailTarget(
                    AppPage.Detail(
                        note = null,
                        folderId = writableFolderId(),
                        initialPinned = activeFolderId == STARRED_FOLDER_ID
                    )
                )
            },
            onImportFile = { fileLauncher.launch(arrayOf("text/plain", "text/markdown", "text/x-markdown", "text/*")) },
            onImportClipboard = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val recentText = clipboard.primaryClip?.let { clip ->
                    (0 until clip.itemCount)
                        .asSequence()
                        .mapNotNull { index -> clip.getItemAt(index).coerceToText(context)?.toString() }
                        .firstOrNull { it.isNotBlank() }
                }.orEmpty()
                if (recentText.isBlank()) {
                    feedbackMessage = "剪贴板没有可导入的文本"
                } else {
                    saveImportedDirectly(EditorSeed("", recentText, NoteFormatMode.AUTO))
                }
            },
            onOpenNote = { note, contentCursor ->
                // 打开即刷新“最近打开”时间戳，供“笔记按最近打开置顶”排序使用。
                viewModel.noteOpened(note.id)
                openDetailTarget(
                    AppPage.Detail(note = note, folderId = note.folderId, initialContentCursor = contentCursor)
                )
            },
            onToggleStar = viewModel::toggleStar,
            onToggleTopPin = viewModel::toggleTopPin,
            onFolderLongPress = { folderMenuFor = it },
            onBatchDelete = { ids ->
                // 先立墓碑再删：删除前 700ms 内的最后编辑仍在防抖窗口里，没有墓碑它会把已删除的行写回来。
                deletedNoteIds.addAll(ids)
                viewModel.deleteNotes(ids) { deletedCount ->
                    feedbackMessage = "已删除 $deletedCount 条笔记"
                    // 双栏下被选中的笔记也在删除集合内：取消选中，避免 pane 展示已删除笔记。
                    val selectedId = selectedDetail?.note?.id
                    if (selectedId != null && selectedId in ids) {
                        clearDetailPaneSelection()
                    }
                }
            },
            onBatchStar = { ids ->
                viewModel.starNotes(ids) { starredCount ->
                    feedbackMessage = "已加入星标 $starredCount 条笔记"
                }
            },
            formatOverrideStore = formatOverrideStore,
            formatOverrideRevision = formatOverrideRevision,
            onBatchTopPin = { ids, topPinned ->
                viewModel.setTopPinnedNotes(ids, topPinned) { changedCount ->
                    feedbackMessage = if (topPinned) "已置顶 $changedCount 条笔记" else "已取消置顶 $changedCount 条笔记"
                }
            },
            rememberListPosition = keepListPosition,
            listPositionStore = (context.applicationContext as AnJianApplication).noteListPositionStore,
            twoPane = twoPane,
            paneSelectedNoteId = selectedDetail?.note?.id,
            detailPane = if (twoPane) {
                {
                    val detail = selectedDetail
                    if (detail == null) {
                        DetailPaneEmptyState(
                            onCreate = {
                                openDetailTarget(
                                    AppPage.Detail(
                                        note = null,
                                        folderId = writableFolderId(),
                                        initialPinned = activeFolderId == STARRED_FOLDER_ID
                                    )
                                )
                            }
                        )
                    } else {
                        detailPage(detail)
                    }
                }
            } else null
        )
        AppPage.Settings -> SettingsPage(
            onBack = { page = settingsBackTarget(currentPage) },
            onOpenAppearance = { page = AppPage.Appearance },
            appearanceMode = appearanceMode,
            onOpenMotion = { page = AppPage.Motion },
            motionLevel = motionLevel,
            keepScreenOnWhileReading = keepScreenOnWhileReading,
            onKeepScreenOnWhileReadingChange = onKeepScreenOnWhileReadingChange,
            keepListPosition = keepListPosition,
            onKeepListPositionChange = onKeepListPositionChange,
            noteListSortByOpen = noteListSortByOpen,
            onNoteListSortByOpenChange = viewModel::setNoteListSortByRecentOpen,
            onBackupClick = { showBackupMenu = true },
            onWebDavClick = { showWebDavDialog = true },
            webDavConfigured = webDavConfig != null
        )
        AppPage.Appearance -> AppearanceSettingsPage(
            appearanceMode = appearanceMode,
            noteFont = noteFont,
            customFontPath = customFontPath,
            onBack = { page = settingsBackTarget(currentPage) },
            onSelect = onAppearanceChange,
            onFontSelect = onFontChange,
            onCustomFontPath = onCustomFontPath
        )
        AppPage.Motion -> MotionSettingsPage(
            motionLevel = motionLevel,
            onBack = { page = settingsBackTarget(currentPage) },
            onSelect = onMotionLevelChange
        )
        is AppPage.Detail -> detailPage(currentPage)
    }

    noteToDelete?.let { note ->
        ConfirmDeleteDialog(
            onDismiss = { noteToDelete = null },
            onConfirm = {
                // 立墓碑后再删：正在编辑中的那条笔记即便还有一次防抖保存没落盘也不会“复活”。
                deletedNoteIds.add(note.id)
                viewModel.deleteNote(note.id)
                noteToDelete = null
                page = AppPage.List
                // 双栏下删除的正是 pane 选中笔记：清选中回空态，避免详情页继续展示已删除内容。
                if (selectedDetail?.note?.id == note.id) {
                    clearDetailPaneSelection()
                }
            }
        )
    }
    folderToDelete?.let { folder ->
        FolderDeleteDialog(
            folder = folder,
            onDismiss = { folderToDelete = null },
            onConfirm = {
                viewModel.deleteFolder(
                    folderId = folder.id,
                    onSuccess = { message ->
                        folderToDelete = null
                        feedbackMessage = message
                    },
                    onFailure = { message ->
                        folderToDelete = null
                        feedbackMessage = message
                    }
                )
            }
        )
    }
    folderMenuFor?.let { menuFolder ->
        FolderActionsMenuDialog(
            folder = menuFolder,
            onDismiss = { folderMenuFor = null },
            onRename = {
                folderMenuFor = null
                folderToRename = menuFolder
            },
            onSort = {
                folderMenuFor = null
                folderToSort = menuFolder
            },
            onDelete = {
                folderMenuFor = null
                folderToDelete = menuFolder
            }
        )
    }
    folderToRename?.let { renameTarget ->
        FolderRenameDialog(
            folder = renameTarget,
            onDismiss = { folderToRename = null },
            onConfirm = { name ->
                folderToRename = null
                viewModel.renameFolder(
                    folderId = renameTarget.id,
                    name = name,
                    onSuccess = { newName -> feedbackMessage = "已重命名为「$newName」" },
                    onFailure = { message -> feedbackMessage = message }
                )
            }
        )
    }
    folderToSort?.let { sortTarget ->
        FolderSortDialog(
            folderId = sortTarget.id,
            baseOrder = folders.filterNot { it.id == STARRED_FOLDER_ID },
            onDismiss = { folderToSort = null },
            onTop = { viewModel.moveFolderToTop(sortTarget.id) },
            onUp = { viewModel.moveFolderUp(sortTarget.id) },
            onDown = { viewModel.moveFolderDown(sortTarget.id) }
        )
    }
    importError?.let { message ->
        ImportErrorDialog(message = message, onDismiss = { importError = null })
    }
    if (showNewFolderDialog) {
        FolderNameDialog(
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { name ->
                viewModel.createFolder(
                    name = name,
                    onSuccess = { createdName ->
                        showNewFolderDialog = false
                        feedbackMessage = "已创建并切换到收藏夹：$createdName"
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            }
        )
    }
    if (showBackupMenu) {
        BackupMenuDialog(
            onDismiss = { showBackupMenu = false },
            onExportZip = {
                showBackupMenu = false
                viewModel.createMarkdownZipBackup(
                    onSuccess = { backup ->
                        pendingMarkdownZipPayload = backup
                        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        markdownZipSaveLauncher.launch("AnJian_Backup_$timestamp.zip")
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            },
            onImportZip = {
                showBackupMenu = false
                markdownZipOpenLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
            },
            onExportText = {
                showBackupMenu = false
                viewModel.createTextBackup(
                    onSuccess = { backup ->
                        pendingTextBackupPayload = backup
                        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        textBackupSaveLauncher.launch("AnJian_Text_Backup_$timestamp.txt")
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            },
            onImportText = {
                showBackupMenu = false
                textBackupOpenLauncher.launch(arrayOf("text/plain"))
            }
        )
    }
    pendingMarkdownZipRestorePayload?.let { backup ->
        RestoreBackupDialog(
            onDismiss = { pendingMarkdownZipRestorePayload = null },
            onConfirm = {
                viewModel.restoreMarkdownZipBackup(
                    payload = backup,
                    onSuccess = { message ->
                        // 恢复会重建整库 id 空间，旧墓碑可能挡住恢复出来的同 id 笔记，必须清空；
                        // 双栏里指向旧笔记的详情选中态也一并归零（格式覆盖 / 阅读位置由 ViewModel 统一清理）。
                        deletedNoteIds.clear()
                        clearDetailPaneSelection()
                        pendingMarkdownZipRestorePayload = null
                        feedbackMessage = message
                    },
                    onFailure = { message ->
                        pendingMarkdownZipRestorePayload = null
                        feedbackMessage = message
                    }
                )
            }
        )
    }
    pendingRestorePayload?.let { backup ->
        RestoreBackupDialog(
            onDismiss = { pendingRestorePayload = null },
            onConfirm = {
                viewModel.restoreBackup(
                    rawBackup = backup,
                    onSuccess = { message ->
                        deletedNoteIds.clear()
                        clearDetailPaneSelection()
                        pendingRestorePayload = null
                        feedbackMessage = message
                    },
                    onFailure = { message ->
                        pendingRestorePayload = null
                        feedbackMessage = message
                    }
                )
            }
        )
    }
    pendingTextRestorePayload?.let { backup ->
        RestoreTextBackupDialog(
            onDismiss = { pendingTextRestorePayload = null },
            onConfirm = {
                viewModel.restoreTextBackup(
                    rawBackup = backup,
                    onSuccess = { message ->
                        deletedNoteIds.clear()
                        clearDetailPaneSelection()
                        pendingTextRestorePayload = null
                        feedbackMessage = message
                    },
                    onFailure = { message ->
                        pendingTextRestorePayload = null
                        feedbackMessage = message
                    }
                )
            }
        )
    }
    if (showWebDavDialog) {
        WebDavBackupDialog(
            initialConfig = webDavConfig,
            onDismiss = { showWebDavDialog = false },
            onSave = { config ->
                viewModel.saveWebDavConfig(
                    config = config,
                    onSuccess = {
                        showWebDavDialog = false
                        feedbackMessage = "WebDAV 配置已安全保存"
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            },
            task = webDavTask,
            onTest = { config ->
                viewModel.testWebDav(
                    config = config,
                    onSuccess = { feedbackMessage = "WebDAV 连接正常" },
                    onFailure = { message -> feedbackMessage = message }
                )
            },
            onRestore = { config ->
                viewModel.previewWebDavRestore(
                    config = config,
                    onSuccess = { pendingWebDavRestore = it },
                    onFailure = { message -> feedbackMessage = message }
                )
            },
            onSync = { config ->
                viewModel.syncWebDav(
                    config = config,
                    onSuccess = { message ->
                        showWebDavDialog = false
                        feedbackMessage = message
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            }
        )
    }
    pendingWebDavRestore?.let { remote ->
        WebDavRestorePreviewDialog(
            remote = remote,
            onDismiss = {
                pendingWebDavRestore = null
                if (webDavTask == WebDavTask.RESTORE) viewModel.cancelWebDavRestorePreview()
            },
            onConfirm = {
                pendingWebDavRestore = null
                viewModel.confirmWebDavRestore(
                    remote = remote,
                    onSuccess = { message ->
                        deletedNoteIds.clear()
                        clearDetailPaneSelection()
                        showWebDavDialog = false
                        feedbackMessage = message
                    },
                    onFailure = { message -> feedbackMessage = message }
                )
            }
        )
    }
    feedbackMessage?.let { message ->
        FeedbackDialog(message = message, onDismiss = { feedbackMessage = null })
    }
}
