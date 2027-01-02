package com.example.anjiannotes.ui.math

/**
 * LaTeX 数学子集解析器：把公式源码转换成 [MathNode] 树。
 *
 * 设计目标：
 * - 覆盖笔记里最常见的写法（分式、根式、上下标、大型运算符、矩阵 / 分段函数、
 *   \left…\right 定界符、重音、字体命令、希腊字母与常用符号）；
 * - 永不抛异常：未知命令按正体命令名输出、未闭合的括号按已读内容收尾，
 *   保证脏输入至少能显示成可读文本，而不是让整页预览失败；
 * - 只做语法结构，不做排版测量——纯 Kotlin，可脱离 Compose 做单元测试。
 */
internal class MathLatexParser(private val source: String) {

    private var pos: Int = 0

    fun parse(): MathNode = parseList()

    // —— 基础读取 ——

    private fun eof(): Boolean = pos >= source.length

    private fun peek(offset: Int = 0): Char {
        val index = pos + offset
        return if (index in source.indices) source[index] else '\u0000'
    }

    private fun skipSpaces() {
        while (!eof()) {
            val c = source[pos]
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos++
                continue
            }
            if (c == '%') {
                // LaTeX 注释：% 到行尾
                while (!eof() && source[pos] != '\n') pos++
                continue
            }
            return
        }
    }

    private fun startsWithCommand(name: String): Boolean {
        if (peek() != '\\') return false
        if (!source.startsWith(name, pos + 1)) return false
        val after = pos + 1 + name.length
        // 命令名后不能紧跟字母：避免把 \rightarrow 当成 \right 前缀
        return after >= source.length || !source[after].isLetter()
    }

    private fun skipStar() {
        if (!eof() && peek() == '*') pos++
    }

    // —— 列表 / 序列 ——

    private fun parseList(
        stopAtBrace: Boolean = false,
        stopAtRight: Boolean = false,
        stopAtAmp: Boolean = false,
        stopAtRowBreak: Boolean = false,
        stopAtEndEnv: Boolean = false,
        stopAtBracket: Boolean = false
    ): MathNode {
        val nodes = ArrayList<MathNode>()
        while (true) {
            skipSpaces()
            if (eof()) break
            val c = peek()
            if (stopAtBrace && c == '}') break
            if (stopAtAmp && c == '&') break
            if (stopAtBracket && c == ']') break
            if (c == '\\') {
                if (stopAtRight && startsWithCommand("right")) break
                if (stopAtEndEnv && startsWithCommand("end")) break
                if (stopAtRowBreak && isRowBreakAt(pos)) break
            }
            if (c == '}') {
                // 未匹配的右花括号：吞掉继续，避免死循环
                pos++
                continue
            }
            if (c == '&') {
                pos++
                continue
            }
            val atom = readAtomWithScripts()
            if (atom == null) {
                pos++
                continue
            }
            nodes += atom
        }
        return normalizeRow(nodes)
    }

    private fun normalizeRow(input: List<MathNode>): MathNode {
        if (input.isEmpty()) return MathRow(emptyList())
        val result = ArrayList<MathNode>(input.size)
        var lastMeaningful: MathNode? = null
        for (raw in input) {
            if (raw.isEmptyMath()) continue
            val node: MathNode = if (raw is MathAtom && raw.kind == MathAtomKind.BINARY && isUnaryContext(lastMeaningful)) {
                raw.copy(kind = MathAtomKind.ORDINARY)
            } else {
                raw
            }
            val last = result.lastOrNull()
            if (node is MathAtom && last is MathAtom && mergeable(last) && mergeable(node) &&
                last.kind == node.kind && last.fontStyle == node.fontStyle
            ) {
                // 相邻同风格原子合并成一个文本 run：减少布局时的文本测量次数（"4ac" 只量一次）
                result[result.size - 1] = last.copy(text = last.text + node.text)
            } else {
                result.add(node)
            }
            if (node !is MathSpace) lastMeaningful = node
        }
        return when (result.size) {
            0 -> MathRow(emptyList())
            1 -> result[0]
            else -> MathRow(result)
        }
    }

    private fun mergeable(atom: MathAtom): Boolean =
        atom.limits == MathLimits.NONE && atom.kind != MathAtomKind.FUNCTION

    private fun isUnaryContext(previous: MathNode?): Boolean = when (previous) {
        null -> true
        is MathAtom -> previous.kind == MathAtomKind.BINARY || previous.kind == MathAtomKind.RELATION ||
            previous.kind == MathAtomKind.OPEN || previous.kind == MathAtomKind.PUNCT
        is MathRow -> previous.children.isEmpty()
        else -> false
    }

    // —— 原子与上下标 ——

    private fun readAtomWithScripts(): MathNode? {
        skipSpaces()
        if (eof()) return null
        val first = peek()
        val base: MathNode = if (first == '^' || first == '_' || first == '\'') {
            MathRow(emptyList())
        } else {
            readPrimary() ?: return null
        }
        var sup: MathNode? = null
        var sub: MathNode? = null
        var limitsOverride: Boolean? = null
        while (true) {
            skipSpaces()
            if (eof()) break
            when {
                peek() == '^' -> {
                    pos++
                    sup = mergeScripts(sup, readScriptArgument())
                }
                peek() == '_' -> {
                    pos++
                    sub = mergeScripts(sub, readScriptArgument())
                }
                peek() == '\'' -> {
                    var primes = 0
                    while (!eof() && source[pos] == '\'') {
                        primes++
                        pos++
                    }
                    sup = mergeScripts(sup, MathAtom("′".repeat(primes), MathAtomKind.ORDINARY, MathFontStyle.ROMAN))
                }
                startsWithCommand("limits") -> {
                    pos += 7
                    limitsOverride = true
                }
                startsWithCommand("nolimits") -> {
                    pos += 9
                    limitsOverride = false
                }
                else -> break
            }
        }
        if (sup == null && sub == null) return base
        val baseLimits = (base as? MathAtom)?.limits ?: MathLimits.NONE
        val useLimits = when (limitsOverride) {
            true -> true
            false -> false
            null -> baseLimits == MathLimits.ABOVE_BELOW
        }
        if (useLimits) {
            val cleanBase = (base as? MathAtom)?.copy(limits = MathLimits.NONE) ?: base
            return MathUnderOver(base = cleanBase, above = sup, below = sub)
        }
        return MathScripts(base = base, superscript = sup, subscript = sub)
    }

    private fun mergeScripts(existing: MathNode?, added: MathNode): MathNode =
        if (existing == null) added else MathRow(listOf(existing, added))

    private fun readScriptArgument(): MathNode {
        skipSpaces()
        if (eof()) return MathRow(emptyList())
        return when (peek()) {
            '{' -> readGroup()
            '\\' -> readCommand() ?: MathRow(emptyList())
            '}' -> MathRow(emptyList())
            else -> readPrimary() ?: MathRow(emptyList())
        }
    }

    private fun readGroup(): MathNode {
        pos++ // '{'
        val inner = parseList(stopAtBrace = true)
        if (!eof() && peek() == '}') pos++
        return inner
    }

    private fun readArgument(): MathNode {
        skipSpaces()
        if (eof()) return MathRow(emptyList())
        return when (peek()) {
            '{' -> readGroup()
            '\\' -> readCommand() ?: MathRow(emptyList())
            '}' -> MathRow(emptyList())
            // 与 TeX 一致：不带花括号的参数只取一个字符，\frac12 表示 1/2（而不是 12/…）
            in '0'..'9' -> {
                val digit = source[pos]
                pos++
                MathAtom(digit.toString(), MathAtomKind.NUMBER, MathFontStyle.ROMAN)
            }
            else -> readPrimary() ?: MathRow(emptyList())
        }
    }

    private fun readPrimary(): MathNode? {
        skipSpaces()
        if (eof()) return null
        val c = source[pos]
        return when {
            c == '{' -> readGroup()
            c == '\\' -> readCommand()
            c.isDigit() -> readNumber()
            c == '.' && peek(1).isDigit() -> readNumber()
            c == '(' || c == '[' -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.OPEN, MathFontStyle.ROMAN)
            }
            c == ')' || c == ']' -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.CLOSE, MathFontStyle.ROMAN)
            }
            c == '|' -> {
                pos++
                MathAtom("|", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }
            c == '+' || c == '-' -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.BINARY, MathFontStyle.ROMAN)
            }
            c == '*' -> {
                pos++
                MathAtom("*", MathAtomKind.BINARY, MathFontStyle.ROMAN)
            }
            c == '/' -> {
                pos++
                MathAtom("/", MathAtomKind.BINARY, MathFontStyle.ROMAN)
            }
            c == '=' || c == '<' || c == '>' -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.RELATION, MathFontStyle.ROMAN)
            }
            c == ':' -> {
                pos++
                MathAtom(":", MathAtomKind.RELATION, MathFontStyle.ROMAN)
            }
            c == ',' || c == ';' -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.PUNCT, MathFontStyle.ROMAN)
            }
            c == '~' -> {
                pos++
                MathSpace(0.33f)
            }
            c == '\'' -> {
                pos++
                MathAtom("′", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }
            c == '"' -> {
                pos++
                MathAtom("″", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }
            c.isLetter() -> {
                pos++
                when {
                    isCjk(c) -> MathAtom(c.toString(), MathAtomKind.TEXT, MathFontStyle.ROMAN)
                    c in 'α'..'ω' -> MathAtom(c.toString(), MathAtomKind.VARIABLE)
                    c in 'Α'..'Ω' -> MathAtom(c.toString(), MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
                    else -> MathAtom(c.toString(), MathAtomKind.VARIABLE)
                }
            }
            else -> {
                pos++
                MathAtom(c.toString(), MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }
        }
    }

    private fun isCjk(c: Char): Boolean = c.code in 0x2E80..0x9FFF || c.code in 0xF900..0xFAFF || c.code in 0xFF00..0xFFEF

    private fun readNumber(): MathNode {
        val start = pos
        while (!eof() && source[pos].isDigit()) pos++
        if (!eof() && source[pos] == '.' && peek(1).isDigit()) {
            pos++
            while (!eof() && source[pos].isDigit()) pos++
        }
        return MathAtom(source.substring(start, pos), MathAtomKind.NUMBER, MathFontStyle.ROMAN)
    }

    // —— 命令 ——

    private fun readCommand(): MathNode? {
        pos++ // 跳过反斜杠
        if (eof()) return MathAtom("\\", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
        val first = source[pos]
        if (!first.isLetter()) {
            pos++
            return when (first) {
                ',' -> MathSpace(0.17f)
                ':' -> MathSpace(0.22f)
                ';' -> MathSpace(0.28f)
                '!' -> MathSpace(0f)
                ' ' -> MathSpace(0.33f)
                '{' -> MathAtom("{", MathAtomKind.OPEN, MathFontStyle.ROMAN)
                '}' -> MathAtom("}", MathAtomKind.CLOSE, MathFontStyle.ROMAN)
                '|' -> MathAtom("‖", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
                '%', '$', '&', '#', '_' -> MathAtom(first.toString(), MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
                '\\' -> MathSpace(0f)
                '(', '[' -> MathAtom(first.toString(), MathAtomKind.OPEN, MathFontStyle.ROMAN)
                ')', ']' -> MathAtom(first.toString(), MathAtomKind.CLOSE, MathFontStyle.ROMAN)
                else -> MathAtom(first.toString(), MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }
        }
        val start = pos
        while (!eof() && source[pos].isLetter()) pos++
        val name = source.substring(start, pos)
        return when (name) {
            // —— 分式 / 根式 / 二项式 ——
            "frac", "dfrac", "tfrac", "cfrac" -> {
                val numerator = readArgument()
                val denominator = readArgument()
                MathFraction(numerator, denominator)
            }
            "binom", "dbinom", "tbinom" -> {
                val top = readArgument()
                val bottom = readArgument()
                MathDelimited("(", ")", MathFraction(top, bottom, hasBar = false))
            }
            "sqrt" -> readSqrt()

            // —— 定界符 ——
            "left" -> readLeftRight()
            "right" -> {
                // 落单的 \right：吞掉定界符，返回空节点
                readDelimiterText()
                MathRow(emptyList())
            }
            "big", "Big", "bigg", "Bigg", "bigl", "bigr", "bigm", "Bigl", "Bigr", "Bigm",
            "biggl", "biggr", "biggm", "Biggl", "Biggr", "Biggm" -> {
                val delimiter = readDelimiterText()
                when {
                    delimiter == null -> MathRow(emptyList())
                    name.endsWith("r") -> MathAtom(delimiter, MathAtomKind.CLOSE, MathFontStyle.ROMAN)
                    else -> MathAtom(delimiter, MathAtomKind.OPEN, MathFontStyle.ROMAN)
                }
            }
            "middle" -> {
                val delimiter = readDelimiterText()
                if (delimiter == null) MathRow(emptyList()) else MathAtom(delimiter, MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
            }

            // —— 环境 ——
            "begin" -> readEnvironment()
            "end" -> {
                readRawGroupText()
                MathRow(emptyList())
            }

            // —— 文本与字体 ——
            "text", "textrm", "textnormal", "textup", "mbox" -> textAtom(readRawGroupText(), MathAtomKind.TEXT, MathFontStyle.ROMAN)
            "textbf" -> textAtom(readRawGroupText(), MathAtomKind.TEXT, MathFontStyle.BOLD)
            "textit" -> textAtom(readRawGroupText(), MathAtomKind.TEXT, MathFontStyle.ITALIC)
            "texttt" -> textAtom(readRawGroupText(), MathAtomKind.TEXT, MathFontStyle.MONO)
            "operatorname" -> {
                skipStar()
                textAtom(readRawGroupText().trim(), MathAtomKind.FUNCTION, MathFontStyle.ROMAN)
            }
            "mathrm", "mathup" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.ROMAN)
            "mathbf", "bf", "boldsymbol", "bm" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.BOLD)
            "mathit", "it" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.ITALIC)
            "mathbb", "Bbb" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.BLACKBOARD)
            "mathcal", "mathscr" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.SCRIPT)
            "mathtt", "tt" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.MONO)
            "mathsf", "sf" -> MathSymbols.applyFontStyle(readArgument(), MathFontStyle.ROMAN)
            "textsf" -> textAtom(readRawGroupText(), MathAtomKind.TEXT, MathFontStyle.ROMAN)
            "rm", "bfseries", "itshape" -> MathRow(emptyList())

            // —— 上下堆叠 ——
            "overset", "stackrel" -> {
                val above = readArgument()
                val base = readArgument()
                MathUnderOver(base = base, above = above)
            }
            "underset" -> {
                val below = readArgument()
                val base = readArgument()
                MathUnderOver(base = base, below = below)
            }
            "overbrace" -> MathUnderOver(base = readArgument(), above = MathAtom("⏞", MathAtomKind.ORDINARY, MathFontStyle.ROMAN))
            "underbrace" -> MathUnderOver(base = readArgument(), below = MathAtom("⏟", MathAtomKind.ORDINARY, MathFontStyle.ROMAN))

            // —— 重音与上下划线 ——
            "hat" -> MathAccent(MathAccentKind.HAT, readArgument())
            "widehat" -> MathAccent(MathAccentKind.WIDE_HAT, readArgument())
            "bar" -> MathAccent(MathAccentKind.BAR, readArgument())
            "overline" -> MathAccent(MathAccentKind.OVERLINE, readArgument())
            "underline" -> MathAccent(MathAccentKind.UNDERLINE, readArgument())
            "vec" -> MathAccent(MathAccentKind.VEC, readArgument())
            "tilde" -> MathAccent(MathAccentKind.TILDE, readArgument())
            "widetilde" -> MathAccent(MathAccentKind.WIDE_TILDE, readArgument())
            "dot" -> MathAccent(MathAccentKind.DOT, readArgument())
            "ddot" -> MathAccent(MathAccentKind.DDOT, readArgument())
            "check" -> MathAccent(MathAccentKind.CHECK, readArgument())
            "breve" -> MathAccent(MathAccentKind.BREVE, readArgument())
            "acute" -> MathAccent(MathAccentKind.ACUTE, readArgument())
            "grave" -> MathAccent(MathAccentKind.GRAVE, readArgument())
            "overrightarrow" -> MathAccent(MathAccentKind.OVER_RIGHT_ARROW, readArgument())
            "overleftarrow" -> MathAccent(MathAccentKind.OVER_LEFT_ARROW, readArgument())
            "underrightarrow" -> MathAccent(MathAccentKind.UNDER_RIGHT_ARROW, readArgument())
            "underleftarrow" -> MathAccent(MathAccentKind.UNDER_LEFT_ARROW, readArgument())
            "mathring" -> MathAccent(MathAccentKind.DOT, readArgument())

            // —— 修饰 / 取反 ——
            "not" -> readNot()
            "pmod" -> {
                val argument = readArgument()
                mathRowOf(
                    listOf(
                        MathSpace(0.6f),
                        MathAtom("(", MathAtomKind.OPEN, MathFontStyle.ROMAN),
                        MathAtom("mod", MathAtomKind.FUNCTION, MathFontStyle.ROMAN),
                        MathSpace(0.2f),
                        argument,
                        MathAtom(")", MathAtomKind.CLOSE, MathFontStyle.ROMAN)
                    )
                )
            }
            "boxed", "cancel", "bcancel", "xcancel", "sout" -> readArgument()

            // —— 间距 ——
            "quad" -> MathSpace(1f)
            "qquad" -> MathSpace(2f)
            "enspace" -> MathSpace(0.5f)
            "thinspace" -> MathSpace(0.17f)
            "medspace" -> MathSpace(0.22f)
            "thickspace" -> MathSpace(0.28f)
            "space", "nobreakspace" -> MathSpace(0.33f)
            "hspace", "kern", "mkern", "mskip", "hskip" -> {
                skipStar()
                MathSpace(readLengthEm())
            }
            "phantom", "hphantom", "vphantom" -> {
                readArgument()
                MathSpace(0.6f)
            }
            "!", "negthinspace" -> MathSpace(0f)

            // —— 颜色 / 样式声明（忽略视觉样式，仅保留内容）——
            "color" -> {
                readRawGroupText()
                MathRow(emptyList())
            }
            "textcolor", "colorbox" -> {
                readRawGroupText()
                readArgument()
            }
            "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
            "limits", "nolimits", "relax", "nonumber", "notag" -> MathRow(emptyList())

            // —— 杂项 ——
            "verb" -> readVerb()
            "mod", "bmod" -> MathAtom("mod", MathAtomKind.BINARY, MathFontStyle.ROMAN)

            else -> {
                val known = MathSymbols.lookup(name)
                // 未知命令按正体命令名输出，并当作函数名处理：其后紧跟的参数会留一个细空
                if (known != null) known else MathAtom(name, MathAtomKind.FUNCTION, MathFontStyle.ROMAN)
            }
        }
    }

    private fun textAtom(text: String, kind: MathAtomKind, style: MathFontStyle): MathNode =
        if (text.isEmpty()) MathRow(emptyList()) else MathAtom(text, kind, style)

    private fun readVerb(): MathNode {
        if (eof()) return MathRow(emptyList())
        val delimiter = source[pos]
        pos++
        val start = pos
        while (!eof() && source[pos] != delimiter) pos++
        val text = source.substring(start, pos)
        if (!eof()) pos++
        return MathAtom(text, MathAtomKind.TEXT, MathFontStyle.MONO)
    }

    private fun readSqrt(): MathNode {
        skipSpaces()
        var index: MathNode? = null
        if (!eof() && peek() == '[') {
            pos++
            val inner = parseList(stopAtBracket = true, stopAtBrace = true)
            if (!eof() && peek() == ']') pos++
            // \sqrt[]{x} / \sqrt[]{x}：空根指数按平方根处理
            if (!inner.isEmptyMath()) index = inner
        }
        val body = readArgument()
        return MathSqrt(index = index, body = body)
    }

    private fun readLeftRight(): MathNode {
        val open = readDelimiterText()
        // 同时停在 '}'：\left 没配对 \right 就遇到外层分组结束时按已读内容收尾，
        // 不能越过外层花括号继续吞后面的正文。
        val body = parseList(stopAtRight = true, stopAtBrace = true)
        if (startsWithCommand("right")) {
            pos += 6 // "\right"
            val close = readDelimiterText()
            return MathDelimited(open = open, close = close, body = body)
        }
        // 没有配对的 \right：按已读内容收尾
        return MathDelimited(open = open, close = null, body = body)
    }

    /** 读取 \left / \right / \big 之后的一个定界符；`.` 表示空定界符（返回 null）。 */
    private fun readDelimiterText(): String? {
        skipSpaces()
        if (eof()) return null
        val c = source[pos]
        if (c == '\\') {
            pos++
            if (eof()) return null
            if (source[pos].isLetter()) {
                val start = pos
                while (!eof() && source[pos].isLetter()) pos++
                return MathSymbols.lookupDelimiter(source.substring(start, pos))
            }
            val escaped = source[pos]
            pos++
            return when (escaped) {
                '{' -> "{"
                '}' -> "}"
                '|' -> "‖"
                else -> escaped.toString()
            }
        }
        pos++
        return when (c) {
            '.' -> null
            '<' -> "⟨"
            '>' -> "⟩"
            else -> c.toString()
        }
    }

    private fun readNot(): MathNode {
        skipSpaces()
        if (eof()) return MathAtom("̸", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
        if (peek() == '=') {
            pos++
            return MathAtom("≠", MathAtomKind.RELATION, MathFontStyle.ROMAN)
        }
        val next = if (peek() == '\\') readCommand() else readPrimary()
        if (next is MathAtom) {
            val negated = MathSymbols.negatedText(next.text)
            if (negated != null) return next.copy(text = negated)
        }
        return next ?: MathAtom("̸", MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
    }

    private fun readLengthEm(): Float {
        skipSpaces()
        val raw: String = if (!eof() && peek() == '{') {
            readRawGroupText()
        } else {
            val start = pos
            while (!eof() && (source[pos].isDigit() || source[pos] == '.' || source[pos] == '-' || source[pos] == '+')) pos++
            while (!eof() && source[pos].isLetter()) pos++
            source.substring(start, pos)
        }
        val match = LengthPattern.find(raw) ?: return 0.5f
        val value = match.groupValues[1].toFloatOrNull() ?: return 0.5f
        return when (match.groupValues[2].lowercase()) {
            "em" -> value
            "ex" -> value * 0.5f
            "pt" -> value / 10f
            "mu" -> value / 18f
            "px" -> value * 0.75f
            else -> value
        }
    }

    // —— 原始文本与环境 ——

    /** 读取一个 `{…}` 分组里的原始文本（支持嵌套花括号与常见转义），不做数学解析。 */
    private fun readRawGroupText(): String {
        skipSpaces()
        if (eof()) return ""
        if (peek() != '{') {
            if (peek() == '\\') {
                pos++
                if (eof()) return "\\"
                val start = pos
                while (!eof() && source[pos].isLetter()) pos++
                if (pos == start) {
                    val c = source[pos]
                    pos++
                    return c.toString()
                }
                return source.substring(start, pos)
            }
            val c = source[pos]
            pos++
            return c.toString()
        }
        pos++ // '{'
        var depth = 1
        val builder = StringBuilder()
        while (!eof()) {
            val c = source[pos]
            if (c == '\\' && pos + 1 < source.length) {
                val next = source[pos + 1]
                when (next) {
                    '&', '%', '$', '_', '{', '}', '#', ' ' -> {
                        builder.append(next)
                        pos += 2
                        continue
                    }
                    '\\' -> {
                        builder.append('\n')
                        pos += 2
                        continue
                    }
                    else -> {
                        builder.append(c)
                        pos++
                        continue
                    }
                }
            }
            if (c == '{') {
                depth++
                builder.append(c)
                pos++
                continue
            }
            if (c == '}') {
                depth--
                pos++
                if (depth == 0) break
                builder.append(c)
                continue
            }
            builder.append(c)
            pos++
        }
        return builder.toString()
    }

    private fun isRowBreakAt(index: Int): Boolean {
        if (index + 1 < source.length && source[index] == '\\' && source[index + 1] == '\\') return true
        if (source.startsWith("\\cr", index)) {
            val after = index + 3
            return after >= source.length || !source[after].isLetter()
        }
        return false
    }

    private fun consumeRowBreak() {
        if (pos + 1 < source.length && source[pos] == '\\' && source[pos + 1] == '\\') {
            pos += 2
        } else if (startsWithCommand("cr")) {
            pos += 3
        }
        if (!eof() && source[pos] == '*') pos++
        skipSpaces()
        // \\[4pt] 之类的可选行距参数：跳过
        if (!eof() && source[pos] == '[') {
            while (!eof() && source[pos] != ']') pos++
            if (!eof()) pos++
        }
    }

    private fun readEnvironment(): MathNode {
        val envName = readRawGroupText().trim()
        // array / alignat 等环境在 \begin{env} 之后带有列格式 / 列数参数：整组跳过
        if (envName == "array" || envName == "darray" || envName == "alignat" || envName == "alignedat") {
            skipSpaces()
            if (!eof() && peek() == '{') readRawGroupText()
            if (envName == "alignat" || envName == "alignedat") {
                skipSpaces()
                if (!eof() && peek() == '{') readRawGroupText()
            }
        }
        val rows = ArrayList<List<MathNode>>()
        var current = ArrayList<MathNode>()
        while (true) {
            val cell = parseList(stopAtAmp = true, stopAtRowBreak = true, stopAtEndEnv = true)
            current.add(cell)
            skipSpaces()
            if (eof()) break
            val c = peek()
            if (c == '&') {
                pos++
                continue
            }
            if (isRowBreakAt(pos)) {
                consumeRowBreak()
                rows.add(current)
                current = ArrayList()
                continue
            }
            if (startsWithCommand("end")) {
                pos += 4 // "\end"
                readRawGroupText()
                break
            }
            if (c == '}') break // 环境没写 \end：交给外层分组收尾
            // 防御性推进：不认识的字符不吞掉整个循环
            pos++
        }
        if (current.any { !it.isEmptyMath() }) rows.add(current)
        return environmentToNode(envName, rows)
    }

    private fun environmentToNode(name: String, rows: List<List<MathNode>>): MathNode {
        val clean = rows
            .map { row -> row.map { trimSingleRow(it) } }
            .filter { row -> row.any { !it.isEmptyMath() } }
        return when (name) {
            "pmatrix" -> MathMatrix(clean, left = "(", right = ")")
            "bmatrix" -> MathMatrix(clean, left = "[", right = "]")
            "Bmatrix" -> MathMatrix(clean, left = "{", right = "}")
            "vmatrix" -> MathMatrix(clean, left = "|", right = "|")
            "Vmatrix" -> MathMatrix(clean, left = "‖", right = "‖")
            "cases", "dcases", "drcases" -> MathMatrix(clean, left = "{", right = null, columnAlign = MathColumnAlign.LEFT)
            "rcases" -> MathMatrix(clean, left = null, right = "}", columnAlign = MathColumnAlign.LEFT)
            "aligned", "align", "align*", "alignedat", "alignat", "alignat*", "split",
            "gathered", "gather", "gather*", "multline", "multline*", "equation", "equation*",
            "eqnarray", "eqnarray*", "flalign", "flalign*" ->
                MathMatrix(clean, columnAlign = MathColumnAlign.LEFT)
            else -> MathMatrix(clean)
        }
    }

    private fun trimSingleRow(node: MathNode): MathNode =
        if (node is MathRow && node.children.size == 1) node.children[0] else node

    companion object {
        private val LengthPattern = Regex("^\\s*([+-]?[0-9]*\\.?[0-9]+)\\s*([a-zA-Z]+)\\s*$")

        fun parse(latex: String): MathNode = MathLatexParser(latex).parse()
    }
}
