package com.example.anjiannotes.ui

import java.util.Base64

/**
 * 内联 SVG 渲染的支持层（合并自用户提供的 v2.23.0「图片渲染」实现，并做了修复与加固）。
 *
 * 识别、解码与安全校验全部是纯函数（JVM 单元测试可直接覆盖）；
 * 真正调用 AndroidSVG 渲染的部分隔离在 [Markdown.kt] 的 UI 层。
 *
 * 渲染范围刻意收窄为「笔记内自包含的 SVG」：
 * - `![描述](data:image/svg+xml,...)` 独占整行的图片语法；
 * - 直接粘贴的 `<svg>…</svg>` 文本块。
 * 远程 http(s) SVG 与本地文件路径不在支持范围内（离线优先、不引入网络图片管线）。
 */
internal object SvgSupport {

    /** 单个内联 SVG 的原文上限（512 KB）：超出按普通文本展示，防止异常载荷拖慢预览。 */
    const val MAX_SVG_TEXT_LENGTH: Int = 512 * 1024

    /**
     * data URI 原文长度上限：百分号编码最坏会把 1 字节放大到 3 个字符，
     * 这里先按编码前体积的 3 倍做准入，避免超长载荷先解码 / 先做 base64 解码再被拒绝。
     */
    const val MAX_SVG_URI_LENGTH: Int = MAX_SVG_TEXT_LENGTH * 3 + 256

    /** 单边渲染位图的像素上限：宽高超出的等比缩到上限内（宽、高同时受此约束）。 */
    const val MAX_SVG_RENDER_PIXELS: Int = 2048

