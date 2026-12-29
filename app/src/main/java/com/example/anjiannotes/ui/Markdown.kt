@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.anjiannotes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.anjiannotes.R
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay

/**
 * 轻量 Markdown 文档模型。解析层只负责将原始文本分为文章块；Compose 层只负责排版与交互，
 * 避免“一行对应一个 UI 组件”造成的间距混乱和普通重组中的重复解析。
 */
internal data class MarkdownDocument(internal val blocks: List<MarkdownBlock>)

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: SourceText) : MarkdownBlock
    data class Paragraph(val text: SourceText) : MarkdownBlock
    data class Quote(val lines: List<SourceText>) : MarkdownBlock
    data class ListBlock(val items: List<MarkdownListItem>) : MarkdownBlock
    data class Code(val language: String, val content: SourceText, val startOffset: Int) : MarkdownBlock
    data class Table(
        val header: List<SourceText>,
        val rows: List<List<SourceText>>,
        val alignments: List<TableAlignment>,
        val startOffset: Int
    ) : MarkdownBlock
    data object Divider : MarkdownBlock
}

internal data class MarkdownListItem(
    val marker: String,
    val depth: Int,
    val text: SourceText
)

internal enum class TableAlignment { START, CENTER, END }

/** 渲染文本与原始 Markdown 字符位置的映射，用于预览双击回到正确光标位置。 */
internal data class SourceText(
    val text: String,
    private val sourceOffsets: IntArray
) {
    init {
        require(text.length == sourceOffsets.size)
    }

    fun sourceOffsetAt(displayOffset: Int): Int {
        if (sourceOffsets.isEmpty()) return 0
        return sourceOffsets[displayOffset.coerceIn(0, sourceOffsets.lastIndex)]
    }

    fun containsSourceOffset(sourceOffset: Int): Boolean =
        sourceOffsets.isNotEmpty() && sourceOffset in sourceOffsets.first()..sourceOffsets.last()
}

private fun MarkdownBlock.containsSourceOffset(sourceOffset: Int): Boolean = when (this) {
    is MarkdownBlock.Heading -> text.containsSourceOffset(sourceOffset)
    is MarkdownBlock.Paragraph -> text.containsSourceOffset(sourceOffset)
    is MarkdownBlock.Quote -> lines.any { it.containsSourceOffset(sourceOffset) }
    is MarkdownBlock.ListBlock -> items.any { it.text.containsSourceOffset(sourceOffset) }
    is MarkdownBlock.Code -> content.containsSourceOffset(sourceOffset)
    is MarkdownBlock.Table -> header.any { it.containsSourceOffset(sourceOffset) } ||
        rows.any { row -> row.any { it.containsSourceOffset(sourceOffset) } }
    MarkdownBlock.Divider -> false
}


private data class SourceLine(
    val text: String,
    val startOffset: Int,
    val contentEndOffset: Int
) {
    fun asSourceText(startIndex: Int = 0): SourceText {
        val safeStart = startIndex.coerceIn(0, text.length)
        val value = text.substring(safeStart)
        return SourceText(value, IntArray(value.length) { startOffset + safeStart + it })
    }
}

private data class InlineContent(
    val text: AnnotatedString,
    val sourceOffsets: IntArray,
    val links: List<InlineLink>,
    /** 行内代码 span 在展示文本中的位置区间，用于绘制圆角代码片背景。 */
    val codeRanges: List<IntRange> = emptyList()
) {
    fun sourceOffsetAt(displayOffset: Int): Int {
        if (sourceOffsets.isEmpty()) return 0
        return sourceOffsets[displayOffset.coerceIn(0, sourceOffsets.lastIndex)]
    }

    fun linkAt(displayOffset: Int): String? = links.firstOrNull {
        displayOffset in it.start until it.endExclusive
    }?.url
}

private data class InlineLink(val start: Int, val endExclusive: Int, val url: String)

private val MarkdownHeadingPattern = Regex("^(#{1,6})\\s+(.*)$")
private val MarkdownListPattern = Regex("^(\\s*)([-+*]|\\d+\\.)\\s+(.*)$")
private val MarkdownDividerPattern = Regex("^\\s{0,3}(?:---+|\\*\\*\\*+|___+)\\s*$")
private val MarkdownLinkPattern = Regex("\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)", RegexOption.IGNORE_CASE)
private val UrlPattern = Regex("https?://[^\\s)]+", RegexOption.IGNORE_CASE)
private val MarkdownTableSeparatorPattern = Regex("^:?-{3,}:?$")
private val MarkdownTablePreviewSeparatorCellPattern = Regex("^:?-+:?$")
/** markdownToPlainText 专用的粗体剥离（语义与列表预览的 \1 反向引用版本不同，独立常量避免行为漂移）。 */
private val PlainTextStrongPattern = Regex("(?:\\*\\*|__)(.*?)(?:\\*\\*|__)")
private val ListPreviewSourceLimit = 640
private val ListPreviewOutputLimit = 360
private val ListPreviewLinePrefixPattern = Regex("^\\s{0,3}(?:#{1,6}|>|[-+*]|\\d+\\.)\\s+")
private val ListPreviewStrongPattern = Regex("(?:\\*\\*|__)(.*?)\\1")
private val ListPreviewStrikePattern = Regex("~~(.*?)~~")
private val ListPreviewCodePattern = Regex("`(.*?)`")
private val ListPreviewEmphasisPattern = Regex("(?:\\*|_)(.*?)\\1")
private val ListPreviewWhitespacePattern = Regex("\\s+")
private val PreviewLinkBlueLight = Color(0xFF765F82)
private val PreviewLinkBlueDark = Color(0xFFC7B1CF)

/** 预览页面「舒展阅读」式排版的尺寸常量。
 *
 * 设计目标：像现代阅读器一样，靠字号、字重与留白建立层级，让界面退到背景里——
 * - 正文 17sp / 行高 30sp，贴近手机文档阅读器的舒展节奏；
 * - 标题 H1/H2 用 Bold 与充足上间距，章节在滚动中自然“浮起”；
 * - 段间 14dp，与标题上间距一起形成清晰的呼吸感；
 * - 引用 / 代码块 / 表格使用克制的浅灰容器，行内代码为圆角代码片，
 *   与正文形成明确的材质区分。
 */
private val BlockSpacing = 14.dp
private val BodyFontSize = 17.sp
private val BodyLineHeight = 30.sp
private val CardCorner = 8.dp
private val ChipCorner = 4.dp
private val ChipPaddingHorizontal = 3.dp
private val ChipPaddingVertical = 1.dp

/** 正文 / 列表 / 引用统一使用此样式，保证阅读节奏一致。 */
val LocalMarkdownFontFamily = staticCompositionLocalOf { com.example.anjiannotes.ui.theme.NotoSansSC }

