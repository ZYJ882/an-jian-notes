package com.example.anjiannotes.ui

/**
 * AndroidSVG 1.4 的 CSS 兼容预处理（纯 Kotlin，可 JVM 单测）。
 *
 * 背景：AndroidSVG 1.4 的 CSS 解析器（CSSParser）不支持 CSS 自定义属性（`--x: …` / `var(--x)`），
 * 遇到 `:root { --bg: #fff; … }` 时它的 `nextIdentifier()` 无法识别 `--bg`，直接抛
 * 「Expected ':'」并终止整个样式表解析——后面的 `.panel { fill: var(--panel) }` 等规则全部丢失，
 * 所有图形回落到 SVG 默认的黑色填充（文字也是默认黑色，看起来就是「整块纯黑」）。
 * 另外它也不认识 `@media (prefers-color-scheme: dark)`（带特性查询的 @media 会让解析器抛错并提前终止），
 * 以及 `:is()` / `:where()` / `::before` 等 Selectors 4 伪类（同样抛错终止）。
 *
 * 本预处理在交给 AndroidSVG 之前做三件事：
 * 1. 收集并移除自定义属性声明，把 `var(--x[, fallback])` 递归展开成实际值；无法解析的变量
 *    用主题对应的中性色兜底（浅色主题深灰、深色主题浅灰），而不是让声明失效变黑。
 * 2. 处理 `@media`：`prefers-color-scheme` 按当前应用主题保留 / 丢弃对应分支（SVG 跟随应用深浅色）；
 *    `print` 丢弃；其余特性查询（无法求值）保留内容；`@supports` / `@keyframes` / `@font-face`
 *    等 AndroidSVG 无法求值或会跳过的 at-rule 整条丢弃。
 * 3. 丢弃选择器里含 AndroidSVG 不支持的伪类 / 伪元素的规则，避免一条坏选择器把整个样式表带崩。
 *
 * 输出是规范化后的 `<style>`（已展开变量、已清理非法结构）与替换过 `var()` 的文档其余部分。
 */
internal object SvgCssSupport {