    /** 独占整行的 SVG data URI 图片：前导至多 3 个空格、alt 不含 ']'、URI 不含 ')'。 */
    internal val SvgImageLinePattern = Regex(
        pattern = """^\s{0,3}!\[([^\]]*)\]\((data:image/svg\+xml[^)]*)\)\s*$""",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /** 原文粘贴 SVG 块的起始行：`<svg` 后跟空白、'>'、'/' 或行尾即 `<svg>`。 */
    internal val RawSvgStartPattern = Regex(
        pattern = """^\s{0,3}<svg(?:[\s>/]|$)""",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    internal const val SVG_CLOSE_TAG: String = "</svg"

    /**
     * SVG 根元素校验：允许 BOM、XML 声明、前置注释与 DOCTYPE，之后必须紧跟 `<svg` 根元素。
     * 旧实现只做 `contains("<svg")`，`<html><svg…` 这类包裹文本也会被放行到渲染层才失败。
     */
    private val SvgRootPattern = Regex(
        pattern = """^\uFEFF?\s*(?:<\?xml[\s\S]*?\?>\s*)?(?:<!--[\s\S]*?-->\s*|<!DOCTYPE[^>]*>\s*)*<svg(?:[\s>/]|$)""",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /**
     * 解析图片语法中的 data URI。
     * 支持 `data:image/svg+xml,`、`;charset=utf-8,` 与 `;base64,` 变体；
     * 校验失败返回 [SvgParseResult.Invalid]，调用方回退为普通文本展示。
     */
    internal fun parseSvgImageUri(uri: String, alt: String): SvgParseResult {
        if (!uri.startsWith("data:image/svg+xml", ignoreCase = true)) {
            return SvgParseResult.Invalid("不是 SVG data URI")
        }
        // 先看编码后的长度：超限载荷在解码前就拒绝，避免无谓的内存峰值
        if (uri.length > MAX_SVG_URI_LENGTH) return SvgParseResult.Invalid("SVG data URI 超出大小上限")
        val comma = uri.indexOf(',')
        if (comma < 0) return SvgParseResult.Invalid("data URI 缺少载荷分隔符")
        val header = uri.substring(0, comma)
        val payload = uri.substring(comma + 1)
        val svg = if (header.contains("base64", ignoreCase = true)) {
            val cleaned = payload.filterNot { it.isWhitespace() }
            // base64 膨胀约 4/3：解码前再按 2 倍上限做一次准入
            if (cleaned.length > MAX_SVG_TEXT_LENGTH * 2) return SvgParseResult.Invalid("SVG 超出大小上限")
            try {
                String(Base64.getDecoder().decode(cleaned), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                return SvgParseResult.Invalid("Base64 解码失败")
            }
        } else {
            decodePercentEncoded(payload) ?: return SvgParseResult.Invalid("百分号编码不完整")
        }
        return validateSvg(svg, alt)
    }

    /**
     * 渲染前校验：必须以 `<svg` 为根元素、不得包含 `<script`、不得超大小上限。
     * AndroidSVG 本身是纯静态渲染器（不执行脚本），这里再加一层纵深防御。
     */
    internal fun validateSvg(svg: String, alt: String): SvgParseResult = when {
        svg.length > MAX_SVG_TEXT_LENGTH -> SvgParseResult.Invalid("SVG 超出大小上限")
        !SvgRootPattern.containsMatchIn(svg) -> SvgParseResult.Invalid("缺少 <svg> 根元素")
        svg.contains("<script", ignoreCase = true) -> SvgParseResult.Invalid("包含 script 元素")
        else -> SvgParseResult.Success(svg, alt)
    }

    /**
     * RFC 2397 风格的百分号解码。
     * 不用 [java.net.URLDecoder]：它会破坏 data URI 里作为字面字符的 '+'。
     * 非 ASCII 原始字符或截断 / 非十六进制的 `%XX` 视为非法。
     */
    internal fun decodePercentEncoded(payload: String): String? {
        val bytes = ByteArray(payload.length)
        var out = 0
        var index = 0
        while (index < payload.length) {
            val character = payload[index]
            when {
                character == '%' -> {
                    if (index + 2 >= payload.length) return null
                    val high = hexDigit(payload[index + 1])
                    val low = hexDigit(payload[index + 2])
                    if (high < 0 || low < 0) return null
                    bytes[out++] = ((high shl 4) or low).toByte()
                    index += 3
                }
                character.code in 0..127 -> {
                    bytes[out++] = character.code.toByte()
                    index++
                }
                else -> return null
            }
        }
        return String(bytes, 0, out, Charsets.UTF_8)
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /**
     * 从 [startIndex] 行开始向后找 `</svg` 结束行；找不到返回 null（视为未闭合的普通文本）。
     * [lineText] 只在扫描范围内被调用。
     */
    internal fun rawSvgEndLine(lineText: (Int) -> String, startIndex: Int, lineCount: Int): Int? {
        for (index in startIndex until lineCount) {
            if (lineText(index).contains(SVG_CLOSE_TAG, ignoreCase = true)) return index
        }
        return null
    }

    /** 文本中是否存在完整的 `<svg>…</svg>` 原文块（用于「纯文本笔记自动识别为 Markdown」）。 */
    internal fun containsRawSvgBlock(text: String): Boolean {
        if (!text.contains("<svg", ignoreCase = true)) return false
        val lines = text.split('\n')
        for (index in lines.indices) {
            if (RawSvgStartPattern.containsMatchIn(lines[index])) {
                if (rawSvgEndLine({ lines[it] }, index, lines.size) != null) return true
            }
        }
        return false
    }

    /** 文本中是否含有可渲染的 SVG 内容（原文块或独占一行的 data URI 图片）。 */
    internal fun containsSvgContent(text: String): Boolean {
        if (text.isEmpty() || !text.contains("svg", ignoreCase = true)) return false
        if (containsRawSvgBlock(text)) return true
        return text.lineSequence().any { SvgImageLinePattern.matches(it) }
    }

    /**
     * 列表摘要 / 纯文本导出：把独占一行的 SVG data URI 图片替换为 alt 文字（空 alt 显示「图片」），
     * 避免卡片摘要里露出一长串 base64 / 百分号编码。
     */
    internal fun linearizeSvgImageLinesForPreview(text: String): String {
        if (!text.contains("data:image/svg+xml", ignoreCase = true)) return text
        return text.lineSequence().joinToString("\n") { line ->
            val match = SvgImageLinePattern.matchEntire(line)
            if (match != null) match.groupValues[1].ifBlank { "图片" } else line
        }
    }
}

/** [SvgSupport.parseSvgImageUri] / [SvgSupport.validateSvg] 的结果。 */
internal sealed interface SvgParseResult {
    data class Success(val svg: String, val alt: String) : SvgParseResult
    data class Invalid(val reason: String) : SvgParseResult
}
