@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.anjiannotes.ui

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.anjiannotes.R
import com.example.anjiannotes.ui.math.MathBlockView
import com.example.anjiannotes.ui.math.MathLatexParser
import com.example.anjiannotes.ui.math.MathLinearizer
import com.example.anjiannotes.ui.math.MathNotation
import com.example.anjiannotes.ui.math.MathTextStyle
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 轻量 Markdown 文档模型。解析层只负责将原始文本分为文章块；Compose 层只负责排版与交互，
 * 避免“一行对应一个 UI 组件”造成的间距混乱和普通重组中的重复解析。
 */
internal data class MarkdownDocument(internal val blocks: List<MarkdownBlock>)

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: SourceText) : MarkdownBlock
    data class Paragraph(val text: SourceText) : MarkdownBlock
    /** 引用：每行带嵌套深度（> 为 1，>> 为 2 …），空文本行用于段落分隔。 */
    data class Quote(val lines: List<QuoteLine>) : MarkdownBlock
    data class ListBlock(val items: List<MarkdownListItem>) : MarkdownBlock
    data class Code(val language: String, val content: SourceText, val startOffset: Int) : MarkdownBlock

    /** 独立公式块：$$…$$、\[…\] 或 ```math 围栏，内容为 LaTeX 源码。 */
    data class Math(val content: SourceText) : MarkdownBlock

    /** 独占一行的图片语法 `![alt](url)`：离线不加载网络图片，显示为可点击的图片链接卡片。 */
    data class Image(val alt: String, val url: String, val startOffset: Int) : MarkdownBlock

    /**
     * 内联 SVG 块（合并自用户提供的图片渲染实现）：
     * `![描述](data:image/svg+xml,...)` 或粘贴的 `<svg>…</svg>` 原文。
     * [svg] 是解码后的 SVG 原文（渲染用）；[alt] 是搜索展示文本（图片语法取 alt 段，
     * 原文粘贴块为空），其源偏移映射回原始行内位置。
     */
    data class InlineSvg(
        val svg: String,
        val alt: SourceText,
        val startOffset: Int,
        /** 图注：Markdown title `![alt](url "title")` 或 HTML `title` 属性；空则渲染时回退 alt。 */
        val caption: String = "",
        /** HTML `width` / `height` 属性提示（dp）；null 表示按容器自适应。 */
        val widthHintDp: Int? = null,
        val heightHintDp: Int? = null
    ) : MarkdownBlock

    /**
     * 内嵌位图块：`![alt](data:image/png|jpeg|webp|gif|bmp;…)` 或 `<img src="data:image/…">` 独占一行。
     * [bytes] 已通过 MIME 白名单、大小上限与文件头魔数校验；位图解码（BitmapFactory）与缓存在 UI 层。
     */
    data class RasterImage(
        val mimeType: String,
        val bytes: ByteArray,
        val alt: SourceText,
        val startOffset: Int,
        /** 图注：Markdown title 或 HTML `title`；空则渲染时回退 alt。 */
        val caption: String = "",
        /** HTML `width` / `height` 属性提示（dp）；null 表示按容器自适应。 */
        val widthHintDp: Int? = null,
        val heightHintDp: Int? = null
    ) : MarkdownBlock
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
    val text: SourceText,
    /** 任务清单状态：null 为普通列表项，true 已勾选（[x]），false 未勾选（[ ]）。 */
    val task: Boolean? = null
)

/** 引用的一行：嵌套深度 + 去掉 `>` 前缀后的文本。 */
internal data class QuoteLine(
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
    is MarkdownBlock.Quote -> lines.any { it.text.containsSourceOffset(sourceOffset) }
    is MarkdownBlock.Image -> false
    is MarkdownBlock.InlineSvg -> alt.containsSourceOffset(sourceOffset)
    is MarkdownBlock.RasterImage -> alt.containsSourceOffset(sourceOffset)
    is MarkdownBlock.ListBlock -> items.any { it.text.containsSourceOffset(sourceOffset) }
    is MarkdownBlock.Code -> content.containsSourceOffset(sourceOffset)
    is MarkdownBlock.Math -> content.containsSourceOffset(sourceOffset)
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

    /** 只取行内 [start, endExclusive) 这一段构造 SourceText（如 SVG 图片行的 alt 段）。 */
    fun sliceAsSourceText(start: Int, endExclusive: Int): SourceText {
        val from = start.coerceIn(0, text.length)
        val to = endExclusive.coerceIn(from, text.length)
        val value = text.substring(from, to)
        return SourceText(value, IntArray(value.length) { startOffset + from + it })
    }
}

/** 图片行里 alt 文本的源位置：Markdown `![alt]` 从第 2 个字符起找，`<img … alt="…">` 从 alt 属性值起找。 */
private fun locateAltSourceText(line: SourceLine, alt: String, searchFrom: Int): SourceText {
    if (alt.isEmpty()) return SourceText("", IntArray(0))
    val from = searchFrom.coerceIn(0, line.text.length)
    val start = line.text.indexOf(alt, from)
    return if (start >= 0) {
        line.sliceAsSourceText(start, start + alt.length)
    } else {
        // 理论上不会发生（alt 来自同一行的语法解析）：退化为行首偏移，至少保证长度一致
        SourceText(alt, IntArray(alt.length) { line.startOffset })
    }
}

/** 从图片行原文里推断 alt 文本的搜索起点（HTML `<img>` 定位到 alt 属性值，Markdown 图片跳过 "!["）。 */
private fun altSearchStart(lineText: String): Int {
    if (lineText.trimStart().startsWith("!")) return 2
    val match = AltAttributePrefixPattern.find(lineText) ?: return 0
    return match.range.last + 1
}