    private val StyleBlockPattern = Regex("""<style\b([^>]*)>([\s\S]*?)</style\s*>""", RegexOption.IGNORE_CASE)
    private val CssCommentPattern = Regex("""/\*[\s\S]*?\*/""")
    private val StyleAttributePattern = Regex("""style\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)

    /**
     * 预处理 SVG 源码；[darkTheme] 决定 `prefers-color-scheme` 选哪一支以及缺失变量的兜底色。
     * 不含 `<style>` 也不含 `var(` 的 SVG 原样返回（零开销快路径）。
     */
    fun prepareSvg(svg: String, darkTheme: Boolean): String {
        if (svg.isEmpty()) return svg
        val fallbackColor = fallbackColorFor(darkTheme)
        val vars = LinkedHashMap<String, String>()

        var result = svg
        if (result.contains("<style", ignoreCase = true)) {
            result = StyleBlockPattern.replace(result) { match ->
                val attributes = match.groupValues[1]
                val content = match.groupValues[2]
                val processed = CssProcessor(darkTheme, vars).process(content)
                "<style$attributes>$processed</style>"
            }
        }

        // 内联 style="…"：收集其中定义的 CSS 变量（不覆盖样式表里已定义的），去掉 --name 声明
        // （AndroidSVG 的属性解析同样不认 `--name`），展开 var() 并规范化颜色写法。
        if (result.contains("style", ignoreCase = true)) {
            val inlineVars = LinkedHashMap<String, String>()
            for (match in StyleAttributePattern.findAll(result)) {
                for ((name, value) in parseDeclarations(match.groupValues[1])) {
                    if (name.startsWith("--")) inlineVars.putIfAbsent(name, value)
                }
            }
            for ((name, value) in inlineVars) {
                if (!vars.containsKey(name)) vars[name] = value
            }
            result = StyleAttributePattern.replace(result) { match ->
                val content = match.groupValues[1]
                if (content.isBlank()) {
                    match.value
                } else {
                    val rebuilt = ArrayList<String>()
                    var changed = false
                    for ((name, rawValue) in parseDeclarations(content)) {
                        if (name.startsWith("--")) {
                            changed = true
                            continue
                        }
                        var value = resolveSvgVars(rawValue, vars, fallbackColor)
                        if (isColorProperty(name)) {
                            val normalized = normalizeSvgColor(value) ?: fallbackColor
                            if (normalized != value) changed = true
                            value = normalized
                        }
                        rebuilt.add("$name:$value")
                    }
                    val joined = rebuilt.joinToString(";")
                    if (!changed && joined == content) match.value else "style=\"$joined\""
                }
            }
        }

        // 文档其余位置的 var()（fill="var(--x)" 等）统一展开
        if (result.contains("var(", ignoreCase = true)) {
            result = resolveSvgVars(result, vars, fallbackColor)
        }
        // 呈现属性里的颜色写法（fill / stroke / color / stop-color …）：规范化 rgb()/hsl() 斜杠语法，
        // 把 oklch() / color-mix() 等 AndroidSVG 解析不了的值换成主题中性色，避免回落成黑色。
        return normalizeColorAttributes(result, fallbackColor)
    }

    private fun fallbackColorFor(darkTheme: Boolean): String = if (darkTheme) "#E2E8F0" else "#334155"

    // —— 样式表处理器 ——

    private class RawRule(val selector: String, val declarations: List<Pair<String, String>>)

    private class CssProcessor(
        private val darkTheme: Boolean,
        private val vars: MutableMap<String, String>
    ) {
        private val fallbackColor = fallbackColorFor(darkTheme)

        fun process(css: String): String {
            val cleaned = cleanCss(css)
            val withoutAtRules = processAtRules(cleaned)
            val rules = parseRules(withoutAtRules)
            // 第一遍：收集全部自定义属性（--name: value），后面的规则可引用前面的定义，反之亦然
            for (rule in rules) {
                for ((name, value) in rule.declarations) {
                    if (name.startsWith("--")) vars[name] = value
                }
            }
            // 第二遍：过滤不支持的选择器、移除自定义属性声明、展开 var()
            val output = StringBuilder()
            for (rule in rules) {
                if (!isSupportedSelector(rule.selector)) continue
                val kept = ArrayList<String>()
                for ((name, rawValue) in rule.declarations) {
                    if (name.startsWith("--")) continue
                    var value = resolveSvgVars(rawValue, vars, fallbackColor)
                    if (isColorProperty(name)) {
                        // 颜色值规范化：现代语法（rgb 空格 / 斜杠）转成 AndroidSVG 认识的形式，
                        // oklch()/color-mix() 等无法解析的值用主题中性色兜底（否则回落成黑色）
                        value = normalizeSvgColor(value) ?: fallbackColor
                    }
                    if (value.isNotBlank()) kept.add("$name:$value")
                }
                if (kept.isEmpty()) continue
                output.append(rule.selector).append('{').append(kept.joinToString(";")).append('}')
            }
            return output.toString()
        }

        private fun cleanCss(css: String): String {
            var text = css.trim()
            if (text.startsWith("<![CDATA[")) text = text.removePrefix("<![CDATA[")
            if (text.endsWith("]]>")) text = text.removeSuffix("]]>")
            text = text.replace("<!--", " ").replace("-->", " ")
            return CssCommentPattern.replace(text, " ")
        }

        /** 处理顶层 at-rule：@media 按主题 / 介质取舍，其余 at-rule 整条丢弃。 */
        private fun processAtRules(css: String): String {
            val output = StringBuilder()
            var index = 0
            val length = css.length
            while (index < length) {
                val c = css[index]
                if (c != '@') {
                    output.append(c)
                    index++
                    continue
                }
                var cursor = index + 1
                while (cursor < length && (css[cursor].isLetterOrDigit() || css[cursor] == '-' || css[cursor] == '_')) cursor++
                val name = css.substring(index + 1, cursor).lowercase()
                val preludeStart = cursor
                var depth = 0
                var quote = '\u0000'
                while (cursor < length) {
                    val ch = css[cursor]
                    if (quote != '\u0000') {
                        if (ch == quote) quote = '\u0000'
                        cursor++
                        continue
                    }
                    when (ch) {
                        '"', '\'' -> quote = ch
                        '(' -> depth++
                        ')' -> if (depth > 0) depth--
                        '{', ';' -> if (depth == 0) break
                    }
                    cursor++
                }
                if (cursor >= length) break // 不完整的 at-rule：丢弃剩余内容
                if (css[cursor] == ';') {
                    index = cursor + 1 // 无块 at-rule（@charset / @import 等）：整条丢弃
                    continue
                }
                val prelude = css.substring(preludeStart, cursor).lowercase()
                val blockEnd = findMatchingBrace(css, cursor)
                if (blockEnd < 0) break
                val inner = css.substring(cursor + 1, blockEnd)
                index = blockEnd + 1
                if (name == "media" && mediaMatchesTheme(prelude)) {
                    // 命中的 @media：展开内部内容并继续处理（支持嵌套 @media）
                    output.append(processAtRules(inner))
                }
                // 未命中的 @media、@supports、@keyframes、@font-face 等：整条丢弃
            }
            return output.toString()
        }

        private fun mediaMatchesTheme(prelude: String): Boolean {
            val lower = prelude.lowercase()
            if (lower.contains("prefers-color-scheme")) {
                val wantsDark = lower.contains("dark")
                val wantsLight = lower.contains("light")
                return if (darkTheme) wantsDark else wantsLight
            }
            // 纯打印介质丢弃；其余（screen / all / 无法求值的特性查询）保留内容
            return !(lower.contains("print") && !lower.contains("screen") && !lower.contains("all"))
        }

        private fun parseRules(css: String): List<RawRule> {
            val rules = ArrayList<RawRule>()
            var index = 0
            val length = css.length
            while (index < length) {
                while (index < length && (css[index].isWhitespace() || css[index] == '}')) index++
                if (index >= length) break
                var cursor = index
                var quote = '\u0000'
                while (cursor < length) {
                    val c = css[cursor]
                    if (quote != '\u0000') {
                        if (c == quote) quote = '\u0000'
                        cursor++
                        continue
                    }
                    if (c == '"' || c == '\'') {
                        quote = c
                        cursor++
                        continue
                    }
                    if (c == '{' || c == '}') break
                    cursor++
                }
                if (cursor >= length) break
                if (css[cursor] == '}') {
                    index = cursor + 1
                    continue
                }
                val selector = css.substring(index, cursor).trim()
                val close = findMatchingBrace(css, cursor)
                if (close < 0) break
                val body = css.substring(cursor + 1, close)
                index = close + 1
                if (selector.isEmpty()) continue
                rules.add(RawRule(selector, parseDeclarations(body)))
            }
            return rules
        }

        private fun findMatchingBrace(text: String, openIndex: Int): Int {
            var depth = 0
            var quote = '\u0000'
            var i = openIndex
            while (i < text.length) {
                val c = text[i]
                if (quote != '\u0000') {
                    if (c == quote) quote = '\u0000'
                    i++
                    continue
                }
                when (c) {
                    '"', '\'' -> quote = c
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
                i++
            }
            return -1
        }

        private fun isSupportedSelector(selector: String): Boolean {
            if (selector.contains("::")) return false
            if (selector.contains('&')) return false // CSS 嵌套：AndroidSVG 不支持
            for (match in PseudoPattern.findAll(selector)) {
                val name = match.groupValues[1].lowercase()
                if (name !in AllowedPseudoClasses) return false
            }
            return true
        }
    }

    // —— 颜色值规范化（AndroidSVG 1.4 只认 #hex / rgb() / rgba() / hsl() / hsla() / 命名色 / url()）——

    private val ColorProperties = setOf("fill", "stroke", "color", "stop-color", "flood-color", "lighting-color", "solid-color")
    private val NamedColorPattern = Regex("^[a-zA-Z]+$")
    private val NumberPattern = Regex("""^[+-]?(\d+\.?\d*|\.\d+)%?$""")
    private val ColorAttributePattern = Regex(
        "\\b(fill|stroke|color|stop-color|flood-color|lighting-color)\\s*=\\s*\"([^\"]*)\"",
        RegexOption.IGNORE_CASE
    )

    private fun isColorProperty(name: String): Boolean = name.trim().lowercase() in ColorProperties

    /**
     * 把一个颜色写法规范化为 AndroidSVG 能解析的形式；无法解析返回 null（调用方用主题中性色兜底）。
     * - 支持 `#rgb/#rgba/#rrggbb/#rrggbbaa`、命名色、`transparent`、`currentColor`、`none`、`url(...)`；
     * - `rgb(r g b / a)`、`hsl(h s% l% / a)` 等现代空格 / 斜杠语法转成 `rgba(r,g,b,a)` / `hsla(...)`；
     * - `oklch()`、`color-mix()`、`lab()` 等返回 null。
     */
    private fun normalizeSvgColor(rawValue: String): String? {
        val value = rawValue.trim()
        if (value.isEmpty()) return null
        val lower = value.lowercase()
        if (lower == "none" || lower == "currentcolor" || lower == "transparent" || lower == "inherit") return value
        if (lower.startsWith("url(")) return value
        if (value.startsWith("#")) {
            val hex = value.substring(1)
            if (hex.length != 3 && hex.length != 4 && hex.length != 6 && hex.length != 8) return null
            return if (hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) value else null
        }
        if (lower.startsWith("rgb(") || lower.startsWith("rgba(") || lower.startsWith("hsl(") || lower.startsWith("hsla(")) {
            return normalizeFunctionalColor(lower)
        }
        if (NamedColorPattern.matches(value)) return value
        return null
    }

    private fun normalizeFunctionalColor(lower: String): String? {
        val open = lower.indexOf('(')
        val close = lower.lastIndexOf(')')
        if (open < 0 || close != lower.length - 1) return null
        val name = lower.substring(0, open)
        val isRgb = name == "rgb" || name == "rgba"
        val isHsl = name == "hsl" || name == "hsla"
        if (!isRgb && !isHsl) return null
        var body = lower.substring(open + 1, close).trim()
        var alpha: String? = null
        val slash = body.indexOf('/')
        if (slash >= 0) {
            alpha = body.substring(slash + 1).trim()
            body = body.substring(0, slash).trim()
        }
        val parts = body.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
        if (parts.size != 3) return null
        if (parts.any { !NumberPattern.matches(it) }) return null
        if (alpha != null) {
            val alphaValue = when {
                alpha.endsWith("%") -> (alpha.dropLast(1).toDoubleOrNull()?.div(100.0))?.toString()
                else -> alpha.toDoubleOrNull()?.toString()
            } ?: return null
            val prefix = if (isRgb) "rgba" else "hsla"
            return "$prefix(${parts[0]},${parts[1]},${parts[2]},$alphaValue)"
        }
        val prefix = if (isRgb) "rgb" else "hsl"
        return "$prefix(${parts[0]},${parts[1]},${parts[2]})"
    }

    /** 规范化文档里的呈现属性颜色（fill="…" / stroke="…" 等）。 */
    private fun normalizeColorAttributes(svg: String, fallbackColor: String): String {
        if (!ColorAttributePattern.containsMatchIn(svg)) return svg
        return ColorAttributePattern.replace(svg) { match ->
            val name = match.groupValues[1]
            val raw = match.groupValues[2]
            val normalized = normalizeSvgColor(raw) ?: fallbackColor
            if (normalized == raw) match.value else "$name=\"$normalized\""
        }
    }

    // —— 声明 / 伪类 ——

    private val ImportantPattern = Regex("""\s*!\s*important\s*$""", RegexOption.IGNORE_CASE)
    private val PseudoPattern = Regex(":([a-zA-Z-]+)")

    /** AndroidSVG 1.4 CSSParser 支持的伪类（PseudoClassIdents 子集）。不在列表里的规则整条丢弃。 */
    private val AllowedPseudoClasses = setOf(
        "target", "root", "nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type",
        "first-child", "last-child", "first-of-type", "last-of-type", "only-child", "only-of-type",
        "empty", "not", "lang", "link", "visited", "hover", "active", "focus", "enabled", "disabled",
        "checked", "indeterminate"
    )

    /** 解析 `name: value; …`（尊重括号与引号，`url(data:…;base64,…)` 里的分号不会被当成分隔符）。 */
    private fun parseDeclarations(body: String): List<Pair<String, String>> {
        val pieces = ArrayList<String>()
        val current = StringBuilder()
        var depth = 0
        var quote = '\u0000'
        for (c in body) {
            if (quote != '\u0000') {
                current.append(c)
                if (c == quote) quote = '\u0000'
                continue
            }
            when (c) {
                '"', '\'' -> {
                    quote = c
                    current.append(c)
                }
                '(' -> {
                    depth++
                    current.append(c)
                }
                ')' -> {
                    if (depth > 0) depth--
                    current.append(c)
                }
                ';' -> if (depth == 0) {
                    pieces.add(current.toString())
                    current.setLength(0)
                } else {
                    current.append(c)
                }
                else -> current.append(c)
            }
        }
        if (current.isNotBlank()) pieces.add(current.toString())
        val result = ArrayList<Pair<String, String>>(pieces.size)
        for (piece in pieces) {
            val colon = piece.indexOf(':')
            if (colon <= 0) continue
            val name = piece.substring(0, colon).trim()
            val value = ImportantPattern.replace(piece.substring(colon + 1).trim(), "").trim()
            if (name.isEmpty() || value.isEmpty()) continue
            result.add(name to value)
        }
        return result
    }

    // —— CSS 变量展开 ——

    /**
     * 递归展开 `var(--name[, fallback])`：
     * - 找到变量 → 用其值（值里可能仍是 var()，继续递归）；
     * - 找不到但有 fallback → 用 fallback；
     * - 都没有 → 用 [fallbackColor] 兜底（避免整条声明失效回落到黑色）。
     */
    private fun resolveSvgVars(input: String, vars: Map<String, String>, fallbackColor: String, depth: Int = 0): String {
        if (depth > 8 || !input.contains("var(", ignoreCase = true)) return input
        val output = StringBuilder()
        var index = 0
        while (index < input.length) {
            val start = input.indexOf("var(", index, ignoreCase = true)
            if (start < 0) {
                output.append(input, index, input.length)
                break
            }
            output.append(input, index, start)
            val open = start + 3 // '(' 的位置
            val close = findMatchingParen(input, open)
            if (close < 0) {
                output.append(input, start, input.length)
                break
            }
            val inside = input.substring(open + 1, close).trim()
            val comma = topLevelCommaIndex(inside)
            val name = (if (comma >= 0) inside.substring(0, comma) else inside).trim()
            val fallback = if (comma >= 0) inside.substring(comma + 1).trim() else null
            val defined = vars[name]
            val value = when {
                defined != null -> resolveSvgVars(defined, vars, fallbackColor, depth + 1)
                fallback != null -> resolveSvgVars(fallback, vars, fallbackColor, depth + 1)
                else -> fallbackColor
            }
            output.append(value)
            index = close + 1
        }
        return output.toString()
    }

    private fun findMatchingParen(text: String, openIndex: Int): Int {
        var depth = 0
        var quote = '\u0000'
        var i = openIndex
        while (i < text.length) {
            val c = text[i]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
                i++
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun topLevelCommaIndex(text: String): Int {
        var depth = 0
        var quote = '\u0000'
        for (i in text.indices) {
            val c = text[i]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '(' -> depth++
                ')' -> if (depth > 0) depth--
                ',' -> if (depth == 0) return i
            }
        }
        return -1
    }
}
