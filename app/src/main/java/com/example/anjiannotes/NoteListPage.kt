package com.example.anjiannotes

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.anjiannotes.data.FolderEntity
import com.example.anjiannotes.data.NoteEntity
import com.example.anjiannotes.data.NoteFormatOverrideStore
import com.example.anjiannotes.data.NoteListPositionStore
import com.example.anjiannotes.data.findSearchMatch
import com.example.anjiannotes.data.parseSearchTerms
import com.example.anjiannotes.data.STARRED_FOLDER_ID
import com.example.anjiannotes.ui.screenHorizontalPadding
import com.example.anjiannotes.ui.rememberIsWatchWindow
import com.example.anjiannotes.ui.contentMaxWidth
import com.example.anjiannotes.ui.contentWidthCap
import com.example.anjiannotes.ui.drawerMaxWidth
import com.example.anjiannotes.ui.listPaneWidth
import com.example.anjiannotes.ui.drawScrollbarThumb
import com.example.anjiannotes.ui.scrollbarThumbGeometry
import com.example.anjiannotes.ui.theme.motionSpec
import java.util.Date
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.FlowPreview


@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
internal fun NotesListPage(
    notes: List<NoteEntity>,
    folders: List<FolderEntity>,
    activeFolderId: Long,
    query: String,
    showSearch: Boolean,
    globalSearch: Boolean,
    onSearchToggle: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFolderSelected: (Long) -> Unit,
    onCreateFolder: () -> Unit,
    onOpenSettings: () -> Unit,
    createMenuExpanded: Boolean,
    onCreateMenuExpanded: (Boolean) -> Unit,
    onNewNote: () -> Unit,
    onImportFile: () -> Unit,
    onImportClipboard: () -> Unit,
    onOpenNote: (NoteEntity, Int?) -> Unit,
    onToggleStar: (NoteEntity) -> Unit,
    onToggleTopPin: (NoteEntity) -> Unit,
    onFolderLongPress: (FolderEntity) -> Unit,
    onBatchDelete: (Set<Long>) -> Unit,
    onBatchStar: (Set<Long>) -> Unit,
    onBatchTopPin: (Set<Long>, Boolean) -> Unit,
    // 手动显示格式（详情页菜单切换）与它的变更版本号：列表摘要 / MD 角标与详情页同源。
    formatOverrideStore: NoteFormatOverrideStore,
    formatOverrideRevision: Int,
    rememberListPosition: Boolean = true,
    listPositionStore: NoteListPositionStore? = null,
    // Expanded 双栏：列表占左 pane（宽度由 listPaneWidth 按窗口尺寸类给出），
    // detailPane 为右侧详情槽；单选栏下三者保持默认值，布局与旧版完全一致。
    twoPane: Boolean = false,
    paneSelectedNoteId: Long? = null,
    detailPane: (@Composable () -> Unit)? = null
) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // 搜索关键词只按查询串解析一次：列表内所有卡片共享同一份 terms，
    // 避免每敲一个字符就对每张可见卡片重复执行 split。
    val searchTerms = remember(query) { parseSearchTerms(query) }
    val activeFolderName = if (globalSearch) "全局搜索" else folders.firstOrNull { it.id == activeFolderId }?.name ?: "全部笔记"
    val noteListState = rememberLazyListState()
    val listPositionKey = remember(activeFolderId, globalSearch, showSearch) {
        if (globalSearch || showSearch) "global-search" else "folder-$activeFolderId"
    }
    // 只在「列表身份」变化（切收藏夹 / 进出搜索）时恢复一次位置。
    // 旧实现把 notes.size 也放进 key：搜索每敲一个字结果数变化、删一条或新建一条，都会
    // 重新读回上次保存的位置并 scrollToItem —— 用户正在滑动的列表会被莫名拽回去。
    LaunchedEffect(listPositionKey, rememberListPosition, listPositionStore) {
        if (!rememberListPosition || listPositionStore == null) return@LaunchedEffect
        val saved = listPositionStore.load(listPositionKey)
        withTimeoutOrNull(1200L) {
            snapshotFlow { noteListState.layoutInfo.totalItemsCount }.first { it > 0 }
        }
        val itemCount = noteListState.layoutInfo.totalItemsCount
        if (itemCount > 0) {
            noteListState.scrollToItem(
                saved.firstVisibleItemIndex.coerceAtMost(itemCount - 1),
                saved.firstVisibleItemScrollOffset
            )
        }
    }
    LaunchedEffect(listPositionKey, rememberListPosition, listPositionStore) {
        if (!rememberListPosition || listPositionStore == null) return@LaunchedEffect
        snapshotFlow { noteListState.firstVisibleItemIndex to noteListState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .debounce(300L)
            .collect { (index, offset) -> listPositionStore.save(listPositionKey, index, offset) }
    }
    DisposableEffect(listPositionKey, rememberListPosition, listPositionStore) {
        onDispose {
            if (rememberListPosition && listPositionStore != null) {
                listPositionStore.save(listPositionKey, noteListState.firstVisibleItemIndex, noteListState.firstVisibleItemScrollOffset)
            }
        }
    }
    // 当前动效档位（最低档 = 最快）：列表项位置弹簧与过渡时长均由此统一给出。
    val motion = motionSpec()
    var selectedNoteIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingBatchDeleteIds by remember { mutableStateOf<Set<Long>?>(null) }
    val selectionMode = selectedNoteIds.isNotEmpty()
    // 选中态派生值：只在列表或选中集变化时重算，避免每次重组都对全表做 O(n×m) 过滤遍历。
    val allSelectedNotesAreTopPinned = remember(notes, selectedNoteIds) {
        selectedNoteIds.isNotEmpty() && notes.filter { it.id in selectedNoteIds }.all { it.isTopPinned }
    }

    fun toggleSelection(noteId: Long) {
        selectedNoteIds = if (noteId in selectedNoteIds) selectedNoteIds - noteId else selectedNoteIds + noteId
    }

    BackHandler(enabled = selectionMode) { selectedNoteIds = emptySet() }

    // 列表身份变化（切收藏夹 / 进出搜索）时退出批量选择：抽屉仍可经边缘手势在选中态打开，
    // 切换后旧选中项已不在当前列表，保留会让顶栏计数与批量操作作用到不可见的笔记。
    LaunchedEffect(listPositionKey) {
        selectedNoteIds = emptySet()
        pendingBatchDeleteIds = null
    }
    // 列表内容变化（双栏右侧删除笔记、恢复备份等）时剔除已不存在的选中 id，
    // 保证「已选择 N 条」、全选按钮与批量操作始终对应当前可见列表。
    LaunchedEffect(notes) {
        if (selectedNoteIds.isNotEmpty()) {
            val visibleIds = notes.mapTo(HashSet()) { it.id }
            val retained = retainVisibleSelection(selectedNoteIds, visibleIds)
            if (retained != selectedNoteIds) selectedNoteIds = retained
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.fillMaxWidth(0.76f).contentWidthCap(drawerMaxWidth())) {
                Column(modifier = Modifier.fillMaxSize().padding(vertical = 20.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape, modifier = Modifier.size(42.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("安", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("我的收藏夹", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("安笺 · 离线笔记", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).clickable {
                            onCreateFolder()
                            scope.launch { drawerState.close() }
                        },
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(
                            "＋  新建收藏夹",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
                    androidx.compose.foundation.lazy.LazyColumn(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(folders.size, key = { folders[it].id }) { index ->
                            val folder = folders[index]
                            FolderDrawerItem(
                                label = folder.name,
                                selected = folder.id == activeFolderId,
                                onClick = {
                                    onFolderSelected(folder.id)
                                    scope.launch { drawerState.close() }
                                },
                                onLongClick = if (folder.id != STARRED_FOLDER_ID) {
                                    { onFolderLongPress(folder) }
                                } else null
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
                    NavigationDrawerItem(
                        label = { Text("⚙  设置", style = MaterialTheme.typography.labelLarge) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onOpenSettings()
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选择 ${selectedNoteIds.size} 条", fontWeight = FontWeight.SemiBold)
                        } else {
                            Column {
                                Text(activeFolderName, fontWeight = FontWeight.Bold)
                                Text("轻写，轻放", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    navigationIcon = {
                        TextButton(onClick = {
                            if (selectionMode) {
                                selectedNoteIds = emptySet()
                            } else {
                                scope.launch {
                                    if (drawerState.currentValue == DrawerValue.Closed) drawerState.open() else drawerState.close()
                                }
                            }
                        }) {
                            Text(if (selectionMode) "取消" else "☰", fontSize = if (selectionMode) 15.sp else 24.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    },
                    actions = {
                        if (selectionMode) {
                            // 批量操作按钮随宽度滚动：小屏上一行放不下「全选/星标/置顶/删除」时
                            // 横向滑动而非直接裁掉（与详情页顶栏一致的保护）。
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = { selectedNoteIds = notes.mapTo(linkedSetOf()) { it.id } },
                                    enabled = notes.isNotEmpty() && selectedNoteIds.size < notes.size
                                ) { Text("全选") }
                                TextButton(onClick = {
                                    val ids = selectedNoteIds
                                    selectedNoteIds = emptySet()
                                    onBatchStar(ids)
                                }) { Text("星标") }
                                TextButton(onClick = {
                                    val ids = selectedNoteIds
                                    selectedNoteIds = emptySet()
                                    onBatchTopPin(ids, !allSelectedNotesAreTopPinned)
                                }) { Text(if (allSelectedNotesAreTopPinned) "取消置顶" else "置顶") }
                                TextButton(onClick = { pendingBatchDeleteIds = selectedNoteIds }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        } else {
                            TextButton(onClick = onSearchToggle) {
                                Text(if (showSearch) "×" else "⌕", fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                )
            },
            bottomBar = {
                QuickCaptureBar(
                    expanded = createMenuExpanded,
                    onExpandedChange = onCreateMenuExpanded,
                    onStartWriting = onNewNote,
                    onImportFile = onImportFile,
                    onImportClipboard = onImportClipboard
                )
            }
        ) { padding ->
            // 列表主体（搜索框 + 列表/空态）：单栏与双栏共用同一份内容，
            // 双栏时装入左侧固定宽度 pane，单栏时外套行长封顶。
            val listBody: @Composable ColumnScope.() -> Unit = {
                if (showSearch && !selectionMode) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onSearchChange,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        label = { Text("搜索标题或正文", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true
                    )
                }
                if (notes.isEmpty()) {
                    EmptyNotes(
                        query = query,
                        onCreate = onNewNote,
                        // 无结果时给一个直接清空关键词的出口，省得再点开搜索栏手动删字。
                        onClearSearch = { onSearchChange("") }
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        androidx.compose.foundation.lazy.LazyColumn(
                            state = noteListState,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                Text(
                                    text = if (globalSearch && query.isNotBlank()) "全局匹配 ${notes.size} 条" else "共 ${notes.size} 条笔记",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 2.dp)
                                )
                            }
                            items(
                                items = notes,
                                key = { it.id },
                                contentType = { "note" }
                            ) { note ->
                                NoteCard(
                                    // 位置变化（星标/置顶/删除/排序）时快速滑动就位；
                                    // 弹簧取自当前动效档位：最低档用高刚度 + 无回弹，
                                    // 收敛与页面过渡同量级（此前 StiffnessMedium 约 300ms，偏慢）。
                                    modifier = Modifier.animateItem(
                                        placementSpec = motion.placementSpec
                                    ),
                                    note = note,
                                    // 批量选择与双栏 pane 选中都算「选中」：前者显示复选框，
                                    // 后者高亮当前阅读项，两种状态视觉可区分且互不干扰。
                                    selected = note.id in selectedNoteIds || note.id == paneSelectedNoteId,
                                    selectionMode = selectionMode,
                                    searchTerms = searchTerms,
                                    formatOverrideStore = formatOverrideStore,
                                    formatOverrideRevision = formatOverrideRevision,
                                    // 命中位置直接由卡片把已算好的结果回传：点击时不再对正文重跑一遍搜索匹配。
                                    onOpen = { contentOffset ->
                                        if (selectionMode) toggleSelection(note.id) else onOpenNote(note, contentOffset)
                                    },
                                    onLongPress = { toggleSelection(note.id) },
                                    onToggleStar = { onToggleStar(note) },
                                    onToggleTopPin = { onToggleTopPin(note) }
                                )
                            }
                            item { Spacer(Modifier.height(20.dp)) }
                        }
                        DraggableNoteListScrollbar(
                            listState = noteListState,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                        )
                    }
                }
            }
            if (twoPane && detailPane != null) {
                // Expanded 双栏：左列表、右详情，中间 1dp 分隔线（outlineVariant 降透明
                // 度避免割裂感）。列表宽度由窗口尺寸类档位决定（listPaneWidth，400dp），
                // 详情 pane 取剩余空间；详情页内部仍按 contentMaxWidth 做行长封顶，
                // 长文本不会横贯整块平板。Medium 档（600–839dp）不分栏：列表 400dp
                // 加详情会互相挤压，维持单栏封顶居中更稳妥。
                Row(modifier = Modifier.fillMaxSize().padding(padding)) {
                    Column(
                        modifier = Modifier
                            .width(listPaneWidth())
                            .fillMaxHeight()
                            .padding(horizontal = screenHorizontalPadding()),
                        content = listBody
                    )
                    HorizontalDivider(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight(),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        detailPane()
                    }
                }
            } else {
                // 单栏：宽屏（Medium/Expanded）内容封顶并居中，长文本行不横贯平板，
                // 阅读区保持 60–75 字符行长；手机竖屏与手表 widthIn 为恒等变换，布局零变化。
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .contentWidthCap(contentMaxWidth())
                            .padding(horizontal = screenHorizontalPadding()),
                        content = listBody
                    )
                }
            }
        }
    }

    pendingBatchDeleteIds?.let { ids ->
        BatchDeleteDialog(
            count = ids.size,
            onDismiss = { pendingBatchDeleteIds = null },
            onConfirm = {
                pendingBatchDeleteIds = null
                selectedNoteIds = emptySet()
                onBatchDelete(ids)
            }
        )
    }
}

@Composable
internal fun EmptyNotes(
    query: String,
    onCreate: () -> Unit,
    onClearSearch: (() -> Unit)? = null
) {
    // 空状态淡入：只走 alpha，不引入布局动画。
    // key 取 query.isBlank() 而非 query：搜索时每敲一字 query 都会变，
    // 用 query 作 key 会导致淡入反复重播（闪烁）；这里只在
    // 「无笔记」与「无匹配」两种空状态互相切换时才重播一次。
    var visible by remember(query.isBlank()) { mutableStateOf(false) }
    LaunchedEffect(query.isBlank()) { visible = true }
    val compact = rememberIsWatchWindow()
    val motion = motionSpec()
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(motion.medium, easing = motion.easing)),
        exit = fadeOut(animationSpec = tween(motion.micro, easing = motion.easing))
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (compact) 20.dp else 28.dp,
                        vertical = if (compact) 16.dp else 24.dp
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
                ) {
                    // 与抽屉头像同款的「笺」印记：空态不再是一块纯文字卡片，和整页的紫灰主色呼应。
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        shape = CircleShape,
                        modifier = Modifier.size(if (compact) 40.dp else 48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                if (query.isBlank()) "笺" else "⌕",
                                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Text(
                        if (query.isBlank()) "从一条笔记开始" else "没有匹配的笔记",
                        style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (query.isBlank()) "点击底部输入栏，随手记录此刻想法。" else "尝试换个关键词，或清除搜索条件。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (query.isBlank()) {
                        TextButton(onClick = onCreate) { Text("写下第一条") }
                    } else if (onClearSearch != null) {
                        TextButton(onClick = onClearSearch) { Text("清除搜索") }
                    }
                }
            }
        }
    }
}

/**
 * 双栏模式右侧详情 pane 的空状态：尚未选中任何笔记时的占位。
 *
 * 与 EmptyNotes 的区别：列表空态引导「写第一条」，此处列表已有内容，
 * 引导「从左侧选一条开始读」，同时保留新建入口（空列表时也能直接写）。

 */
@Composable
internal fun DetailPaneEmptyState(onCreate: () -> Unit) {
    val compact = rememberIsWatchWindow()
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (compact) 20.dp else 28.dp,
                    vertical = if (compact) 16.dp else 24.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
            ) {
                // 与列表空态同款的「笺」圆形印记：两处空状态视觉语言一致，右侧 pane 不再只有文字。
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    shape = CircleShape,
                    modifier = Modifier.size(if (compact) 40.dp else 48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "笺",
                            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    "选择左侧笔记开始阅读",
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "也可以直接新建一条，写入的内容会自动保存。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onCreate) { Text("写新的") }
            }
        }
    }
}


@Composable
internal fun DraggableNoteListScrollbar(
    listState: LazyListState,
    thumbColor: Color,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }
    val scrolling by remember(listState) {
        derivedStateOf { listState.isScrollInProgress }
    }
    var dragging by remember { mutableStateOf(false) }
    var dragPixelsToScroll by remember { mutableStateOf(0f) }
    val thumbWidthPx = with(density) { 4.dp.toPx() }
    val thumbHeightPx = with(density) { 42.dp.toPx() }
    val itemSpacingPx = with(density) { 5.dp.toPx() }
    val thumbAlpha = if (canScroll && (scrolling || dragging)) 0.58f else 0f

    Canvas(
        modifier = modifier
            .width(12.dp)
            .graphicsLayer { alpha = thumbAlpha }
            .pointerInput(listState) {
                detectDragGestures(
                    onDragStart = onDragStart@{
                        val layoutInfo = listState.layoutInfo
                        val visibleItems = layoutInfo.visibleItemsInfo
                        val totalItems = layoutInfo.totalItemsCount
                        if (visibleItems.isEmpty() || visibleItems.size >= totalItems) {
                            dragging = false
                            dragPixelsToScroll = 0f
                            return@onDragStart
                        }
                        dragging = true
                        val viewportHeight = size.height.toFloat()
                        if (viewportHeight > 0f) {
                            val itemExtent = visibleItems.sumOf { it.size }.toFloat() / visibleItems.size + itemSpacingPx
                            val estimatedContentHeight = itemExtent * totalItems
                            val trackHeight = (viewportHeight - thumbHeightPx).coerceAtLeast(1f)
                            val scrollRange = (estimatedContentHeight - viewportHeight).coerceAtLeast(1f)
                            dragPixelsToScroll = scrollRange / trackHeight
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (dragPixelsToScroll > 0f) {
                            change.consume()
                            listState.dispatchRawDelta(dragAmount.y * dragPixelsToScroll)
                        }
                    },
                    onDragEnd = {
                        dragging = false
                        dragPixelsToScroll = 0f
                    },
                    onDragCancel = {
                        dragging = false
                        dragPixelsToScroll = 0f
                    }
                )
            }
    ) {
        val layoutInfo = listState.layoutInfo
        val visibleItems = layoutInfo.visibleItemsInfo
        val totalItems = layoutInfo.totalItemsCount
        if (visibleItems.isEmpty() || visibleItems.size >= totalItems) return@Canvas

        val viewportHeight = size.height
        val itemExtent = visibleItems.sumOf { it.size }.toFloat() / visibleItems.size + itemSpacingPx
        val estimatedContentHeight = itemExtent * totalItems
        val scrollRange = (estimatedContentHeight - viewportHeight).coerceAtLeast(1f)
        val currentOffset = listState.firstVisibleItemIndex * itemExtent + listState.firstVisibleItemScrollOffset
        val estimatedFraction = (currentOffset / scrollRange).coerceIn(0f, 1f)
        val scrollFraction = when {
            !listState.canScrollBackward -> 0f
            !listState.canScrollForward -> 1f
            else -> estimatedFraction
        }
        drawScrollbarThumb(
            color = thumbColor,
            thumbWidth = thumbWidthPx,
            geometry = scrollbarThumbGeometry(viewportHeight, thumbHeightPx, scrollFraction)
        )
    }
}


/** 只保留仍在当前列表中的选中 id；列表缩小后避免「已选择 N 条」与批量操作指向已不存在的笔记。 */
internal fun retainVisibleSelection(selectedNoteIds: Set<Long>, visibleNoteIds: Set<Long>): Set<Long> =
    if (selectedNoteIds.isEmpty()) {
        selectedNoteIds
    } else {
        selectedNoteIds.filterTo(LinkedHashSet()) { it in visibleNoteIds }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NoteCard(
    note: NoteEntity,
    selected: Boolean,
    selectionMode: Boolean,
    searchTerms: List<String>,
    formatOverrideStore: NoteFormatOverrideStore,
    formatOverrideRevision: Int,
    onOpen: (Int?) -> Unit,
    onLongPress: () -> Unit,
    onToggleStar: () -> Unit,
    onToggleTopPin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val compact = rememberIsWatchWindow()
    val searchMatch = remember(note.id, note.updatedAt, searchTerms) { note.findSearchMatch(searchTerms) }
    // 手动显示格式：与详情页打开时读的是同一份偏好；版本号变化时重读，切换后列表立即跟随。
    val formatOverride = remember(note.id, note.updatedAt, formatOverrideRevision) {
        formatOverrideStore.load(note.id)
    }
    val summary = remember(note.id, note.updatedAt, searchMatch, formatOverride) {
        searchMatch?.snippet?.takeIf { it.isNotBlank() } ?: NoteListPreviewCache.get(note, formatOverride)
    }
    // 卡片左下的「MD」角标：与摘要共用同一次格式识别结果，且服从手动「纯文本 / Markdown」选择。
    val usesMarkdown = remember(note.id, note.updatedAt, formatOverride) {
        NoteListPreviewCache.usesMarkdown(note, formatOverride)
    }
    val formattedDate = remember(note.updatedAt) { formatDate(note.updatedAt) }
    // 选中态（批量选择 / 双栏当前阅读项）用颜色过渡而不是瞬切：只动颜色，不触发重新测量。
    val motion = motionSpec()
    val cardShape = remember { RoundedCornerShape(12.dp) }
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
        else MaterialTheme.colorScheme.surface,
        animationSpec = tween(motion.fast, easing = motion.easing),
        label = "note-card-container"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.58f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.12f),
        animationSpec = tween(motion.fast, easing = motion.easing),
        label = "note-card-border"
    )
    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = { onOpen(searchMatch?.contentOffset) }, onLongClick = onLongPress),
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            // 小屏收紧卡片内边距与最小高度：手表一屏要放下更多条目。
            modifier = Modifier
                .padding(
                    horizontal = if (compact) 12.dp else 16.dp,
                    vertical = if (compact) 10.dp else 14.dp
                )
                .heightIn(min = if (compact) 84.dp else 104.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp)
        ) {
            Text(
                note.title.ifBlank { "未命名笔记" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (summary.isNotBlank()) {
                Text(
                    if (searchMatch?.contentOffset != null) "命中：$summary" else summary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.84f)
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formattedDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.weight(1f)
                )
                if (usesMarkdown) {
                    Text("MD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.66f), modifier = Modifier.padding(end = 10.dp))
                }
                if (selectionMode) {
                    Text(
                        if (selected) "✓" else "○",
                        fontSize = 22.sp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(6.dp)
                    )
                } else {
                    // 两个行内按钮都撑到 40dp 的可点区域：原来只有字形大小（约 30dp 高、
                    // 20dp 宽），手指稍偏就点空或误触卡片。可见字形与底色保持不变。
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (note.isTopPinned) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                else Color.Transparent
                            )
                            .clickable(onClick = onToggleTopPin)
                            .padding(horizontal = if (note.isTopPinned) 10.dp else 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (note.isTopPinned) "↑ 置顶" else "↑",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (note.isTopPinned) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (note.isTopPinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onToggleStar),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (note.isPinned) "★" else "☆",
                            fontSize = 22.sp,
                            color = if (note.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
        }
    }
}


@Composable
internal fun BatchDeleteDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) = ConfirmationDialog(
    title = "删除 $count 条笔记？",
    message = "批量删除后无法恢复。",
    confirmLabel = "删除",
    destructive = true,
    onDismiss = onDismiss,
    onConfirm = onConfirm
)

internal val NoteColors = listOf(0xFFF5F0E8, 0xFFF5ECEB, 0xFFEDF3F5, 0xFFEEF5F0, 0xFFF5F1E3)

internal fun formatDate(time: Long): String = requireNotNull(NoteDateFormatter.get()).format(Date(time))