private val AltAttributePrefixPattern = Regex("""alt\s*=\s*["']?""", RegexOption.IGNORE_CASE)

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
/** 行内图片：alt 允许为空（`![](url)`），与链接分开匹配。 */
private val MarkdownImagePattern = Regex(
    "!\\[([^\\]]*)]\\(((?:https?://|data:image/)[^\\s)]*)\\)",
    RegexOption.IGNORE_CASE
)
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
/** `==高亮==` 的默认底纹（用于纯文本化 / 预览等拿不到主题色的地方；界面渲染使用主题搜索高亮色）。 */
private val DefaultMarkdownHighlightColor = Color(0xFFFFF59D)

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
    // 页面身份（笔记 id / 导入种子）：用于把「打开即定位」限定为每个页面只执行一次。
    initialScrollKey: Any? = null,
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
    // 「打开即定位到初始命中块」每个页面只做一次：编辑后文档变化会把块重新分组并重跑
    // LaunchedEffect，若不设一次性闸门，返回预览时阅读位置会被再次拽回搜索命中的旧位置。
    val initialScrollDone = remember(initialScrollKey) { mutableStateOf(false) }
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
                            if (initialScrollDone.value) return@LaunchedEffect
                            withFrameNanos { }
                            initialScrollDone.value = true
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
        // 独立公式：结构化的 TeX 盒模型排版（分式上下堆叠、根号、上下标、矩阵等），
        // 与正文搜索无关（blockSearchSegments 返回空，不参与正文命中高亮）。
        is MarkdownBlock.Math -> MathBlockView(latex = block.content.text)
        is MarkdownBlock.Image -> MarkdownImageCard(image = block, onLinkClick = onLinkClick)
        is MarkdownBlock.InlineSvg -> MarkdownSvgImage(
            svg = block.svg,
            alt = block.alt.text,
            caption = block.caption,
            widthHintDp = block.widthHintDp
        )
        is MarkdownBlock.RasterImage -> MarkdownRasterImage(
            mimeType = block.mimeType,
            bytes = block.bytes,
            alt = block.alt.text,
            caption = block.caption,
            widthHintDp = block.widthHintDp,
            heightHintDp = block.heightHintDp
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
    // 引用：浅灰圆角卡片 + 左侧主题色引用条（随卡片高度拉伸）。嵌套引用（>>）逐级缩进并略降对比度，
    // 引用内的空行（单独一个 ">"）作为段落间隔。
    val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f),
                shape = RoundedCornerShape(CardCorner)
            )
            .drawBehind {
                val barWidth = 3.dp.toPx()
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(0f, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
            .padding(start = 15.dp, end = 14.dp, top = 11.dp, bottom = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        quote.lines.forEachIndexed { lineIndex, line ->
            if (line.text.text.isEmpty()) {
                Spacer(Modifier.height(4.dp))
            } else {
                val depth = line.depth.coerceIn(1, 4)
                MarkdownInteractiveText(
                    source = line.text,
                    style = bodyStyle(),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (depth == 1) 0.92f else 0.78f),
                    modifier = Modifier.padding(start = ((depth - 1) * 12).dp),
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
                val task = item.task
                if (task != null) {
                    // 任务清单：只读复选框字形，已勾选用主色
                    Text(
                        text = if (task) "☑" else "☐",
                        style = bodyStyle(),
                        color = if (task) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(24.dp)
                    )
                } else {
                    // 有序列表序号宽度随位数增长（"10." 不再被固定 30dp 截断）
                    val markerWidth = if (item.marker.lastOrNull() == '.') {
                        (item.marker.length * 8 + 10).coerceIn(26, 46).dp
                    } else {
                        20.dp
                    }
                    Text(
                        text = item.marker,
                        style = bodyStyle(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(markerWidth)
                    )
                }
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

/** 图片语法卡片：离线不加载网络图片，展示替代文字与链接地址，点击交给外部浏览器打开。 */
@Composable
private fun MarkdownImageCard(image: MarkdownBlock.Image, onLinkClick: (String) -> Unit) {
    val title = image.alt.ifBlank { "图片" }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onLinkClick(image.url) },
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(CardCorner)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("图", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = image.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f))
        }
    }
}

/** SVG 位图渲染的异步结果；失败时回退为提示文本。 */
private sealed interface SvgRenderResult {
    data class Success(
        val bitmap: android.graphics.Bitmap,
        /** 位图实际像素宽度（按密度渲染，宽高均受单边 2048px 上限约束）。 */
        val renderedWidthPx: Int
    ) : SvgRenderResult

    data object Failure : SvgRenderResult
}

/**
 * 已渲染 SVG 的进程内 LRU 缓存：同一张图在详情页进出、滚动重组时不必重复解析与光栅化。
 * 同时限制条目数与总像素数（约 48MB），避免长笔记里多张大图把内存吃满。
 */
private object SvgRenderCache {
    private const val MAX_ENTRIES = 8
    private const val MAX_TOTAL_PIXELS = 12_000_000L

    private data class Key(val svg: String, val density: Float, val darkTheme: Boolean)

    private val entries = LinkedHashMap<Key, SvgRenderResult.Success>(16, 0.75f, true)

    @Synchronized
    fun get(svg: String, density: Float, darkTheme: Boolean): SvgRenderResult.Success? =
        entries[Key(svg, density, darkTheme)]

    @Synchronized
    fun put(svg: String, density: Float, darkTheme: Boolean, value: SvgRenderResult.Success) {
        entries[Key(svg, density, darkTheme)] = value
        // 访问顺序（accessOrder = true）下迭代器从头开始就是最久未使用的条目
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val totalPixels = entries.values.sumOf { it.bitmap.width.toLong() * it.bitmap.height.toLong() }
            if (entries.size <= MAX_ENTRIES && totalPixels <= MAX_TOTAL_PIXELS) break
            iterator.next()
            iterator.remove()
        }
    }
}

/**
 * 解析并把 SVG 渲染成 ARGB_8888 位图；在 Default 调度器上调用，不触碰 Compose 状态。
 *
 * 修复（相对用户提供的 v2.23.0 实现）：
 * - 旧实现只按宽度封顶（`min(宽 × 密度, 2048)`），极瘦高的 SVG（如 100×20000）会生成
 *   2048 宽 × 40 万高的位图直接 OOM；现在宽、高同时受 2048px 单边上限约束；
 * - `documentWidth/documentHeight` 可能是 NaN / Infinity（百分比尺寸等），先做有限性判断；
 * - 渲染结果进入 [SvgRenderCache]，同一张图不重复渲染。
 *
 * 另外在解析前先做 AndroidSVG 的 CSS 兼容预处理（[SvgCssSupport]）：带 `--变量 / var()`、
 * `@media (prefers-color-scheme)` 或 `:is()` 的 `<style>` 会让 AndroidSVG 1.4 的 CSS 解析器
 * 抛错并丢弃整个样式表，所有图形回落成默认黑色填充——这就是「整张图直接变黑」的原因。
 */
private fun renderSvgToBitmap(svg: String, density: Float, darkTheme: Boolean): SvgRenderResult {
    return try {
        val preparedSvg = SvgCssSupport.prepareSvg(svg, darkTheme)
        val document = com.caverock.androidsvg.SVG.getFromString(preparedSvg)
        val box = try { document.documentViewBox } catch (_: Exception) { null }
        val logicalWidth = document.documentWidth.takeIf { it.isFinite() && it > 0f } ?: box?.width() ?: 0f
        val logicalHeight = document.documentHeight.takeIf { it.isFinite() && it > 0f } ?: box?.height() ?: 0f
        val densityFactor = if (density.isFinite() && density > 0f) density else 1f
        if (logicalWidth <= 0f || logicalHeight <= 0f || !logicalWidth.isFinite() || !logicalHeight.isFinite()) {
            SvgRenderResult.Failure
        } else {
            val maxSide = SvgSupport.MAX_SVG_RENDER_PIXELS.toFloat()
            val scale = minOf(densityFactor, maxSide / logicalWidth, maxSide / logicalHeight)
            if (!scale.isFinite() || scale <= 0f) {
                SvgRenderResult.Failure
            } else {
                val targetWidth = (logicalWidth * scale).roundToInt().coerceIn(1, SvgSupport.MAX_SVG_RENDER_PIXELS)
                val targetHeight = (logicalHeight * scale).roundToInt().coerceIn(1, SvgSupport.MAX_SVG_RENDER_PIXELS)
                // 修复：AndroidSVG 1.4 的 renderToPicture 只有 (Int, Int) 重载，没有 (Float, Float)；
                // 用户原实现传 Float 无法通过编译。
                val picture = document.renderToPicture(targetWidth, targetHeight)
                val bitmap = android.graphics.Bitmap.createBitmap(
                    targetWidth, targetHeight, android.graphics.Bitmap.Config.ARGB_8888
                )
                android.graphics.Canvas(bitmap).drawPicture(picture)
                SvgRenderResult.Success(bitmap, targetWidth)
            }
        }
    } catch (_: Throwable) {
        SvgRenderResult.Failure
    }
}

/**
 * 内联 SVG 渲染：
 * 解码与安全校验已在解析层完成（[SvgSupport]），这里只负责异步位图渲染与占位展示。
 * 命中 [SvgRenderCache] 时同步出图（无闪烁）；渲染失败显示 alt 文案，不抛异常、不中断预览。
 */
@Composable
private fun MarkdownSvgImage(
    svg: String,
    alt: String,
    modifier: Modifier = Modifier,
    caption: String = "",
    widthHintDp: Int? = null
) {
    val density = LocalDensity.current.density
    // 跟随应用当前深浅色：<style> 里的 prefers-color-scheme 分支按它取舍，缺省变量兜底色也按它选
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    var result by remember(svg, density, darkTheme) {
        mutableStateOf<SvgRenderResult?>(SvgRenderCache.get(svg, density, darkTheme))
    }
    LaunchedEffect(svg, density, darkTheme) {
        if (result == null) {
            val rendered = withContext(Dispatchers.Default) { renderSvgToBitmap(svg, density, darkTheme) }
            if (rendered is SvgRenderResult.Success) SvgRenderCache.put(svg, density, darkTheme, rendered)
            result = rendered
        }
    }
    val captionText = remember(caption, alt) { imageCaptionText(caption, alt) }
    when (val current = result) {
        null -> ImageLoadingPlaceholder(modifier = modifier, height = 96.dp)
        is SvgRenderResult.Failure -> ImageFailureText(
            modifier = modifier,
            message = if (alt.isNotBlank()) "无法渲染的 SVG：$alt" else "无法渲染的 SVG"
        )
        is SvgRenderResult.Success -> {
            var zoomVisible by remember(current.bitmap) { mutableStateOf(false) }
            Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val displayDensity = LocalDensity.current
                    val containerMaxPx = with(displayDensity) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
                    // HTML width 属性（dp）作为展示宽度上限；未提供时铺满容器（旧行为）
                    val hintPx = widthHintDp?.let { hint ->
                        with(displayDensity) { hint.dp.toPx() }.roundToInt().coerceIn(1, containerMaxPx)
                    } ?: containerMaxPx
                    val displayPx = minOf(current.renderedWidthPx, containerMaxPx, hintPx).coerceAtLeast(1)
                    Image(
                        bitmap = current.bitmap.asImageBitmap(),
                        contentDescription = alt.ifBlank { "SVG 图片" },
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .width(with(displayDensity) { displayPx.toDp() })
                            .clip(RoundedCornerShape(6.dp))
                            // 点击进入全屏查看（可双指缩放 / 拖动），方便阅读密集图示
                            .clickable { zoomVisible = true }
                    )
                }
                if (captionText.isNotEmpty()) ImageCaption(captionText)
            }
            if (zoomVisible) {
                ImageZoomDialog(
                    bitmap = current.bitmap,
                    description = alt.ifBlank { captionText }.ifBlank { "SVG 图片" },
                    onDismiss = { zoomVisible = false }
                )
            }
        }
    }
}

