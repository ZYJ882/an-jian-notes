package com.example.anjiannotes.ui.math

/**
 * Markdown 中的公式定界符识别。
 *
 * 约定的分隔符与 remark-math / KaTeX auto-render 一致：
 * - 行内：`$…$`、`\(…\)`；
 * - 独立公式：`$$…$$`、`\[…\]`、以及 ```math / ```latex / ```tex / ```katex 围栏。
 *
 * 单个 `$` 额外收紧边界，避免把价格写法误判成公式（参考 markdown-it-katex 的规则）：
 * 开头 `$` 后不能紧跟空白，结尾 `$` 前不能是空白、后不能是数字，内容不能是纯数字 / 金额。
 */
internal object MathNotation {

    private val MathFenceLanguages = setOf("math", "latex", "tex", "katex", "stex")

    private val PureNumberPattern = Regex("^[0-9]+(?:[.,][0-9]+)*$")

    fun isMathFenceLanguage(language: String): Boolean =
        language.trim().substringBefore(' ').substringBefore('\t').lowercase() in MathFenceLanguages

    /** 该行（去首尾空白后）是否以独立公式分隔符开头。 */
    fun isDisplayMathStart(trimmedLine: String): Boolean =
        trimmedLine.startsWith("$$") || trimmedLine.startsWith("\\[")

    /** 行内 `$…$` 的内容是否看起来像公式：纯数字 / 金额（如 5、12.50、1,299）不算。 */
    fun looksLikeMathContent(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        if (PureNumberPattern.matches(trimmed)) return false
        return true
    }

    /**
     * 文本中是否包含可识别的公式（供纯文本笔记自动识别 Markdown 用）。
     * 任一形式的定界符成对出现且内容非空即返回 true。
     */
    fun containsMath(text: String): Boolean {
        if (text.isEmpty()) return false
        if (text.indexOf('$') < 0 && text.indexOf('\\') < 0 && text.indexOf("```") < 0 && text.indexOf("~~~") < 0) return false

        // 1) 数学围栏代码块
        if (hasMathFence(text)) return true

        // 2) $$…$$ 独立公式（行内也允许）
        var index = text.indexOf("$$")
        while (index >= 0) {
            val close = text.indexOf("$$", index + 2)
            if (close < 0) break
            if (text.substring(index + 2, close).isNotBlank()) return true
            index = text.indexOf("$$", close + 2)
        }

        // 3) \[…\] 与 \(…\)
        if (hasPaired(text, "\\[", "\\]")) return true
        if (hasPaired(text, "\\(", "\\)")) return true

        // 4) $…$（收紧边界）
        var cursor = 0
        while (cursor < text.length) {
            val open = text.indexOf('$', cursor)
            if (open < 0) break
            if (open > 0 && text[open - 1] == '\\') {
                cursor = open + 1
                continue
            }
            if (open + 1 < text.length && text[open + 1] == '$') {
                cursor = open + 2
                continue
            }
            val close = findInlineDollarClose(text, open + 1, text.length)
            if (close > 0) {
                if (looksLikeMathContent(text.substring(open + 1, close))) return true
                cursor = close + 1
            } else {
                cursor = open + 1
            }
        }
        return false
    }

    /** 行内公式开启符 `$`（位置 [index]）是否合法：后面必须紧跟非空白内容。 */
    fun canOpenInlineDollar(text: String, index: Int, endExclusive: Int): Boolean {
        if (index >= endExclusive || text[index] != '$') return false
        val next = index + 1
        if (next >= endExclusive) return false
        val c = text[next]
        return !c.isWhitespace() && c != '$'
    }

