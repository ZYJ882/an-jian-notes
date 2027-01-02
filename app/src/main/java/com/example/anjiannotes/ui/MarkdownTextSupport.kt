package com.example.anjiannotes.ui

/**
 * Markdown 文本格式识别的纯函数辅助（不依赖 Compose / Android，可在 JVM 单测）。
 *
 * 覆盖 v2.25.0 新增的文本格式：任务清单 `- [ ]` / `- [x]`、Setext 标题下划线、
 * ATX 标题尾部可选的闭合 `#`、行内高亮 `==文本==`、下划线 `<u>文本</u>`、
 * 尖括号自动链接 `<https://…>`、独占一行的图片 `![alt](url)`，以及列表摘要里
 * 去掉任务标记的清洗规则。
 */

/** 任务清单标记解析结果：[checked] 是否勾选，[contentOffset] 为标记之后正文在条目内容里的起点。 */
internal data class TaskListMarker(val checked: Boolean, val contentOffset: Int)

/**
 * 解析任务清单标记：内容以 `[ ]` / `[x]` / `[X]` 开头，且后面紧跟空白或结束。
 * 返回标记状态与正文起点（跳过标记后的空白）；不是任务标记返回 null。
 */
internal fun parseTaskListMarker(content: String): TaskListMarker? {
    if (content.length < 3 || content[0] != '[' || content[2] != ']') return null
    val state = content[1]
    if (state != ' ' && state != 'x' && state != 'X') return null
    if (content.length > 3 && !content[3].isWhitespace()) return null
    var offset = 3
    while (offset < content.length && content[offset].isWhitespace()) offset++
    return TaskListMarker(checked = state != ' ', contentOffset = offset)
}

/**
 * Setext 标题下划线：整行只由 `=`（一级）或两个及以上 `-`（二级）组成（允许首尾空白）。
 * 返回 1 / 2；不是下划线返回 0。单个 `-` 视为空列表项，不当作二级标题。
 */
internal fun setextHeadingLevel(line: String): Int {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return 0
    if (trimmed.all { it == '=' }) return 1
    if (trimmed.length >= 2 && trimmed.all { it == '-' }) return 2
    return 0
}

/**
 * ATX 标题内容的有效长度：去掉尾部空白与可选的闭合 `#` 序列（`## 标题 ##` → `标题`）。
 * 闭合 `#` 前必须是空白（或整个内容全是 `#`），与 CommonMark 的规则一致。
 */
internal fun headingContentLength(rawContent: String): Int {
    var end = rawContent.length
    while (end > 0 && rawContent[end - 1].isWhitespace()) end--
    var hashStart = end
    while (hashStart > 0 && rawContent[hashStart - 1] == '#') hashStart--
    if (hashStart < end && (hashStart == 0 || rawContent[hashStart - 1].isWhitespace())) {
        end = hashStart
        while (end > 0 && rawContent[end - 1].isWhitespace()) end--
    }
    return end
}

/**
 * 行内高亮 `==文本==` 的闭合位置：从 [from]（开标记之后）起找第一个未被转义的 `==`，
 * 且其前一个字符不能是空白（`a == b` 这种带空格的写法不算高亮）。找不到返回 -1。
 */
internal fun findHighlightClose(text: String, from: Int, endExclusive: Int): Int {
    var index = from
    while (index + 1 < endExclusive) {
        val c = text[index]
        if (c == '\\') {
            index += 2
            continue
        }
        if (c == '=' && text[index + 1] == '=') {
            if (index > from && !text[index - 1].isWhitespace()) return index
        }
        index++
    }
    return -1
}

/**
 * 尖括号自动链接 `<https://…>` / `<mailto:…>`：返回闭合 `>` 的下标；不是自动链接返回 -1。
 */
internal fun findAngleAutolinkEnd(text: String, start: Int, endExclusive: Int): Int {
    if (start >= endExclusive || text[start] != '<') return -1
    var index = start + 1
    while (index < endExclusive) {
        val c = text[index]
        if (c == '>') {
            if (index == start + 1) return -1
            val content = text.substring(start + 1, index)
            val looksLikeLink = content.startsWith("http://") || content.startsWith("https://") || content.startsWith("mailto:")
            return if (looksLikeLink && content.none { it.isWhitespace() || it == '<' }) index else -1
        }
        if (c.isWhitespace() || c == '<') return -1
        index++
    }
    return -1
}

/** `<u>文本</u>` 的闭合标签起始位置：从 [from]（`<u>` 之后）起找 `</u>`；找不到返回 -1。 */
internal fun findUnderlineClose(text: String, from: Int, endExclusive: Int): Int {
    val close = text.indexOf("</u>", from)
    return if (close in (from + 1) until endExclusive) close else -1
}

internal data class MarkdownImageLink(val alt: String, val url: String)

private val StandaloneImagePattern = Regex("""^!\[([^\]]*)]\((https?://[^\s)]+)\)$""")

/** 独占一行的图片语法 `![alt](url)`；整行必须只有图片（允许首尾空白）。 */
internal fun parseStandaloneImageLine(trimmedLine: String): MarkdownImageLink? {
    val match = StandaloneImagePattern.matchEntire(trimmedLine.trim()) ?: return null
    return MarkdownImageLink(alt = match.groupValues[1], url = match.groupValues[2])
}

private val PreviewTaskMarkerPattern = Regex("""^\[[ xX]]\s+""")

/** 列表摘要 / 纯文本导出：去掉行首的任务清单标记（`[ ] ` / `[x] `），只留正文。 */
internal fun stripTaskMarkerForPreview(line: String): String = line.replace(PreviewTaskMarkerPattern, "")