/** 位图解码的异步结果。 */
private sealed interface RasterRenderResult {
    data class Success(val bitmap: android.graphics.Bitmap) : RasterRenderResult
    data object Failure : RasterRenderResult
}

/**
 * 已解码位图的进程内 LRU 缓存：按「内容哈希 + 字节数」索引，限制条目数与总像素（约 48MB），
 * 与 SVG 的 [SvgRenderCache] 同策略；同一张内嵌位图在进出详情、重组时不再重复解码。
 */
private object RasterBitmapCache {
    private const val MAX_ENTRIES = 8
    private const val MAX_TOTAL_PIXELS = 12_000_000L

    private data class Key(val hash: Int, val size: Int)

    private val entries = LinkedHashMap<Key, RasterRenderResult.Success>(16, 0.75f, true)

    private fun keyOf(bytes: ByteArray): Key = Key(bytes.contentHashCode(), bytes.size)

    @Synchronized
    fun get(bytes: ByteArray): RasterRenderResult.Success? = entries[keyOf(bytes)]

    @Synchronized
    fun put(bytes: ByteArray, value: RasterRenderResult.Success) {
        entries[keyOf(bytes)] = value
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val totalPixels = entries.values.sumOf { it.bitmap.width.toLong() * it.bitmap.height.toLong() }
            if (entries.size <= MAX_ENTRIES && totalPixels <= MAX_TOTAL_PIXELS) break
            iterator.next()
            iterator.remove()
        }
    }
}

/**
 * 把内嵌位图（PNG / JPEG / WebP / GIF 首帧 / BMP）解码成 ARGB_8888 位图，在 Default 调度器上调用。
 * 先只读尺寸（inJustDecodeBounds），再按 2 的幂降采样（inSampleSize）使单边不超过
 * [ImageDataSupport.MAX_RASTER_RENDER_SIDE]（2048px），避免大图整张解码导致 OOM；
 * 数据损坏或编码不受支持时返回 [RasterRenderResult.Failure]，由 UI 显示兜底文案。
 */