    /**
     * 从 [from] 起查找行内 `$…$` 的结束 `$`；找不到返回 -1。
     * 结束符前不能是空白、后不能是数字、不能是另一个 `$`；跨行（遇到 `\n`）即失败。
     */
    fun findInlineDollarClose(text: String, from: Int, endExclusive: Int): Int {
        var i = from
        while (i < endExclusive) {
            val c = text[i]
            if (c == '\n') return -1
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '$') {
                val before = text[i - 1]
                val after = if (i + 1 < endExclusive) text[i + 1] else '\u0000'
                val beforeOk = !before.isWhitespace()
                val afterOk = after != '$' && (after == '\u0000' || !after.isDigit())
                if (beforeOk && afterOk) return i
            }
            i++
        }
        return -1
    }

    /** 去掉首尾成对包围的 `$…$` / `$$…$$` / `\(…\)` / `\[…\]` 后返回公式源码，否则返回 null。 */
    fun unwrapInlineMath(raw: String): String? {
        val trimmed = raw.trim()
        return when {
            trimmed.length >= 4 && trimmed.startsWith("$$") && trimmed.endsWith("$$") -> trimmed.substring(2, trimmed.length - 2)
            trimmed.length >= 4 && trimmed.startsWith("\\[") && trimmed.endsWith("\\]") -> trimmed.substring(2, trimmed.length - 2)
            trimmed.length >= 4 && trimmed.startsWith("\\(") && trimmed.endsWith("\\)") -> trimmed.substring(2, trimmed.length - 2)
            trimmed.length >= 2 && trimmed.startsWith("$") && trimmed.endsWith("$") -> trimmed.substring(1, trimmed.length - 1)
            else -> null
        }
    }

    private fun hasMathFence(text: String): Boolean {
        var cursor = 0
        while (cursor < text.length) {
            val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
            val line = text.substring(cursor, lineEnd).trim()
            val fence = when {
                line.startsWith("```") -> "```"
                line.startsWith("~~~") -> "~~~"
                else -> null
            }
            if (fence != null) {
                val language = line.removePrefix(fence).trim().substringBefore(' ')
                if (isMathFenceLanguage(language)) return true
                // 跳过整个围栏块，避免把块内文本当成围栏开头
                cursor = lineEnd + 1
                while (cursor < text.length) {
                    val end = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
                    if (text.substring(cursor, end).trim().startsWith(fence)) {
                        cursor = end + 1
                        break
                    }
                    cursor = end + 1
                }
                continue
            }
            cursor = lineEnd + 1
        }
        return false
    }

    private fun hasPaired(text: String, open: String, close: String): Boolean {
        var index = text.indexOf(open)
        while (index >= 0) {
            val end = text.indexOf(close, index + open.length)
            if (end > index + open.length && text.substring(index + open.length, end).isNotBlank()) return true
            index = text.indexOf(open, index + open.length)
        }
        return false
    }

    // —— 列表摘要（卡片预览）用的预处理 ——

    private val DisplayDollarBlock = Regex("""\$\$([\s\S]*?)\$\$""")
    private val DisplayBracketBlock = Regex("""\\\[([\s\S]*?)\\\]""")
    private val MathFenceBlock = Regex("""```(?:math|latex|tex|katex|stex)[^\n]*\n([\s\S]*?)```""", RegexOption.IGNORE_CASE)

    /**
     * 把文本中的独立公式（$$…$$、\[…\]、```math 围栏）替换成线性化后的 Unicode 文本，
     * 供列表卡片摘要使用；行内公式由行内解析器处理。替换失败时保留原文。
     */
    fun linearizeDisplayMathForPreview(text: String): String {
        if (!containsMath(text)) return text
        var result = MathFenceBlock.replace(text) { match ->
            val latex = match.groupValues[1]
            // 围栏自带换行：前后各留一个空格，避免和相邻文字粘在一起
            " " + safeLinearize(latex) + " "
        }
        // 行内的 $$…$$ / \[…\] 直接替换为线性化文本：原有空格保留，不额外加空
        result = DisplayDollarBlock.replace(result) { match -> safeLinearize(match.groupValues[1]) }
        result = DisplayBracketBlock.replace(result) { match -> safeLinearize(match.groupValues[1]) }
        return result
    }

    private fun safeLinearize(latex: String): String = runCatching { MathLinearizer.text(latex) }.getOrDefault(latex)
}