@Composable
private fun bodyStyle(): androidx.compose.ui.text.TextStyle {
    val fontFamily = LocalMarkdownFontFamily.current
    // 样式只随字体族变化；remember 后同一字体族下所有调用点共享同一实例，
    // 避免表格逐格、列表逐项等高频路径在每次重组时重复构造 TextStyle。
    return remember(fontFamily) {
        androidx.compose.ui.text.TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = BodyFontSize,
            lineHeight = BodyLineHeight
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarkdownPreview(
    markdown: String,
    modifier: Modifier = Modifier,
    enableTextSelection: Boolean = true,
    searchQuery: String = "",
    searchActiveOrdinal: Int = -1,
    onSearchMatchCountChange: (Int) -> Unit = {},
    onLinkLongPress: (String) -> Unit = {},
    onLinkClick: (String) -> Unit = {},
    onDoubleClickAt: (Int) -> Unit = {},
    initialSourceOffset: Int? = null,
    onLongPress: () -> Unit = {},
    onClick: () -> Unit = {}
) {
    val document = remember(markdown) { MarkdownParser.parse(markdown) }
    // 正文搜索：命中区间基于「渲染后的展示文本」。展示文本只随文档变化、与搜索词无关，
    // 因此按文档缓存；搜索词每次变化只做 indexOf 匹配，不再对全文档重复做行内解析。
    // 展示文本用 lazy 包裹：未进入搜索时（空 query）完全不触发展内解析，
    // 避免每次打开详情页首帧都为用不到的搜索索引全量计算（长文首帧卡顿）。
    val blockDisplayTexts = remember(document) {
        lazy {
            document.blocks.map { block ->
                blockSearchSegments(block).map { segment -> blockSearchDisplayText(block, segment) }
            }
        }
    }
    // 空 query 时直接返回空索引，不读取 blockDisplayTexts（lazy 不被强制求值）。
    // 命中区间只依赖（展示文本，查询词），与当前命中序号无关：拆成两级记忆——
    // 区间仅在输入变化时重算；点「上一个/下一个」只做 O(命中数) 的定位，
    // 不再对全文档重新执行字符串匹配（长文档搜索导航的卡顿来源）。
    val searchRanges = remember(blockDisplayTexts, searchQuery) {
        if (searchQuery.isBlank()) null else computeSearchRanges(blockDisplayTexts.value, searchQuery)
    }
    val searchIndex = remember(searchRanges, searchActiveOrdinal) {
        searchRanges?.let { buildSearchIndex(it, searchActiveOrdinal) }
            ?: MarkdownSearchIndex(emptyList(), 0)
    }
    val searchScrollRequester = remember { BringIntoViewRequester() }
    LaunchedEffect(searchIndex.totalMatches) {
        onSearchMatchCountChange(searchIndex.totalMatches)
    }
    val initialBlockIndex = remember(document, initialSourceOffset) {
        initialSourceOffset?.let { offset -> document.blocks.indexOfFirst { it.containsSourceOffset(offset) } }
            ?.takeIf { it >= 0 }
    }
    if (document.blocks.isEmpty()) {
        Text(
            text = "开始输入 Markdown…",
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(vertical = 8.dp)
        )
        return
    }

    val content: @Composable () -> Unit = {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(BlockSpacing)) {
            document.blocks.forEachIndexed { index, block ->
                key(index, block) {
                    val blockRequester = remember { BringIntoViewRequester() }
                    if (index == initialBlockIndex) {
                        LaunchedEffect(blockRequester, initialBlockIndex) {
                            withFrameNanos { }
                            blockRequester.bringIntoView()
                        }
                    }
                    Box(modifier = Modifier.bringIntoViewRequester(blockRequester)) {
                        MarkdownBlockRenderer(
                            block = block,
                            enableTextSelection = enableTextSelection,
                            search = searchIndex.blockSegments.getOrNull(index)?.let {
                                BlockSearch(it, searchScrollRequester)
                            },
                            onLinkLongPress = onLinkLongPress,
                            onLinkClick = onLinkClick,
                            onDoubleClickAt = onDoubleClickAt,
                            onLongPress = onLongPress,
                            onClick = onClick
                        )
                    }
                }
            }
        }
    }
    if (enableTextSelection) SelectionContainer(content = content) else content()
}

@Composable
private fun MarkdownBlockRenderer(
    block: MarkdownBlock,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    when (block) {
        is MarkdownBlock.Heading -> MarkdownHeading(
            heading = block,
            enableTextSelection = enableTextSelection,
            search = search,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        is MarkdownBlock.Paragraph -> MarkdownInteractiveText(
            source = block.text,
            style = bodyStyle(),
            enableTextSelection = enableTextSelection,
            search = search?.segmentAt(0),
            searchScrollRequester = search?.scrollRequester,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        is MarkdownBlock.Quote -> MarkdownQuote(
            quote = block,
            enableTextSelection = enableTextSelection,
            search = search,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        is MarkdownBlock.ListBlock -> MarkdownList(
            list = block,
            enableTextSelection = enableTextSelection,
            search = search,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        is MarkdownBlock.Code -> MarkdownCodeBlock(
            block = block,
            enableTextSelection = enableTextSelection,
            search = search,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        is MarkdownBlock.Table -> MarkdownTable(
            table = block,
            enableTextSelection = enableTextSelection,
            search = search,
            onLinkLongPress = onLinkLongPress,
            onLinkClick = onLinkClick,
            onDoubleClickAt = onDoubleClickAt,
            onLongPress = onLongPress,
            onClick = onClick
        )
        MarkdownBlock.Divider -> HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    }
}

/**
 * 完整标题层级。
 *
 * 视觉降级链路（sp / weight / top padding）：
 *  H1 24   / Bold     / 20dp  ← 文档主标题，接近页面标题体量
 *  H2 21   / Bold     / 18dp  ← 章节级，Bold + 上间距与正文拉开
 *  H3 18   / SemiBold / 14dp  ← 小节标题
 *  H4 16.5 / SemiBold / 12dp  ← 子小节，比正文略大
 *  H5 15.5 / SemiBold / 10dp  ← 极弱强调
 *  H6 14.5 / Medium   /  8dp  ← 接近 label
 *
 * 设计要点：只有 H1/H2 用 Bold 建立章节感，H3 以下用 SemiBold/Medium 收敛；
 * 上 padding 随层级递减，连续阅读中标题自然“浮起”而不会突兀占空间。
 */
@Composable
private fun MarkdownHeading(
    heading: MarkdownBlock.Heading,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    val (fontSize, lineHeight, weight, topPadding) = when (heading.level) {
        1 -> Quad(28.sp, 37.sp, FontWeight.Bold, 20.dp)
        2 -> Quad(23.sp, 32.sp, FontWeight.Bold, 18.dp)
        3 -> Quad(19.sp, 29.sp, FontWeight.SemiBold, 15.dp)
        4 -> Quad(17.5.sp, 27.sp, FontWeight.SemiBold, 12.dp)
        5 -> Quad(16.5.sp, 25.sp, FontWeight.SemiBold, 10.dp)
        else -> Quad(15.5.sp, 24.sp, FontWeight.Medium, 8.dp)
    }
    // 标题样式只随级别变化（字号/行高/字重由 level 唯一决定）：remember 后
    // 样式未变时下游 Text 具备跳过重组的条件，也避免每次重组新建 TextStyle。
    val baseStyle = bodyStyle()
    val style = remember(baseStyle, heading.level) {
        baseStyle.copy(
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = weight
        )
    }
    MarkdownInteractiveText(
        source = heading.text,
        style = style,
        modifier = Modifier.fillMaxWidth().padding(top = topPadding, bottom = 3.dp),
        enableTextSelection = enableTextSelection,
        search = search?.segmentAt(0),
        searchScrollRequester = search?.scrollRequester,
        onLinkLongPress = onLinkLongPress,
        onLinkClick = onLinkClick,
        onDoubleClickAt = onDoubleClickAt,
        onLongPress = onLongPress,
        onClick = onClick
    )
}

private data class Quad(val fontSize: androidx.compose.ui.unit.TextUnit, val lineHeight: androidx.compose.ui.unit.TextUnit, val weight: FontWeight, val topPadding: androidx.compose.ui.unit.Dp)

@Composable
private fun MarkdownQuote(
    quote: MarkdownBlock.Quote,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    // 引用：浅灰圆角卡片。给「版本信息 / 补充说明」一类内容一个安静的底色容器，
    // 让引用在长文中更醒目、更好扫读。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.62f),
                shape = RoundedCornerShape(CardCorner)
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        quote.lines.forEachIndexed { lineIndex, line ->
            MarkdownInteractiveText(
                source = line,
                style = bodyStyle(),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                enableTextSelection = enableTextSelection,
                search = search?.segmentAt(lineIndex),
                searchScrollRequester = search?.scrollRequester,
                onLinkLongPress = onLinkLongPress,
                onLinkClick = onLinkClick,
                onDoubleClickAt = onDoubleClickAt,
                onLongPress = onLongPress,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun MarkdownList(
    list: MarkdownBlock.ListBlock,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        list.items.forEachIndexed { itemIndex, item ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = (item.depth.coerceAtMost(5) * 20).dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = item.marker,
                    style = bodyStyle(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(if (item.marker.lastOrNull() == '.') 30.dp else 20.dp)
                )
                MarkdownInteractiveText(
                    source = item.text,
                    style = bodyStyle(),
                    modifier = Modifier.weight(1f),
                    enableTextSelection = enableTextSelection,
                    search = search?.segmentAt(itemIndex),
                    searchScrollRequester = search?.scrollRequester,
                    onLinkLongPress = onLinkLongPress,
                    onLinkClick = onLinkClick,
                    onDoubleClickAt = onDoubleClickAt,
                    onLongPress = onLongPress,
                    onClick = onClick
                )
            }
        }
    }
}

@Composable
private fun MarkdownCodeBlock(
    block: MarkdownBlock.Code,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    // 代码块：浅灰圆角卡片 + 语言标签；横向滚动查看长行。
    val clipboard = LocalClipboardManager.current
    // 代码样式只随基础正文样式变化：remember 避免每次重组新建 TextStyle。
    val baseStyle = bodyStyle()
    val codeStyle = remember(baseStyle) { baseStyle.copy(fontSize = 15.sp, lineHeight = 25.sp) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(CardCorner)
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (block.language.isNotBlank()) {
                    Text(
                        text = block.language.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                // 代码块复制按钮与表格复制按钮共用矢量图标与对勾反馈（详见表格处注释）：
                // Unicode ⧉(U+29C9) 在设备字体中缺字形会渲染为方框，矢量路径一致可靠。
                var codeCopyFeedback by remember { mutableStateOf(false) }
                LaunchedEffect(codeCopyFeedback) {
                    if (codeCopyFeedback) {
                        delay(1_200)
                        codeCopyFeedback = false
                    }
                }
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(block.content.text))
                        codeCopyFeedback = true
                    },
                    modifier = Modifier.width(30.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (codeCopyFeedback) R.drawable.ic_copy_done else R.drawable.ic_copy
                        ),
                        contentDescription = if (codeCopyFeedback) "已复制代码块" else "复制代码块",
                        modifier = Modifier.size(16.dp),
                        tint = if (codeCopyFeedback) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            MarkdownInteractiveText(
                source = block.content,
                style = codeStyle,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                parseFormatting = false,
                enableTextSelection = enableTextSelection,
                search = search?.segmentAt(0),
                searchScrollRequester = search?.scrollRequester,
                onLinkLongPress = onLinkLongPress,
                onLinkClick = onLinkClick,
                onDoubleClickAt = onDoubleClickAt,
                onLongPress = onLongPress,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun MarkdownTable(
    table: MarkdownBlock.Table,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    val columnCount = table.header.size.coerceAtLeast(1)
    val rows = remember(table.rows, columnCount) {
        table.rows.map { row -> List(columnCount) { columnIndex -> row.getOrElse(columnIndex) { SourceText("", IntArray(0)) } } }
    }
    val header = remember(table.header, columnCount) {
        List(columnCount) { columnIndex -> table.header.getOrElse(columnIndex) { SourceText("", IntArray(0)) } }
    }
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    // 单元格样式在表格级只构造一次、逐格复用：此前每格都调用 bodyStyle().copy(...)，
    // N 格 × 每次重组就是 N 次 TextStyle 分配。命名与 bodyStyle() 函数区分，避免遮蔽。
    val tableCellStyle = bodyStyle().copy(fontSize = 16.sp, lineHeight = 27.sp)
    val tableHeaderStyle = tableCellStyle.copy(fontWeight = FontWeight.SemiBold)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val columnWidths = remember(header, rows, tableCellStyle, tableHeaderStyle, density) {
        List(columnCount) { columnIndex ->
            val headerWidth = textMeasurer.measure(
                text = header[columnIndex].text,
                style = tableHeaderStyle,
                maxLines = 1,
                softWrap = false,
                constraints = Constraints()
            ).size.width
            val bodyWidth = rows.maxOfOrNull { row ->
                textMeasurer.measure(
                    text = row[columnIndex].text,
                    style = tableCellStyle,
                    maxLines = 1,
                    softWrap = false,
                    constraints = Constraints()
                ).size.width
            } ?: 0
            with(density) { (maxOf(headerWidth, bodyWidth).toDp() + 28.dp).coerceIn(88.dp, 320.dp) }
        }
    }
    val clipboard = LocalClipboardManager.current
    val tableCopyText = remember(header, rows) {
        buildString {
            appendLine(header.joinToString("\t") { it.text })
            rows.forEach { row -> appendLine(row.joinToString("\t") { it.text }) }
        }.trimEnd()
    }
    // 长按菜单与右上角按钮共用的写入入口：格/行/整表一律走剪贴板。
    val copyToClipboard: (String) -> Unit = { text -> clipboard.setText(AnnotatedString(text)) }
    // 表格：右上角提供小型复制按钮；内容保持横向滚动，复制结果为便于二次编辑的 TSV。
    // 图标用矢量 drawable 而非 Unicode 字符：⧉(U+29C9) 一类符号在多数设备字体中
    // 没有字形，会渲染成方框乱码；矢量路径在任何设备上一致，且可跟随主题着色。
    // 点击后 1.2s 内切换为对勾并着主色，与详情页「✓ 已保存」同一反馈节奏。
    var copyFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(copyFeedback) {
        if (copyFeedback) {
            delay(1_200)
            copyFeedback = false
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        clipboard.setText(AnnotatedString(tableCopyText))
                        copyFeedback = true
                    }
                    .padding(horizontal = 5.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (copyFeedback) R.drawable.ic_copy_done else R.drawable.ic_copy
                    ),
                    contentDescription = if (copyFeedback) "已复制表格" else "复制表格",
                    modifier = Modifier.size(16.dp),
                    tint = if (copyFeedback) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    }
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(
                modifier = Modifier
                    .wrapContentWidth(unbounded = true)
                    .clip(RoundedCornerShape(CardCorner))
            ) {
                // 表格内容禁用系统文本选择。单元格是固定宽度的短文本，而 Compose 的
                // 长按选择用 BreakIterator 分词：单格中文（如「研发部」）整体被视为
                // 一个词，长按即整格选中——没有可拖动微调的手柄，用户感知就是「直接
                // 全选了一整行」（v2.16.4 用户反馈）；跨格选择还会与表格横向滚动手势
                // 竞争，且系统「复制」对跨格选择输出无分隔拼接文本、丢失表格结构。
                // 系统选择在此场景是净负体验，改由应用自己的长按菜单承接复制需求
                // （MarkdownTableRow：复制该格/该行/整表，TSV 保结构），整表快捷复制
                // 仍由上方常驻按钮承担。DisableSelection 为 1.0.0 起的稳定 API，
                // 仅作用于表格子树，正文其余部分的选择体验不受影响。
                DisableSelection {
                    MarkdownTableRow(
                        cells = header,
                        columnWidths = columnWidths,
                        alignments = table.alignments,
                        header = true,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        cellStyle = tableCellStyle,
                        enableTextSelection = enableTextSelection,
                        search = search,
                        segmentOffset = 0,
                        tableCopyText = tableCopyText,
                        onCopyText = copyToClipboard,
                        onLinkLongPress = onLinkLongPress,
                        onLinkClick = onLinkClick,
                        onDoubleClickAt = onDoubleClickAt,
                        onLongPress = onLongPress,
                        onClick = onClick
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f))
                    rows.forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        }
                        MarkdownTableRow(
                            cells = row,
                            columnWidths = columnWidths,
                            alignments = table.alignments,
                            header = false,
                            containerColor = Color.Unspecified,
                            cellStyle = tableCellStyle,
                            enableTextSelection = enableTextSelection,
                            search = search,
                            segmentOffset = columnCount + rowIndex * columnCount,
                            tableCopyText = tableCopyText,
                            onCopyText = copyToClipboard,
                            onLinkLongPress = onLinkLongPress,
                            onLinkClick = onLinkClick,
                            onDoubleClickAt = onDoubleClickAt,
                            onLongPress = onLongPress,
                            onClick = onClick
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableRow(
    cells: List<SourceText>,
    columnWidths: List<androidx.compose.ui.unit.Dp>,
    alignments: List<TableAlignment>,
    header: Boolean,
    containerColor: Color,
    cellStyle: androidx.compose.ui.text.TextStyle,
    enableTextSelection: Boolean,
    search: BlockSearch?,
    segmentOffset: Int,
    tableCopyText: String,
    onCopyText: (String) -> Unit,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    // 行内不变量提到行级：同行的字重、颜色、行 TSV 逐格相同，原先每格各算一遍。
    val cellWeight = if (header) FontWeight.SemiBold else FontWeight.Normal
    val cellColor = if (header) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    }
    val rowCopyText = remember(cells) { cells.joinToString("\t") { it.text } }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = if (containerColor == Color.Unspecified) {
            Modifier
        } else {
            Modifier.background(containerColor)
        }
    ) {
        cells.forEachIndexed { index, cell ->
            // 每格长按弹出复制上下文菜单。系统选择已在表格级 DisableSelection 禁用，
            // 长按改由这里接管：detectTapGestures 的 onLongPress 在 Main pass 消费，
            // 与单元格 Text 自身的 nonConsumingTapGestures（Initial pass，短按/双击）
            // 互不干扰——长按触发后短按与双击仍按原路径工作。
            var menuVisible by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .width(columnWidths[index])
                    .pointerInput(cell) {
                        detectTapGestures(onLongPress = { menuVisible = true })
                    }
            ) {
                MarkdownInteractiveText(
                    source = cell,
                    style = cellStyle,
                    fontWeight = cellWeight,
                    color = cellColor,
                    textAlign = when (alignments.getOrElse(index) { TableAlignment.START }) {
                        TableAlignment.START -> TextAlign.Start
                        TableAlignment.CENTER -> TextAlign.Center
                        TableAlignment.END -> TextAlign.End
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    enableTextSelection = enableTextSelection,
                    search = search?.segmentAt(segmentOffset + index),
                    searchScrollRequester = search?.scrollRequester,
                    onLinkLongPress = onLinkLongPress,
                    onLinkClick = onLinkClick,
                    onDoubleClickAt = onDoubleClickAt,
                    onLongPress = onLongPress,
                    onClick = onClick
                )
                // 菜单锚定被长按的格子（Popup 走独立窗口层，锚点坐标在表格横向滚动后
                // 依然正确）。三级复制与右上角按钮同一 TSV 约定：格 = 纯文本，
                // 行/整表 = 制表符分隔，便于粘贴回表格类应用。
                // 仅在展开时组合菜单：未长按的格子不常驻菜单节点与状态机。
                if (menuVisible) {
                    DropdownMenu(
                        expanded = true,
                        onDismissRequest = { menuVisible = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("复制该格") },
                            onClick = {
                                onCopyText(cell.text)
                                menuVisible = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("复制该行") },
                            onClick = {
                                onCopyText(rowCopyText)
                                menuVisible = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("复制整表") },
                            onClick = {
                                onCopyText(tableCopyText)
                                menuVisible = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarkdownInteractiveText(
    source: SourceText,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
    textAlign: TextAlign? = null,
    parseFormatting: Boolean = true,
    enableTextSelection: Boolean,
    search: SegmentSearch? = null,
    searchScrollRequester: BringIntoViewRequester? = null,
    onLinkLongPress: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onDoubleClickAt: (Int) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val inline = remember(source, linkColor, parseFormatting) {
        if (parseFormatting) parseMarkdownInline(source, linkColor) else rawInlineContent(source)
    }
    val textLayout = remember(source, inline.text) { AtomicReference<TextLayoutResult?>(null) }
    // 正文搜索高亮：在展示文本上叠加命中背景色；当前命中使用更醒目的强调色。
    val highlightColors = searchHighlightColors()
    val activeRange = search?.activeRange
    val annotatedText = if (search == null || search.ranges.isEmpty()) {
        inline.text
    } else {
        remember(inline.text, search, highlightColors) {
            buildAnnotatedString {
                append(inline.text)
                search.ranges.forEach { range ->
                    addStyle(
                        SpanStyle(
                            background = if (range == search.activeRange) {
                                highlightColors.second
                            } else {
                                highlightColors.first
                            }
                        ),
                        range.first,
                        range.last + 1
                    )
                }
            }
        }
    }
    if (activeRange != null && searchScrollRequester != null) {
        LaunchedEffect(activeRange, inline.text) {
            // 等待文本布局完成（最多几帧），再把当前命中的行精确滚入可视区域。
            repeat(8) {
                withFrameNanos { }
                val layout = textLayout.get() ?: return@repeat
                val textLength = layout.layoutInput.text.length
                if (textLength == 0) return@LaunchedEffect
                val start = activeRange.first.coerceIn(0, textLength - 1)
                val end = activeRange.last.coerceIn(start, textLength - 1)
                val startBox = layout.getBoundingBox(start)
                val endBox = layout.getBoundingBox(end)
                val rect = Rect(
                    left = minOf(startBox.left, endBox.left),
                    top = layout.getLineTop(layout.getLineForOffset(start)),
                    right = maxOf(startBox.right, endBox.right),
                    bottom = layout.getLineBottom(layout.getLineForOffset(end))
                )
                searchScrollRequester.bringIntoView(rect)
                return@LaunchedEffect
            }
        }
    }
    // 行内代码片：SpanStyle 的 background 只能是直角矩形，因此这里在布局完成后
    // 用 drawBehind 依据每个字符的包围盒绘制圆角胶囊背景。
    val chipColor = MaterialTheme.colorScheme.outlineVariant
    val density = LocalDensity.current
    val chipRadiusPx = remember(density) { with(density) { ChipCorner.toPx() } }
    val chipPaddingXPx = remember(density) { with(density) { ChipPaddingHorizontal.toPx() } }
    val chipPaddingYPx = remember(density) { with(density) { ChipPaddingVertical.toPx() } }
    var chipRects by remember(inline) { mutableStateOf<List<RoundRect>>(emptyList()) }
    fun displayOffsetAt(position: androidx.compose.ui.geometry.Offset): Int =
        textLayout.get()?.getOffsetForPosition(position) ?: 0
    val interactionModifier = if (enableTextSelection) {
        Modifier.nonConsumingTapGestures(
            onTap = { position ->
                inline.linkAt(displayOffsetAt(position))?.let(onLinkClick) ?: onClick()
            },
            onDoubleTap = { position -> onDoubleClickAt(inline.sourceOffsetAt(displayOffsetAt(position))) }
        )
    } else {
        Modifier.pointerInput(inline) {
            detectTapGestures(
                onTap = { position ->
                    inline.linkAt(displayOffsetAt(position))?.let(onLinkClick) ?: onClick()
                },
                onDoubleTap = { position -> onDoubleClickAt(inline.sourceOffsetAt(displayOffsetAt(position))) },
                onLongPress = { position -> inline.linkAt(displayOffsetAt(position))?.let(onLinkLongPress) ?: onLongPress() }
            )
        }
    }
    Text(
        text = annotatedText,
        style = style,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        color = color,
        textAlign = textAlign,
        onTextLayout = { layout ->
            textLayout.set(layout)
            chipRects = if (inline.codeRanges.isEmpty()) {
                emptyList()
            } else {
                computeCodeChipRects(layout, inline.codeRanges, chipPaddingXPx, chipPaddingYPx)
            }
        },
        modifier = modifier
            .then(
                if (activeRange != null && searchScrollRequester != null) {
                    Modifier.bringIntoViewRequester(searchScrollRequester)
                } else {
                    Modifier
                }
            )
            .drawBehind {
                chipRects.forEach { rect ->
                    drawRoundRect(
                        color = chipColor,
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(rect.width, rect.height),
                        cornerRadius = CornerRadius(chipRadiusPx, chipRadiusPx)
                    )
                }
            }
            .then(interactionModifier)
    )
}

/** 解析层与 UI 渲染层分离的唯一入口，便于单元测试覆盖源位置映射。 */
internal object MarkdownParser {
    fun parse(markdown: String): MarkdownDocument {
        val lines = splitSourceLines(markdown)
        val blocks = mutableListOf<MarkdownBlock>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.text.isBlank()) {
                index++
                continue
            }
            if (isFence(line.text)) {
                val fence = line.text.trimStart().take(3)
                val language = line.text.trimStart().drop(3).trim()
                val codeLines = mutableListOf<SourceLine>()
                val blockStart = line.startOffset
                index++
                while (index < lines.size && !lines[index].text.trimStart().startsWith(fence)) {
                    codeLines += lines[index]
                    index++
                }
                if (index < lines.size) index++
                blocks += MarkdownBlock.Code(language, sourceTextOf(codeLines), blockStart)
                continue
            }
            val heading = MarkdownHeadingPattern.matchEntire(line.text)
            if (heading != null) {
                val contentRange = heading.groups[2]?.range
                val contentStart = contentRange?.first ?: line.text.length
                blocks += MarkdownBlock.Heading(heading.groupValues[1].length, line.asSourceText(contentStart))
                index++
                continue
            }
            if (MarkdownDividerPattern.matches(line.text)) {
                blocks += MarkdownBlock.Divider
                index++
                continue
            }
            if (isTableStart(lines, index)) {
                val header = splitTableRow(lines[index]).map { it.source }
                val alignments = parseTableAlignments(lines[index + 1])
                index += 2
                val rows = mutableListOf<List<SourceText>>()
                while (index < lines.size && isTableRow(lines[index])) {
                    rows += splitTableRow(lines[index]).map { it.source }
                    index++
                }
                blocks += MarkdownBlock.Table(header, rows, alignments, line.startOffset)
                continue
            }
            if (line.text.trimStart().startsWith(">")) {
                val quoteLines = mutableListOf<SourceText>()
                while (index < lines.size) {
                    val quoteMatch = QuotePrefixPattern.find(lines[index].text) ?: break
                    quoteLines += lines[index].asSourceText(quoteMatch.range.last + 1)
                    index++
                }
                blocks += MarkdownBlock.Quote(quoteLines)
                continue
            }
            if (MarkdownListPattern.matches(line.text)) {
                val items = mutableListOf<MarkdownListItem>()
                while (index < lines.size) {
                    val listMatch = MarkdownListPattern.matchEntire(lines[index].text) ?: break
                    val contentRange = listMatch.groups[3]?.range
                    val contentStart = contentRange?.first ?: lines[index].text.length
                    val rawMarker = listMatch.groupValues[2]
                    items += MarkdownListItem(
                        marker = if (rawMarker.endsWith('.')) rawMarker else "•",
                        depth = (listMatch.groupValues[1].length / 2).coerceAtMost(5),
                        text = lines[index].asSourceText(contentStart)
                    )
                    index++
                }
                blocks += MarkdownBlock.ListBlock(items)
                continue
            }

            val paragraphLines = mutableListOf<SourceLine>()
            while (index < lines.size && !lines[index].text.isBlank() && !startsSpecialBlock(lines, index)) {
                paragraphLines += lines[index]
                index++
            }
            if (paragraphLines.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(sourceTextOf(paragraphLines))
            } else {
                // 防御性推进，避免输入不完整的 Markdown 导致解析循环停滞。
                blocks += MarkdownBlock.Paragraph(line.asSourceText())
                index++
            }
        }
        return MarkdownDocument(blocks)
    }
}

private data class TableCell(val source: SourceText, val raw: String)
private val QuotePrefixPattern = Regex("^\\s{0,3}>\\s?")

private fun splitSourceLines(source: String): List<SourceLine> {
    if (source.isEmpty()) return emptyList()
    val lines = mutableListOf<SourceLine>()
    var start = 0
    while (start < source.length) {
        val newLine = source.indexOf('\n', start)
        val rawEnd = if (newLine >= 0) newLine else source.length
        val contentEnd = if (rawEnd > start && source[rawEnd - 1] == '\r') rawEnd - 1 else rawEnd
        lines += SourceLine(source.substring(start, contentEnd), start, contentEnd)
        if (newLine < 0) break
        start = newLine + 1
    }
    return lines
}

private fun sourceTextOf(lines: List<SourceLine>): SourceText {
    if (lines.isEmpty()) return SourceText("", IntArray(0))
    val builder = StringBuilder()
    val offsets = ArrayList<Int>()
    lines.forEachIndexed { index, line ->
        line.text.forEachIndexed { characterIndex, character ->
            builder.append(character)
            offsets += line.startOffset + characterIndex
        }
        if (index != lines.lastIndex) {
            builder.append('\n')
            // CRLF 的展示换行只占一个字符，但下一行首字符仍映射到原文正确的 \n 后位置。
            offsets += line.contentEndOffset
        }
    }
    return SourceText(builder.toString(), offsets.toIntArray())
}

private fun isFence(text: String): Boolean {
    val trimmed = text.trimStart()
    return trimmed.startsWith("```") || trimmed.startsWith("~~~")
}

private fun isTableStart(lines: List<SourceLine>, index: Int): Boolean =
    index + 1 < lines.size && isTableRow(lines[index]) && parseTableAlignments(lines[index + 1]).isNotEmpty()

private fun isTableRow(line: SourceLine): Boolean = splitTableRow(line).size >= 2

private fun startsSpecialBlock(lines: List<SourceLine>, index: Int): Boolean {
    val text = lines[index].text
    return isFence(text) ||
        MarkdownHeadingPattern.matches(text) ||
        MarkdownDividerPattern.matches(text) ||
        isTableStart(lines, index) ||
        QuotePrefixPattern.containsMatchIn(text) ||
        MarkdownListPattern.matches(text)
}

private fun splitTableRow(line: SourceLine): List<TableCell> {
    val text = line.text.trim()
    if (text.isEmpty()) return emptyList()
    val leadingTrim = line.text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val withoutLeading = text.removePrefix("|")
    val content = withoutLeading.removeSuffix("|")
    var sourceIndex = leadingTrim + if (text.startsWith("|")) 1 else 0
    val cells = mutableListOf<TableCell>()
    val value = StringBuilder()
    val offsets = mutableListOf<Int>()
    var escaped = false

    fun addCell() {
        var from = 0
        var to = value.length
        while (from < to && value[from].isWhitespace()) from++
        while (to > from && value[to - 1].isWhitespace()) to--
        val cellText = value.substring(from, to)
        val cellOffsets = IntArray(cellText.length) { offsets[from + it] }
        cells += TableCell(SourceText(cellText, cellOffsets), cellText)
        value.clear()
        offsets.clear()
    }

    content.forEach { character ->
        when {
            escaped -> {
                value.append(character)
                offsets += sourceIndex
                escaped = false
            }
            character == '\\' -> escaped = true
            character == '|' -> addCell()
            else -> {
                value.append(character)
                offsets += sourceIndex
            }
        }
        sourceIndex++
    }
    if (escaped) {
        value.append('\\')
        offsets += sourceIndex - 1
    }
    addCell()
    return cells
}

private fun parseTableAlignments(line: SourceLine): List<TableAlignment> {
    val cells = splitTableRow(line)
    if (cells.isEmpty() || cells.any { !MarkdownTableSeparatorPattern.matches(it.raw) }) return emptyList()
    return cells.map { cell ->
        when {
            cell.raw.startsWith(":") && cell.raw.endsWith(":") -> TableAlignment.CENTER
            cell.raw.endsWith(":") -> TableAlignment.END
            else -> TableAlignment.START
        }
    }
}

private fun rawInlineContent(source: SourceText): InlineContent = InlineContent(
    text = AnnotatedString(source.text),
    sourceOffsets = IntArray(source.text.length) { source.sourceOffsetAt(it) },
    links = UrlPattern.findAll(source.text).map { match -> InlineLink(match.range.first, match.range.last + 1, match.value) }.toList(),
    codeRanges = emptyList()
)

/** 小型递归 tokenizer，支持常用嵌套强调、链接和转义，并输出显示字符到原文位置的映射。 */
private fun parseMarkdownInline(source: SourceText, linkColor: Color): InlineContent {
    val value = source.text
    val builder = AnnotatedString.Builder()
    val sourceOffsets = mutableListOf<Int>()
    val links = mutableListOf<InlineLink>()
    val codeRanges = mutableListOf<IntRange>()

    fun appendRaw(index: Int) {
        builder.append(value[index])
        sourceOffsets += source.sourceOffsetAt(index)
    }

    fun appendRange(start: Int, endExclusive: Int) {
        var cursor = start
        while (cursor < endExclusive) {
            if (value[cursor] == '\\' && cursor + 1 < endExclusive && value[cursor + 1] in "\\`*_[]()|~") {
                appendRaw(cursor + 1)
                cursor += 2
                continue
            }
            val markdownLink = if (value[cursor] == '[') MarkdownLinkPattern.matchAt(value, cursor) else null
            if (markdownLink != null && markdownLink.range.last < endExclusive) {
                val labelRange = markdownLink.groups[1]?.range
                val labelStart = labelRange?.first ?: cursor + 1
                val labelEnd = (labelRange?.last ?: labelStart - 1) + 1
                val url = markdownLink.groupValues[2]
                val displayStart = builder.length
                builder.pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                appendRange(labelStart, labelEnd)
                builder.pop()
                links += InlineLink(displayStart, builder.length, url)
                cursor = markdownLink.range.last + 1
                continue
            }
            val url = if (value[cursor].lowercaseChar() == 'h') UrlPattern.matchAt(value, cursor) else null
            if (url != null && url.range.last < endExclusive) {
                val displayStart = builder.length
                builder.pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                for (index in url.range) appendRaw(index)
                builder.pop()
                links += InlineLink(displayStart, builder.length, url.value)
                cursor = url.range.last + 1
                continue
            }
            val mathDelimiter = if (value[cursor] == '$') {
                if (cursor + 1 < endExclusive && value[cursor + 1] == '$') "$$" else "$"
            } else null
            val mathClosing = mathDelimiter?.let {
                findClosingMathDelimiter(value, it, cursor + it.length, endExclusive)
            }
            if (mathDelimiter != null && mathClosing != null) {
                val mathStart = cursor + mathDelimiter.length
                val mathText = latexToDisplayText(value.substring(mathStart, mathClosing))
                builder.pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                        fontSize = 1.02f.em
                    )
                )
                builder.append(mathText)
                builder.pop()
                repeat(mathText.length) { sourceOffsets += source.sourceOffsetAt(mathStart) }
                cursor = mathClosing + mathDelimiter.length
                continue
            }
            val marker = inlineMarkerAt(value, cursor, endExclusive)
            val closing = marker?.let { findClosingMarker(value, it, cursor + it.length, endExclusive) }
            if (marker != null && closing != null) {
                // 阅读器式排版原则：行内强调不应接近标题视觉重量。
                // - `**粗体**` 用 SemiBold（内置 Noto Sans SC SemiBold 字重）保留强调但不压过标题；
                // - `***粗斜体***` 用 Bold + Italic；
                // - `*斜体*` 用 Italic（不加粗）；
                // - `~~删除~~` 用 LineThrough；
                // - `` `代码` `` 用等宽字体 + 略缩小字号；圆角灰色代码片
                //   由 MarkdownInteractiveText 在布局完成后用 drawBehind 绘制。
                val style = when (marker) {
                    "***", "___" -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                    "**", "__" -> SpanStyle(fontWeight = FontWeight.SemiBold)
                    "*", "_" -> SpanStyle(fontStyle = FontStyle.Italic)
                    "~~" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    else -> SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.88f.em)
                }
                builder.pushStyle(style)
                val codeDisplayStart = if (marker == "`") builder.length else -1
                appendRange(cursor + marker.length, closing)
                builder.pop()
                if (codeDisplayStart >= 0) codeRanges += codeDisplayStart until builder.length
                cursor = closing + marker.length
            } else {
                appendRaw(cursor)
                cursor++
            }
        }
    }

    appendRange(0, value.length)
    return InlineContent(builder.toAnnotatedString(), sourceOffsets.toIntArray(), links, codeRanges)
}

/**
 * 把行内代码 span 映射为圆角矩形列表：跨行的代码 span 会按行拆分成多个矩形，
 * 避免绘制出一整块跨行色斑。坐标为像素值，在绘制时直接使用。
 */
private fun computeCodeChipRects(
    layout: TextLayoutResult,
    ranges: List<IntRange>,
    paddingXPx: Float,
    paddingYPx: Float
): List<RoundRect> {
    if (ranges.isEmpty()) return emptyList()
    val textLength = layout.layoutInput.text.length
    if (textLength == 0) return emptyList()
    val rects = mutableListOf<RoundRect>()
    ranges.forEach { range ->
        if (range.isEmpty()) return@forEach
        val start = range.first.coerceIn(0, textLength - 1)
        val endExclusive = (range.last + 1).coerceIn(start + 1, textLength)
        var segmentStart = start
        var segmentLine = layout.getLineForOffset(start)
        for (offset in start + 1 until endExclusive) {
            val line = layout.getLineForOffset(offset)
            if (line != segmentLine) {
                addCodeChipRect(layout, segmentStart, offset, segmentLine, rects, paddingXPx, paddingYPx)
                segmentStart = offset
                segmentLine = line
            }
        }
        addCodeChipRect(layout, segmentStart, endExclusive, segmentLine, rects, paddingXPx, paddingYPx)
    }
    return rects
}

private fun addCodeChipRect(
    layout: TextLayoutResult,
    start: Int,
    endExclusive: Int,
    line: Int,
    out: MutableList<RoundRect>,
    paddingXPx: Float,
    paddingYPx: Float
) {
    if (endExclusive <= start) return
    var left = Float.MAX_VALUE
    var top = Float.MAX_VALUE
    var right = -Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE
    var hasVisibleBox = false
    for (offset in start until endExclusive) {
        val box = layout.getBoundingBox(offset)
        if (box.width <= 0f || box.height <= 0f) continue
        hasVisibleBox = true
        if (box.left < left) left = box.left
        if (box.top < top) top = box.top
        if (box.right > right) right = box.right
        if (box.bottom > bottom) bottom = box.bottom
    }
    if (!hasVisibleBox) {
        // 区间内没有可见字形（如换行占位）时，退化为该行行首的一个最小胶囊。
        left = layout.getLineLeft(line)
        top = layout.getLineTop(line)
        right = left + paddingXPx * 2f
        bottom = layout.getLineBottom(line)
    }
    out += RoundRect(
        left = left - paddingXPx,
        top = top - paddingYPx,
        right = right + paddingXPx,
        bottom = bottom + paddingYPx
    )
}

/** 查找数学公式闭合符，避免把普通金额文本误当作公式。 */
private fun findClosingMathDelimiter(value: String, delimiter: String, start: Int, endExclusive: Int): Int? {
    var searchFrom = start
    while (searchFrom < endExclusive) {
        val closing = value.indexOf(delimiter, searchFrom)
        if (closing < 0 || closing >= endExclusive) return null
        if (closing > start && value[closing - 1] != '\\') return closing
        searchFrom = closing + delimiter.length
    }
    return null
}

/** 离线数学公式降级渲染，不依赖网络字体或 WebView。 */
private fun latexToDisplayText(source: String): String {
    var value = source.trim()
    mapOf("N" to "ℕ", "Z" to "ℤ", "Q" to "ℚ", "R" to "ℝ", "C" to "ℂ").forEach { (letter, symbol) ->
        value = value.replace("\\mathbb{$letter}", symbol)
    }
    value = value
        .replace("\\left", "")
        .replace("\\right", "")
        .replace("\\qquad", "    ")
        .replace("\\quad", "  ")
        .replace("\\,", " ")
        .replace("\\;", " ")
        .replace("\\!", "")
        .replace("\\cdot", "·")
        .replace("\\times", "×")
        .replace("\\pm", "±")
        .replace("\\leq", "≤")
        .replace("\\geq", "≥")
        .replace("\\neq", "≠")
        .replace("\\infty", "∞")
        .replace("\\notin", "∉")
        .replace("\\in", "∈")
        .replace("\\rightarrow", "→")
        .replace("\\to", "→")
        .replace("\\alpha", "α")
        .replace("\\beta", "β")
        .replace("\\gamma", "γ")
        .replace("\\delta", "δ")
        .replace("\\theta", "θ")
        .replace("\\lambda", "λ")
        .replace("\\mu", "μ")
        .replace("\\pi", "π")
        .replace("\\sigma", "σ")
        .replace("\\phi", "φ")
        .replace("\\omega", "ω")
        .replace("\\sin", "sin")
        .replace("\\cos", "cos")
        .replace("\\tan", "tan")
        .replace("\\log", "log")
        .replace("\\ln", "ln")
        .replace("\\exp", "exp")
    value = Regex("\\\\frac\\{([^{}]+)\\}\\{([^{}]+)\\}").replace(value) { match ->
        "(${match.groupValues[1]})/(${match.groupValues[2]})"
    }
    value = Regex("\\^\\{([^{}]+)\\}").replace(value) { match ->
        match.groupValues[1].map(::toSuperscript).joinToString("")
    }
    value = Regex("_\\{([^{}]+)\\}").replace(value) { match ->
        match.groupValues[1].map(::toSubscript).joinToString("")
    }
    value = Regex("\\^([0-9])").replace(value) { toSuperscript(it.groupValues[1][0]).toString() }
    value = Regex("_([0-9])").replace(value) { toSubscript(it.groupValues[1][0]).toString() }
    return value.replace(Regex("\\s+"), " ").trim()
}

private fun toSuperscript(character: Char): Char = when (character) {
    '0' -> '⁰'; '1' -> '¹'; '2' -> '²'; '3' -> '³'; '4' -> '⁴'
    '5' -> '⁵'; '6' -> '⁶'; '7' -> '⁷'; '8' -> '⁸'; '9' -> '⁹'
    '+' -> '⁺'; '-' -> '⁻'; '=' -> '⁼'; '(' -> '⁽'; ')' -> '⁾'
    else -> character
}

private fun toSubscript(character: Char): Char = when (character) {
    '0' -> '₀'; '1' -> '₁'; '2' -> '₂'; '3' -> '₃'; '4' -> '₄'
    '5' -> '₅'; '6' -> '₆'; '7' -> '₇'; '8' -> '₈'; '9' -> '₉'
    '+' -> '₊'; '-' -> '₋'; '=' -> '₌'; '(' -> '₍'; ')' -> '₎'
    else -> character
}

private fun inlineMarkerAt(value: String, cursor: Int, endExclusive: Int): String? {
    val candidates = listOf("***", "___", "**", "__", "~~", "`", "*", "_")
    return candidates.firstOrNull { marker ->
        value.startsWith(marker, cursor) && cursor + marker.length < endExclusive &&
            !(marker.startsWith("_") && cursor > 0 && value[cursor - 1].isLetterOrDigit())
    }
}

private fun findClosingMarker(value: String, marker: String, start: Int, endExclusive: Int): Int? {
    var searchFrom = start
    while (searchFrom < endExclusive) {
        val closing = value.indexOf(marker, searchFrom)
        if (closing < 0 || closing >= endExclusive) return null
        if (closing > start && !(marker.startsWith("_") && closing + marker.length < value.length && value[closing + marker.length].isLetterOrDigit())) {
            // **粗体 *斜体*** 的外层闭合符位于结尾三个星号中的后两个，
            // 这样递归解析内容时可先识别内部 *斜体*，且不会遗留一个星号。
            if (marker == "**" && closing + 2 < endExclusive && value[closing + 2] == '*') return closing + 1
            if (marker == "__" && closing + 2 < endExclusive && value[closing + 2] == '_') return closing + 1
            return closing
        }
        searchFrom = closing + marker.length
    }
    return null
}

internal fun markdownPreviewBlockCount(markdown: String): Int = MarkdownParser.parse(markdown).blocks.size

internal fun markdownInlineDisplayText(markdown: String): String {
    val source = SourceText(markdown, IntArray(markdown.length) { it })
    return parseMarkdownInline(source, Color.Black).text.text
}

/** 纯文本笔记中若包含 LaTeX 数学区间，预览时也应使用 Markdown 渲染器。 */
internal fun containsMathFormula(text: String): Boolean {
    var searchFrom = 0
    while (searchFrom < text.length) {
        val start = text.indexOf('$', searchFrom)
        if (start < 0) return false
        val delimiter = if (start + 1 < text.length && text[start + 1] == '$') "$$" else "$"
        val end = text.indexOf(delimiter, start + delimiter.length)
        if (end > start + delimiter.length && text.substring(start + delimiter.length, end).contains('\\')) {
            return true
        }
        searchFrom = if (end >= 0) end + delimiter.length else text.length
    }
    return false
}

/** 详情页正文搜索：单个文本段上的命中信息。 */
internal data class SegmentSearch(
    /** 该文本段内所有命中区间（展示文本偏移，互不重叠）。 */
    val ranges: List<IntRange>,
    /** 全局当前命中的区间；仅当本次命中落在此段时非空。 */
    val activeRange: IntRange? = null
)

/** 一个 block 的搜索上下文：各文本段命中信息 + 共享的滚动定位 requester。 */
internal data class BlockSearch(
    val segments: List<SegmentSearch>,
    val scrollRequester: BringIntoViewRequester
) {
    fun segmentAt(index: Int): SegmentSearch? = segments.getOrNull(index)
}

/** 整篇文档的搜索结果：按 block 顺序存放各段命中信息与命中总数。 */
internal data class MarkdownSearchIndex(
    val blockSegments: List<List<SegmentSearch>>,
    val totalMatches: Int
)

/** 枚举一个 block 在渲染时出现的文本段；顺序必须与渲染顺序一致（表格单元格按列数补齐）。 */
internal fun blockSearchSegments(block: MarkdownBlock): List<SourceText> = when (block) {
    is MarkdownBlock.Heading -> listOf(block.text)
    is MarkdownBlock.Paragraph -> listOf(block.text)
    is MarkdownBlock.Quote -> block.lines
    is MarkdownBlock.ListBlock -> block.items.map { it.text }
    is MarkdownBlock.Code -> listOf(block.content)
    is MarkdownBlock.Table -> {
        val columnCount = block.header.size.coerceAtLeast(1)
        block.header + block.rows.map { row ->
            List(columnCount) { column -> row.getOrElse(column) { SourceText("", IntArray(0)) } }
        }.flatten()
    }
    MarkdownBlock.Divider -> emptyList()
}

/** 命中计算所基于的展示文本：代码块取原文，其余按行内 Markdown 渲染后的纯文本。 */
internal fun blockSearchDisplayText(block: MarkdownBlock, segment: SourceText): String =
    if (block is MarkdownBlock.Code) {
        segment.text
    } else {
        parseMarkdownInline(segment, Color.Black).text.text
    }

/**
 * 计算整篇文档的搜索命中索引；activeOrdinal 为全局命中序号（0 起，越界视为无当前命中）。
 *
 * 展示文本（行内 Markdown 渲染后的纯文本）只依赖文档本身，与搜索词无关：
 * 先按文档缓存 displayTexts，再走 [computeMarkdownSearchIndexFromTexts]，
 * 避免每敲一个搜索字符就对全文档重新做一次行内解析。
 */
internal fun computeMarkdownSearchIndex(
    blocks: List<MarkdownBlock>,
    query: String,
    activeOrdinal: Int
): MarkdownSearchIndex = computeMarkdownSearchIndexFromTexts(
    displayTexts = blocks.map { block ->
        blockSearchSegments(block).map { segment -> blockSearchDisplayText(block, segment) }
    },
    query = query,
    activeOrdinal = activeOrdinal
)

/**
 * 只计算命中区间，不关心当前命中序号；结果只依赖（展示文本，查询词），
 * 可在二者不变时缓存复用（见 [buildSearchIndex] 与 MarkdownPreview 的两级记忆）。
 * 返回结构与 displayTexts 一一对应。
 */
internal fun computeSearchRanges(displayTexts: List<List<String>>, query: String): List<List<List<IntRange>>> {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty()) return emptyList()
    return displayTexts.map { texts -> texts.map { text -> findSearchMatchRanges(text, trimmedQuery) } }
}

/**
 * 在已算好的命中区间上定位当前命中并统计总数——只遍历命中列表，不触碰原始文本。
 * 点「上一个/下一个」时走这条路径，避免对全文档重新执行字符串匹配。
 */
internal fun buildSearchIndex(rangesBySegment: List<List<List<IntRange>>>, activeOrdinal: Int): MarkdownSearchIndex {
    var ordinal = 0
    var totalMatches = 0
    val blockSegments = rangesBySegment.map { segmentRanges ->
        segmentRanges.map { ranges ->
            totalMatches += ranges.size
            var activeRange: IntRange? = null
            ranges.forEach { range ->
                if (ordinal == activeOrdinal) activeRange = range
                ordinal++
            }
            SegmentSearch(ranges, activeRange)
        }
    }
    return MarkdownSearchIndex(blockSegments, totalMatches)
}

/** 基于预计算的展示文本计算搜索命中索引；展示文本与搜索词解耦，可随文档缓存复用。 */
internal fun computeMarkdownSearchIndexFromTexts(
    displayTexts: List<List<String>>,
    query: String,
    activeOrdinal: Int
): MarkdownSearchIndex {
    if (query.isBlank()) return MarkdownSearchIndex(emptyList(), 0)
    return buildSearchIndex(computeSearchRanges(displayTexts, query), activeOrdinal)
}

/** 搜索命中配色：first 为普通命中，second 为当前命中；深浅色主题分别取色保证可读。 */
@Composable
fun searchHighlightColors(): Pair<Color, Color> {
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (darkTheme) {
        Color(0xFF6E5A0E) to Color(0xFF9C6500)
    } else {
        Color(0xFFFFF176) to Color(0xFFFFAB40)
    }
}

internal fun markdownInlineLinkAt(markdown: String, displayOffset: Int): String? {
    val source = SourceText(markdown, IntArray(markdown.length) { it })
    return parseMarkdownInline(source, Color.Black).linkAt(displayOffset)
}

internal fun markdownFirstParagraphSourceOffset(markdown: String, displayOffset: Int): Int? {
    val paragraph = MarkdownParser.parse(markdown).blocks.filterIsInstance<MarkdownBlock.Paragraph>().firstOrNull() ?: return null
    return paragraph.text.sourceOffsetAt(displayOffset)
}

fun extractFirstLink(text: String): String? {
    val markdownLink = MarkdownLinkPattern.find(text)?.groupValues?.getOrNull(2)
    if (!markdownLink.isNullOrBlank()) return markdownLink
    return UrlPattern.find(text)?.value
}

fun extractLinkAt(text: String, offset: Int): String? {
    MarkdownLinkPattern.findAll(text).forEach { match ->
        if (offset in match.range) return match.groupValues.getOrNull(2)
    }
    UrlPattern.findAll(text).forEach { match ->
        if (offset in match.range) return match.value
    }
    return null
}

/** 兼容旧备份与单元测试；实际预览界面直接使用主题主色。 */
fun previewLinkColor(darkTheme: Boolean): Color = if (darkTheme) PreviewLinkBlueDark else PreviewLinkBlueLight

fun linkifyPlainText(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    UrlPattern.findAll(text).forEach { url ->
        append(text, cursor, url.range.first)
        pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        append(url.value)
        pop()
        cursor = url.range.last + 1
    }
    append(text, cursor, text.length)
}

fun markdownToPlainText(markdown: String): String = markdown
    .lineSequence()
    .joinToString(" ") { line ->
        line.replace(ListPreviewLinePrefixPattern, "")
            .replace(MarkdownLinkPattern, "${'$'}1")
            .replace(PlainTextStrongPattern, "${'$'}1")
            .replace(ListPreviewStrikePattern, "${'$'}1")
            .replace(ListPreviewCodePattern, "${'$'}1")
            .replace(ListPreviewEmphasisPattern, "${'$'}1")
    }
    .replace(ListPreviewWhitespacePattern, " ")
    .trim()

fun markdownToListPreview(markdown: String): String = buildListPreview(markdown) { line ->
    if (isMarkdownTableSeparatorLine(line)) {
        // 表格分隔行（|---|---|、|:--:|--:|）只是语法标记，摘要里整行剔除。
        ""
    } else {
        markdownTableLineToPreview(line)
            .replace(ListPreviewLinePrefixPattern, "")
            .replace(MarkdownLinkPattern, "${'$'}1")
            .replace(ListPreviewStrongPattern, "${'$'}1")
            .replace(ListPreviewStrikePattern, "${'$'}1")
            .replace(ListPreviewCodePattern, "${'$'}1")
            .replace(ListPreviewEmphasisPattern, "${'$'}1")
    }
}

/**
 * 列表预览中的表格行：去掉首尾竖线，把单元格之间的竖线换成空格，
 * 让「| 游戏 | 平台 |」这类表格在摘要里读作「游戏 平台」，不再散落管道符。
 * 字面转义竖线（\|）保留为竖线本身；不含竖线且拆不出表格结构的普通行原样返回。
 */
private fun markdownTableLineToPreview(line: String): String {
    val trimmed = normalizePreviewPipes(line.trim())
    if (!trimmed.contains('|')) return line
    val cells = splitPreviewTableCells(line) ?: return line
    val hasEdgePipe = trimmed.startsWith("|") || trimmed.endsWith("|")
    if (cells.size < 2 && !hasEdgePipe) return line
    return cells.joinToString(" ")
}

/** 全角竖线（｜）按半角竖线处理：中文输入法打出的表格同样能在预览里拆成单词。 */
private fun normalizePreviewPipes(text: String): String = text.replace('｜', '|')

/** 按未转义竖线拆分表格单元格；不含竖线的行返回 null。 */
private fun splitPreviewTableCells(line: String): List<String>? {
    val trimmed = normalizePreviewPipes(line.trim())
    if (!trimmed.contains('|')) return null
    val content = trimmed.removePrefix("|").removeSuffix("|")
    val cells = mutableListOf<String>()
    val value = StringBuilder()
    var escaped = false
    content.forEach { character ->
        when {
            escaped -> {
                value.append(character)
                escaped = false
            }
            character == '\\' -> escaped = true
            character == '|' -> {
                cells += value.toString().trim()
                value.clear()
            }
            else -> value.append(character)
        }
    }
    if (escaped) value.append('\\')
    cells += value.toString().trim()
    return cells
}

/** 表格分隔行（如 |---|---|、|:--:|--:|、|-|-|）仅是语法标记，预览中整行剔除。 */
private fun isMarkdownTableSeparatorLine(line: String): Boolean {
    val cells = splitPreviewTableCells(line) ?: return false
    val meaningful = cells.filter { it.isNotEmpty() }
    // 连续竖线与首尾竖线拆出的空单元格只是分隔符痕迹，不参与判断。
    return meaningful.size >= 2 && meaningful.all { MarkdownTablePreviewSeparatorCellPattern.matches(it) }
}

fun plainTextToListPreview(text: String): String = buildListPreview(text) { it }

private fun buildListPreview(text: String, lineTransform: (String) -> String): String {
    if (text.isEmpty()) return ""
    return text
        .take(ListPreviewSourceLimit)
        .lineSequence()
        .joinToString(" ") { lineTransform(it) }
        .replace(ListPreviewWhitespacePattern, " ")
        .trim()
        .take(ListPreviewOutputLimit)
}

@Composable
fun MarkdownSyntaxHint(modifier: Modifier = Modifier) {
    val linkColor = MaterialTheme.colorScheme.primary
    // 直接渲染 Markdown 而不是显示语法字面字符。`**粗体**` 显示成 Medium 强调、
    // `*斜体*` 显示成真正的斜体、`` `代码` `` 显示成等宽代码字，让用户直观看到
    // Markdown 的效果，而不是看到一堆星号和反引号。
    val annotated = remember(linkColor) {
        val raw = "Markdown：**粗体** · *斜体* · ~~删除~~ · `代码` · [链接](https://example.com)"
        val source = SourceText(raw, IntArray(raw.length) { it })
        parseMarkdownInline(source, linkColor).text
    }
    Text(
        text = annotated,
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f)
    )
}