private fun decodeRasterBitmap(bytes: ByteArray): RasterRenderResult {
    return try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            RasterRenderResult.Failure
        } else {
            var sampleSize = 1
            while (maxOf(width / sampleSize, height / sampleSize) > ImageDataSupport.MAX_RASTER_RENDER_SIDE) {
                sampleSize *= 2
            }
            val options = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (bitmap == null) RasterRenderResult.Failure else RasterRenderResult.Success(bitmap)
        }
    } catch (_: Throwable) {
        RasterRenderResult.Failure
    }
}

/**
 * 内嵌位图渲染：
 * - 解码在后台线程进行并进入 [RasterBitmapCache]；命中缓存时同步出图（无闪烁）；
 * - 展示尺寸：HTML `width` / `height` 属性优先（dp）；否则宽图（原始宽度 ≥ 200px）铺满可用宽度、
 *   小图按原始 dp 尺寸不放大；再按屏幕高度 70% 上限等比收窄，超长图也能一屏看完；
 * - GIF / WebP 在 API 28+ 用 AnimatedImageDrawable 播放动画（失败回退首帧位图）；
 * - 点击进入全屏查看；解码失败显示「无法显示的图片」+ alt，不抛异常、不影响整篇预览。
 */
@Composable
private fun MarkdownRasterImage(
    mimeType: String,
    bytes: ByteArray,
    alt: String,
    modifier: Modifier = Modifier,
    caption: String = "",
    widthHintDp: Int? = null,
    heightHintDp: Int? = null
) {
    var result by remember(bytes) { mutableStateOf<RasterRenderResult?>(RasterBitmapCache.get(bytes)) }
    LaunchedEffect(bytes) {
        if (result == null) {
            val decoded = withContext(Dispatchers.Default) { decodeRasterBitmap(bytes) }
            if (decoded is RasterRenderResult.Success) RasterBitmapCache.put(bytes, decoded)
            result = decoded
        }
    }
    val captionText = remember(caption, alt) { imageCaptionText(caption, alt) }
    when (val current = result) {
        null -> ImageLoadingPlaceholder(modifier = modifier, height = 120.dp)
        is RasterRenderResult.Failure -> ImageFailureText(
            modifier = modifier,
            message = if (alt.isNotBlank()) "无法显示的图片：$alt" else "无法显示的图片"
        )
        is RasterRenderResult.Success -> {
            var zoomVisible by remember(current.bitmap) { mutableStateOf(false) }
            val bitmap = current.bitmap
            Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val displayDensity = LocalDensity.current
                    val containerMaxPx = with(displayDensity) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
                    val naturalWidthPx = bitmap.width.coerceAtLeast(1)
                    val preferredPx = if (widthHintDp != null) {
                        with(displayDensity) { widthHintDp.dp.toPx() }.roundToInt().coerceIn(1, containerMaxPx)
                    } else if (naturalWidthPx >= 200) {
                        containerMaxPx
                    } else {
                        minOf(naturalWidthPx, containerMaxPx)
                    }
                    val screenLimitPx = with(displayDensity) { (LocalConfiguration.current.screenHeightDp * 0.7f).dp.toPx() }
                    val hintHeightPx = heightHintDp?.let { with(displayDensity) { it.dp.toPx() } } ?: Float.MAX_VALUE
                    val maxHeightPx = minOf(screenLimitPx, hintHeightPx)
                    val aspect = bitmap.height.toFloat() / naturalWidthPx.toFloat()
                    val heightLimitedPx = if (aspect > 0f) (maxHeightPx / aspect).roundToInt().coerceAtLeast(1) else preferredPx
                    val displayPx = minOf(preferredPx, heightLimitedPx).coerceAtLeast(1)
                    val displayWidthDp = with(displayDensity) { displayPx.toDp() }
                    val displayHeightDp = displayWidthDp * aspect
                    if (ImageDataSupport.isAnimatedCandidate(mimeType) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        // API 28+：GIF / 动画 WebP 走 AnimatedImageDrawable；创建失败内部回退首帧位图
                        MarkdownAnimatedImage(
                            bytes = bytes,
                            fallback = bitmap,
                            widthDp = displayWidthDp,
                            heightDp = displayHeightDp,
                            description = alt.ifBlank { "图片" },
                            modifier = Modifier.clickable { zoomVisible = true }
                        )
                    } else {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = alt.ifBlank { "图片" },
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .width(displayWidthDp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { zoomVisible = true }
                        )
                    }
                }
                if (captionText.isNotEmpty()) ImageCaption(captionText)
            }
            if (zoomVisible) {
                ImageZoomDialog(
                    bitmap = current.bitmap,
                    description = alt.ifBlank { captionText }.ifBlank { "图片" },
                    onDismiss = { zoomVisible = false }
                )
            }
        }
    }
}

/**
 * 动图渲染（API 28+）：用 [android.graphics.ImageDecoder] 把 GIF / 动画 WebP 解码成
 * [AnimatedImageDrawable]，交给 ImageView 播放；离开组合时 [onRelease] 停止动画省电。
 * 解码失败或不是动画时回退首帧位图（[fallback]）。
 */
@Composable
private fun MarkdownAnimatedImage(
    bytes: ByteArray,
    fallback: android.graphics.Bitmap,
    widthDp: Dp,
    heightDp: Dp,
    description: String,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { context ->
            android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                contentDescription = description
                val animated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) createAnimatedDrawable(bytes) else null
                if (animated != null) {
                    setImageDrawable(animated)
                    tag = animated
                } else {
                    setImageBitmap(fallback)
                }
            }
        },
        modifier = modifier.width(widthDp).height(heightDp).clip(RoundedCornerShape(6.dp)),
        onRelease = { view ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (view.tag as? android.graphics.drawable.AnimatedImageDrawable)?.stop()
            }
        }
    )
}

/** API 28+：GIF / 动画 WebP → 循环播放的 AnimatedImageDrawable；失败或单帧图片返回 null。 */
@RequiresApi(Build.VERSION_CODES.P)
private fun createAnimatedDrawable(bytes: ByteArray): android.graphics.drawable.AnimatedImageDrawable? {
    return try {
        val source = android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        val drawable = android.graphics.ImageDecoder.decodeDrawable(source)
        if (drawable is android.graphics.drawable.AnimatedImageDrawable) {
            drawable.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
            drawable.start()
            drawable
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }
}

/** 图注文字：优先 Markdown title / HTML title，空则回退 alt；过长截断到 120 字（UI 再按 2 行省略）。 */
private fun imageCaptionText(caption: String, alt: String): String =
    caption.trim().ifBlank { alt.trim() }.take(120)

@Composable
private fun ImageCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 5.dp)
    )
}

@Composable
private fun ImageLoadingPlaceholder(modifier: Modifier, height: Dp) {
    Box(modifier = modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun ImageFailureText(modifier: Modifier, message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp)
    )
}

/**
 * 图片全屏查看（SVG 渲染结果与内嵌位图共用）：黑色背景、Fit 居中；
 * - 双指缩放（1×–6×）+ 放大后拖动平移：transformable 增量 + [panZoomOffset]，每帧按 Fit 基准钳制
 *   （[zoomPanLimit] / [clampZoomOffset]），不会把图片拖出边界；
 * - 双击：以双击点为锚点 1× ↔ 2.5×（[focalZoomOffset]，锚点下方内容不动），220ms 动画过渡；
 * - 外层 clipToBounds 防止放大后盖住其它内容；轻点、「✕」或返回键关闭。
 */
@Composable
private fun ImageZoomDialog(
    bitmap: android.graphics.Bitmap,
    description: String,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var containerSize by remember { mutableStateOf(IntSize.Zero) }
        var animJob by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()
        val imageWidth = bitmap.width.toFloat().coerceAtLeast(1f)
        val imageHeight = bitmap.height.toFloat().coerceAtLeast(1f)

        fun clampOffset(x: Float, y: Float, forScale: Float): Offset {
            val limit = zoomPanLimit(
                containerWidth = containerSize.width.toFloat(),
                containerHeight = containerSize.height.toFloat(),
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                scale = forScale
            )
            val clamped = clampZoomOffset(x, y, limit)
            return Offset(clamped.x, clamped.y)
        }

        val transformState = rememberTransformableState { zoomChange, panChange, _ ->
            animJob?.cancel()
            val newScale = (scale * zoomChange).coerceIn(1f, 6f)
            val next = panZoomOffset(offset.x, offset.y, panChange.x, panChange.y, scale, newScale)
            val clamped = clampOffset(next.x, next.y, newScale)
            scale = newScale
            offset = if (newScale <= 1f) Offset.Zero else clamped
        }

        // 容器尺寸变化（旋转 / 分屏）时重新钳制，避免放大后的偏移越界
        LaunchedEffect(containerSize) {
            offset = if (scale > 1f) clampOffset(offset.x, offset.y, scale) else Offset.Zero
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .onSizeChanged { containerSize = it }
                .clipToBounds()
                .transformable(state = transformState)
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { tap ->
                                animJob?.cancel()
                                val targetScale = if (scale > 1.05f) 1f else 2.5f
                                val targetOffset: Offset = if (targetScale <= 1f) {
                                    Offset.Zero
                                } else {
                                    // 以双击点（相对容器中心的坐标）为锚点缩放
                                    val pivotX = tap.x - containerSize.width / 2f
                                    val pivotY = tap.y - containerSize.height / 2f
                                    val next = focalZoomOffset(offset.x, offset.y, pivotX, pivotY, scale, targetScale)
                                    clampOffset(next.x, next.y, targetScale)
                                }
                                val startScale = scale
                                val startOffset = offset
                                animJob = scope.launch {
                                    animate(
                                        initialValue = 0f,
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                    ) { fraction, _ ->
                                        scale = startScale + (targetScale - startScale) * fraction
                                        offset = Offset(
                                            startOffset.x + (targetOffset.x - startOffset.x) * fraction,
                                            startOffset.y + (targetOffset.y - startOffset.y) * fraction
                                        )
                                    }
                                }
                            },
                            onTap = { onDismiss() }
                        )
                    }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text("✕", color = Color.White, fontSize = 18.sp)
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
    // 两份样式同样用 remember 缓存（旧实现注释写着「只构造一次」，实际每次重组都在 copy）。
    val tableBaseStyle = bodyStyle()
    val tableCellStyle = remember(tableBaseStyle) {
        tableBaseStyle.copy(fontSize = 16.sp, lineHeight = 27.sp)
    }
    val tableHeaderStyle = remember(tableCellStyle) {
        tableCellStyle.copy(fontWeight = FontWeight.SemiBold)
    }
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
    // 正文搜索高亮：在展示文本上叠加命中背景色；当前命中使用更醒目的强调色。
    // ==高亮== 的底纹复用同一套配色（普通命中色），在深浅主题下都清晰可读。
    val highlightColors = searchHighlightColors()
    val inline = remember(source, linkColor, parseFormatting, highlightColors) {
        if (parseFormatting) parseMarkdownInline(source, linkColor, highlightColors.first) else rawInlineContent(source)
    }
    val textLayout = remember(source, inline.text) { AtomicReference<TextLayoutResult?>(null) }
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
                val content = sourceTextOf(codeLines)
                if (MathNotation.isMathFenceLanguage(language)) {
                    // ```math / ```latex / ```tex / ```katex 围栏：按独立公式排版
                    if (!content.text.isBlank()) blocks += MarkdownBlock.Math(content)
                } else {
                    blocks += MarkdownBlock.Code(language, content, blockStart)
                }
                continue
            }
            // $$…$$ 与 \[…\] 独立公式块（可跨多行）：必须在段落 / 标题等块级规则之前判断
            val displayMath = readDisplayMathBlock(lines, index)
            if (displayMath != null) {
                blocks += MarkdownBlock.Math(displayMath.first)
                index = displayMath.second
                continue
            }
            // 独占一行的内嵌图片：`![alt](data:image/…)`、`<img src="data:image/…">`、`![alt](https://…)`
            // SVG data URI 走矢量渲染；PNG / JPEG / WebP / GIF / BMP data URI 走位图渲染；http(s) 显示为图片链接卡片。
            val parsedImage = ImageDataSupport.parseImageBlockLine(line.text)
            when (parsedImage) {
                is ImageDataSupport.ParsedImage.Svg -> {
                    blocks += MarkdownBlock.InlineSvg(
                        svg = parsedImage.svg,
                        alt = locateAltSourceText(line, parsedImage.alt, altSearchStart(line.text)),
                        startOffset = line.startOffset,
                        caption = parsedImage.title,
                        widthHintDp = parsedImage.widthDp,
                        heightHintDp = parsedImage.heightDp
                    )
                    index++
                    continue
                }
                is ImageDataSupport.ParsedImage.Raster -> {
                    blocks += MarkdownBlock.RasterImage(
                        mimeType = parsedImage.mimeType,
                        bytes = parsedImage.bytes,
                        alt = locateAltSourceText(line, parsedImage.alt, altSearchStart(line.text)),
                        startOffset = line.startOffset,
                        caption = parsedImage.title,
                        widthHintDp = parsedImage.widthDp,
                        heightHintDp = parsedImage.heightDp
                    )
                    index++
                    continue
                }
                is ImageDataSupport.ParsedImage.Remote -> {
                    // 远程图片卡片：alt 为空时用 title 充当卡片标题
                    blocks += MarkdownBlock.Image(parsedImage.alt.ifBlank { parsedImage.title }, parsedImage.url, line.startOffset)
                    index++
                    continue
                }
                is ImageDataSupport.ParsedImage.Invalid -> {
                    // 校验失败（超限 / 编码损坏 / 不支持的格式 / SVG 缺根元素）：按普通段落展示原文，便于用户修正
                    blocks += MarkdownBlock.Paragraph(line.asSourceText())
                    index++
                    continue
                }
                ImageDataSupport.ParsedImage.None -> Unit
            }
            // 原文粘贴的 `<svg>…</svg>` 块；未闭合时不打断段落逻辑（按普通段落处理）
            if (SvgSupport.RawSvgStartPattern.containsMatchIn(line.text)) {
                val endIndex = SvgSupport.rawSvgEndLine({ lines[it].text }, index, lines.size)
                if (endIndex != null) {
                    val svgText = (index..endIndex).joinToString("\n") { lines[it].text }
                    when (val result = SvgSupport.validateSvg(svgText, "")) {
                        is SvgParseResult.Success ->
                            blocks += MarkdownBlock.InlineSvg(result.svg, SourceText("", IntArray(0)), line.startOffset)
                        is SvgParseResult.Invalid ->
                            blocks += MarkdownBlock.Paragraph(sourceTextOf(lines.subList(index, endIndex + 1)))
                    }
                    index = endIndex + 1
                    continue
                }
            }
            // 独占一行的图片 ![alt](url)：独立成块，显示为图片链接卡片
            val standaloneImage = parseStandaloneImageLine(line.text)
            if (standaloneImage != null) {
                blocks += MarkdownBlock.Image(standaloneImage.alt, standaloneImage.url, line.startOffset)
                index++
                continue
            }
            val heading = MarkdownHeadingPattern.matchEntire(line.text)
            if (heading != null) {
                val contentRange = heading.groups[2]?.range
                val contentStart = contentRange?.first ?: line.text.length
                val rawContent = heading.groupValues[2]
                // 去掉 ATX 标题尾部可选的闭合 #（"## 标题 ##" → "标题"）
                val keepLength = headingContentLength(rawContent)
                val headingText = if (keepLength == rawContent.length) {
                    line.asSourceText(contentStart)
                } else {
                    SourceLine(
                        line.text.substring(contentStart, contentStart + keepLength),
                        line.startOffset + contentStart,
                        line.startOffset + contentStart + keepLength
                    ).asSourceText(0)
                }
                blocks += MarkdownBlock.Heading(heading.groupValues[1].length, headingText)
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
                val quoteLines = mutableListOf<QuoteLine>()
                while (index < lines.size) {
                    val firstMatch = QuotePrefixPattern.find(lines[index].text) ?: break
                    var depth = 1
                    var textStart = firstMatch.range.last + 1
                    // 继续剥离连续的 "> " 前缀得到嵌套深度（">>"、"> >" 都算 2 层）
                    while (true) {
                        val remainder = lines[index].text.substring(textStart)
                        val nested = QuotePrefixPattern.find(remainder) ?: break
                        depth++
                        textStart += nested.range.last + 1
                    }
                    quoteLines += QuoteLine(depth = depth.coerceAtMost(4), text = lines[index].asSourceText(textStart))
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
                    val isOrdered = rawMarker.endsWith('.')
                    // 无序列表条目若以 [ ] / [x] / [X] 开头则是任务清单：只显示复选框，正文去掉标记
                    val taskMarker = if (isOrdered) null else parseTaskListMarker(listMatch.groupValues[3])
                    val textStart = contentStart + (taskMarker?.contentOffset ?: 0)
                    items += MarkdownListItem(
                        marker = if (isOrdered) rawMarker else "•",
                        depth = (listMatch.groupValues[1].length / 2).coerceAtMost(5),
                        text = lines[index].asSourceText(textStart),
                        task = taskMarker?.checked
                    )
                    index++
                }
                blocks += MarkdownBlock.ListBlock(items)
                continue
            }

            val paragraphLines = mutableListOf<SourceLine>()
            // 段落收集：遇到空行 / 其它块起始 / Setext 下划线（且已有段落文本）时结束
            while (index < lines.size && !lines[index].text.isBlank() && !startsSpecialBlock(lines, index) &&
                (paragraphLines.isEmpty() || setextHeadingLevel(lines[index].text) == 0)
            ) {
                paragraphLines += lines[index]
                index++
            }
            if (paragraphLines.isNotEmpty()) {
                // Setext 标题：段落文本 + 紧跟的 ===（一级）或 ---（二级）下划线
                val setextLevel = if (index < lines.size) setextHeadingLevel(lines[index].text) else 0
                if (setextLevel != 0) {
                    index++
                    blocks += MarkdownBlock.Heading(setextLevel, sourceTextOf(paragraphLines))
                } else {
                    blocks += MarkdownBlock.Paragraph(sourceTextOf(paragraphLines))
                }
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

/**
 * 读取从 [startIndex] 行开始的独立公式块（$$…$$ 或 \[…\]），返回公式源码与下一行下标；
 * 不是独立公式（没有成对闭合符、内容为空）时返回 null，交给段落规则按普通文本处理。
 * 支持单行与跨行两种写法，最多向后扫描 400 行，避免未闭合的 `$$` 吞掉整篇笔记。
 */
private fun readDisplayMathBlock(lines: List<SourceLine>, startIndex: Int): Pair<SourceText, Int>? {
    val first = lines[startIndex]
    val trimmedStart = first.text.trimStart()
    val open: String
    val close: String
    when {
        trimmedStart.startsWith("$$") -> {
            open = "$$"
            close = "$$"
        }
        trimmedStart.startsWith("\\[") -> {
            open = "\\["
            close = "\\]"
        }
        else -> return null
    }
    if (trimmedStart == open + close) return null
    val lead = first.text.length - trimmedStart.length
    val contentStart = lead + open.length
    val trimmedEnd = first.text.trimEnd()
    // 单行：同一行以闭合符结尾（允许闭合符后还有空白）
    if (trimmedEnd.endsWith(close) && trimmedEnd.length - close.length > contentStart) {
        val end = trimmedEnd.length - close.length
        val content = SourceLine(first.text.substring(contentStart, end), first.startOffset + contentStart, first.startOffset + end)
        val text = sourceTextOf(listOf(content))
        return if (text.text.isBlank()) null else text to (startIndex + 1)
    }
    val parts = mutableListOf<SourceLine>()
    val firstRest = first.text.substring(contentStart)
    if (firstRest.isNotBlank()) {
        parts += SourceLine(firstRest, first.startOffset + contentStart, first.startOffset + contentStart + firstRest.length)
    }
    var cursor = startIndex + 1
    var scanned = 0
    var found = false
    var nextIndex = startIndex + 1
    while (cursor < lines.size && scanned < 400) {
        val line = lines[cursor]
        val lineTrimmedEnd = line.text.trimEnd()
        if (lineTrimmedEnd.endsWith(close)) {
            val closePos = lineTrimmedEnd.length - close.length
            if (closePos > 0) {
                val text = lineTrimmedEnd.substring(0, closePos)
                if (text.isNotBlank()) {
                    parts += SourceLine(text, line.startOffset, line.startOffset + text.length)
                }
            }
            found = true
            nextIndex = cursor + 1
            break
        }
        parts += line
        cursor++
        scanned++
    }
    if (!found) return null
    val text = sourceTextOf(parts)
    return if (text.text.isBlank()) null else text to nextIndex
}

private fun isTableStart(lines: List<SourceLine>, index: Int): Boolean =
    index + 1 < lines.size && isTableRow(lines[index]) && parseTableAlignments(lines[index + 1]).isNotEmpty()

private fun isTableRow(line: SourceLine): Boolean = splitTableRow(line).size >= 2

private fun startsSpecialBlock(lines: List<SourceLine>, index: Int): Boolean {
    val text = lines[index].text
    return isFence(text) ||
        MathNotation.isDisplayMathStart(text.trim()) ||
        parseStandaloneImageLine(text) != null ||
        // 图片行（SVG / 位图 data URI / <img> 标签）与 `<svg` 起始行都打断段落收集；
        // 未闭合的 svg 块、校验失败的图片行在主循环里按单行段落回退
        ImageDataSupport.looksLikeImageBlockLine(text) ||
        SvgSupport.RawSvgStartPattern.containsMatchIn(text) ||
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
private fun parseMarkdownInline(
    source: SourceText,
    linkColor: Color,
    highlightColor: Color = DefaultMarkdownHighlightColor
): InlineContent {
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
        fun mathSpanStyle(style: MathTextStyle): SpanStyle = when (style) {
            MathTextStyle.ITALIC -> SpanStyle(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic)
            MathTextStyle.UPRIGHT -> SpanStyle(fontFamily = FontFamily.Serif)
            MathTextStyle.BOLD -> SpanStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
            MathTextStyle.MONO -> SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9f.em)
            // \text{…}：沿用正文字体（中文走内置 Noto Sans SC）
            MathTextStyle.TEXT -> SpanStyle()
        }

        // 行内公式：解析成 AST 后线性化为 Unicode 文本（分式 a/b、根式 √x、上下标 x² 等），
        // 按 run 分别套用 Serif 斜体 / 正体，保持段落行高与断行不变。
        fun appendMathSpan(latex: String, latexSourceStart: Int) {
            val node = runCatching { MathLatexParser.parse(latex) }.getOrNull()
            if (node == null) {
                builder.append(latex)
                repeat(latex.length) { sourceOffsets += source.sourceOffsetAt(latexSourceStart) }
                return
            }
            val runs = MathLinearizer.toRuns(node)
            runs.forEach { run ->
                builder.pushStyle(mathSpanStyle(run.style))
                builder.append(run.text)
                builder.pop()
                repeat(run.text.length) { sourceOffsets += source.sourceOffsetAt(latexSourceStart) }
            }
        }

        var cursor = start
        while (cursor < endExclusive) {
            val current = value[cursor]
            // LaTeX 行内分隔符 \( … \) 与 \[ … \]：必须先于通用反斜杠转义判断，
            // 否则 "\(" 会被当成被转义的普通括号。
            if (current == '\\' && cursor + 1 < endExclusive) {
                val next = value[cursor + 1]
                if (next == '(' || next == '[') {
                    val closeToken = if (next == '(') "\\)" else "\\]"
                    val closeIndex = value.indexOf(closeToken, cursor + 2)
                    if (closeIndex > cursor + 2 && closeIndex < endExclusive) {
                        val latex = value.substring(cursor + 2, closeIndex)
                        if (latex.isNotBlank()) {
                            appendMathSpan(latex, cursor + 2)
                            cursor = closeIndex + 2
                            continue
                        }
                    }
                }
                if (next in "\\`*_[]()|~$") {
                    appendRaw(cursor + 1)
                    cursor += 2
                    continue
                }
            }
            // 美元分隔符：$$…$$ 与收紧边界的 $…$（避免把价格写法当公式）
            if (current == '$') {
                if (cursor + 1 < endExclusive && value[cursor + 1] == '$') {
                    val closeIndex = value.indexOf("$$", cursor + 2)
                    if (closeIndex > cursor + 2 && closeIndex < endExclusive) {
                        val latex = value.substring(cursor + 2, closeIndex)
                        if (latex.isNotBlank()) {
                            appendMathSpan(latex, cursor + 2)
                            cursor = closeIndex + 2
                            continue
                        }
                    }
                } else if (MathNotation.canOpenInlineDollar(value, cursor, endExclusive)) {
                    val closeIndex = MathNotation.findInlineDollarClose(value, cursor + 1, endExclusive)
                    if (closeIndex > cursor + 1) {
                        val latex = value.substring(cursor + 1, closeIndex)
                        if (MathNotation.looksLikeMathContent(latex)) {
                            appendMathSpan(latex, cursor + 1)
                            cursor = closeIndex + 1
                            continue
                        }
                    }
                }
            }
            // 行内图片 ![alt](url)：
            // - http(s) 图片按链接展示替代文字（空 alt 显示「图片」），点击打开原图地址；
            // - data:image/… 内嵌图片只有独占整行时才会真正渲染（块级），行内时只显示 alt 文字，
            //   既不露出 base64 / data URI 原文，也不生成点不开的链接。
            if (current == '!') {
                val imageLink = MarkdownImagePattern.matchAt(value, cursor)
                if (imageLink != null && imageLink.range.last < endExclusive) {
                    val altRange = imageLink.groups[1]?.range
                    val url = imageLink.groupValues[2]
                    val altStart = altRange?.first ?: 0
                    val altEnd = (altRange?.last ?: -1) + 1
                    val appendAlt: () -> Unit = {
                        if (altRange != null && altStart <= altRange.last) {
                            appendRange(altStart, altEnd)
                        } else {
                            builder.append("图片")
                            sourceOffsets += source.sourceOffsetAt(cursor)
                        }
                    }
                    if (url.startsWith("data:", ignoreCase = true)) {
                        // 行内 data 图片：只显示 alt 文字
                        appendAlt()
                    } else {
                        val displayStart = builder.length
                        builder.pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                        appendAlt()
                        builder.pop()
                        links += InlineLink(displayStart, builder.length, url)
                    }
                    cursor = imageLink.range.last + 1
                    continue
                }
            }
            // 尖括号：<img> 行内标签、<u>下划线</u> 与 <https://…> 自动链接（其它 < 原样输出）
            if (current == '<' && cursor + 1 < endExclusive) {
                // 行内 HTML <img …>：只展示 alt（空则「图片」），src 为 http(s) 时可点击打开；
                // data URI 图片只有独占整行才渲染成图片（块级），行内不展开 base64。
                if (value.startsWith("<img", cursor, ignoreCase = true)) {
                    val afterName = cursor + 4
                    val nextChar = if (afterName < endExclusive) value[afterName] else '\u0000'
                    if (nextChar == '\u0000' || nextChar.isWhitespace() || nextChar == '>' || nextChar == '/') {
                        val close = value.indexOf('>', afterName)
                        if (close in afterName until endExclusive) {
                            val attributes = ImageDataSupport.parseHtmlAttributes(value.substring(afterName, close))
                            val label = attributes["alt"].orEmpty().ifBlank { "图片" }
                            val src = attributes["src"]?.trim().orEmpty()
                            val isRemote = src.startsWith("http://", ignoreCase = true) || src.startsWith("https://", ignoreCase = true)
                            if (isRemote) {
                                val displayStart = builder.length
                                builder.pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                                builder.append(label)
                                repeat(label.length) { sourceOffsets += source.sourceOffsetAt(cursor) }
                                builder.pop()
                                links += InlineLink(displayStart, builder.length, src)
                            } else {
                                builder.append(label)
                                repeat(label.length) { sourceOffsets += source.sourceOffsetAt(cursor) }
                            }
                            cursor = close + 1
                            continue
                        }
                    }
                }
                if (value.startsWith("<u>", cursor)) {
                    val closeIndex = findUnderlineClose(value, cursor + 3, endExclusive)
                    if (closeIndex > 0) {
                        builder.pushStyle(SpanStyle(textDecoration = TextDecoration.Underline))
                        appendRange(cursor + 3, closeIndex)
                        builder.pop()
                        cursor = closeIndex + 4
                        continue
                    }
                }
                val autolinkEnd = findAngleAutolinkEnd(value, cursor, endExclusive)
                if (autolinkEnd > 0) {
                    val url = value.substring(cursor + 1, autolinkEnd)
                    val displayStart = builder.length
                    builder.pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    for (index in cursor + 1 until autolinkEnd) appendRaw(index)
                    builder.pop()
                    links += InlineLink(displayStart, builder.length, url)
                    cursor = autolinkEnd + 1
                    continue
                }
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
            // 行内高亮 ==文本==：开标记后不能紧跟空白，闭标记前不能是空白（"a == b" 不触发）
            if (current == '=' && cursor + 1 < endExclusive && value[cursor + 1] == '=' &&
                cursor + 2 < endExclusive && !value[cursor + 2].isWhitespace()
            ) {
                val closeIndex = findHighlightClose(value, cursor + 2, endExclusive)
                if (closeIndex > cursor + 2) {
                    builder.pushStyle(SpanStyle(background = highlightColor))
                    appendRange(cursor + 2, closeIndex)
                    builder.pop()
                    cursor = closeIndex + 2
                    continue
                }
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

/**
 * 纯文本笔记中若包含公式（`$…$`、`$$…$$`、`\(…\)`、`\[…\]` 或 ```math 围栏），
 * 预览时也应使用 Markdown 渲染器。识别规则见 [MathNotation]，单个 `$` 会收紧边界，
 * 避免把「价格 $5，售价 $6」这类写法误判为公式。
 */
internal fun containsMathFormula(text: String): Boolean = MathNotation.containsMath(text)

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
    is MarkdownBlock.Quote -> block.lines.map { it.text }
    is MarkdownBlock.ListBlock -> block.items.map { it.text }
    is MarkdownBlock.Code -> listOf(block.content)
    // 公式块不参与正文搜索：命中区间基于「渲染后的展示文本」，而公式的展示文本是排版结果，
    // 不是字符串；返回空段落后整块不产生命中，也不影响其它块的搜索计数。
    is MarkdownBlock.Math -> emptyList()
    is MarkdownBlock.Image -> emptyList()
    // SVG / 位图块只把 alt 段作为搜索展示文本，图片数据本身不进入搜索索引
    is MarkdownBlock.InlineSvg -> listOf(block.alt)
    is MarkdownBlock.RasterImage -> listOf(block.alt)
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
    if (block is MarkdownBlock.Code || block is MarkdownBlock.Math || block is MarkdownBlock.Image) {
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

fun markdownToPlainText(markdown: String): String = SvgSupport.linearizeSvgImageLinesForPreview(
    ImageDataSupport.linearizeDataImageLinesForPreview(MathNotation.linearizeDisplayMathForPreview(markdown))
)
    .lineSequence()
    .joinToString(" ") { line ->
        // 任务清单先去掉 [ ] / [x] 标记，再按普通行清洗
        stripTaskMarkerForPreview(line.replace(ListPreviewLinePrefixPattern, ""))
            .replace(MarkdownLinkPattern, "${'$'}1")
            .replace(PlainTextStrongPattern, "${'$'}1")
            .replace(ListPreviewStrikePattern, "${'$'}1")
            .replace(ListPreviewCodePattern, "${'$'}1")
            .replace(ListPreviewEmphasisPattern, "${'$'}1")
    }
    .replace(ListPreviewWhitespacePattern, " ")
    .trim()

fun markdownToListPreview(markdown: String): String {
    // 独立公式（$$…$$、\[…\]、```math）先线性化成 Unicode 文本，再逐行做行内清洗；
    // 行内公式仍由行内解析器按 Unicode 线性化结果输出。公式块不参与列表摘要的表格 / 列表识别。
    // SVG data URI 图片行替换为 alt 文字，避免摘要里露出长串 base64 / 百分号编码
    val prepared = SvgSupport.linearizeSvgImageLinesForPreview(
        ImageDataSupport.linearizeDataImageLinesForPreview(MathNotation.linearizeDisplayMathForPreview(markdown))
    )
    return buildListPreview(prepared) { line ->
        if (isMarkdownTableSeparatorLine(line)) {
            // 表格分隔行（|---|---|、|:--:|--:|）只是语法标记，摘要里整行剔除。
            ""
        } else {
            markdownInlineDisplayText(
                stripTaskMarkerForPreview(
                    markdownTableLineToPreview(line)
                        .replace(ListPreviewLinePrefixPattern, "")
                )
            )
        }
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
