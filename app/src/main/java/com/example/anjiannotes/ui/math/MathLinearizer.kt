package com.example.anjiannotes.ui.math

/** 行内公式线性化后的字形风格：调用方据此选择 Serif 斜体 / 正体 / 粗体等。 */
internal enum class MathTextStyle { ITALIC, UPRIGHT, BOLD, MONO, TEXT }

internal data class MathTextRun(val text: String, val style: MathTextStyle)

/**
 * 把数学 AST 线性化为可直接排进正文的 Unicode 文本。
 *
 * 行内公式不改变段落行高与断行：分式写成 `a/b`（复合分子分母加括号）、根式写成 `√x`、
 * 上下标优先用 Unicode 上 / 下标字符（`x²`、`aₙ`、`∑ᵢ₌₁ⁿ`），无法映射时退回 `^(…)` / `_(…)`。
 * 独立公式不走这里，由 [MathLayoutEngine] 做结构化排版。
 */
internal object MathLinearizer {

    fun toRuns(node: MathNode): List<MathTextRun> {
        val builder = RunBuilder()
        emit(node, compact = false, out = builder)
        return builder.result()
    }

    fun toPlainText(node: MathNode): String = toRuns(node).joinToString("") { it.text }

    /** 解析并线性化为纯文本；解析层永不抛异常，失败时返回空串由调用方回退原始源码。 */
    fun text(latex: String): String = toPlainText(MathLatexParser.parse(latex))

    private fun plain(node: MathNode, compact: Boolean): String {
        val builder = RunBuilder()
        emit(node, compact, builder)
        return builder.result().joinToString("") { it.text }
    }

    // —— 发射 ——

    private fun emit(node: MathNode, compact: Boolean, out: RunBuilder) {
        when (node) {
            is MathRow -> emitRow(node.children, compact, out)
            is MathSpace -> if (node.em >= 0.15f) out.space()
            is MathAtom -> out.text(node.text, atomStyle(node))
            is MathFraction -> emitFraction(node, compact, out)
            is MathSqrt -> emitSqrt(node, compact, out)
            is MathScripts -> emitScripts(node, compact, out)
            is MathDelimited -> emitDelimited(node, compact, out)
            is MathMatrix -> emitMatrix(node, compact, out)
            is MathUnderOver -> emitUnderOver(node, compact, out)
            is MathAccent -> emitAccent(node, compact, out)
        }
    }

    private fun emitRow(children: List<MathNode>, compact: Boolean, out: RunBuilder) {
        var previousTrailing: MathAtomKind? = null
        var previousNode: MathNode? = null
        var pendingSpace = 0f
        for (child in children) {
            if (child is MathSpace) {
                pendingSpace += child.em
                continue
            }
            val leading = mathLeadingAtomKind(child)
            var gapEm = pendingSpace
            pendingSpace = 0f
            if (!compact) {
                gapEm += MathSpacing.spacingLeft(leading) + MathSpacing.spacingRight(previousTrailing)
                if (mathNeedsFollowingGap(previousNode) && leading != MathAtomKind.OPEN) {
                    gapEm += MathSpacing.FUNCTION_GAP_EM
                }
            }
            if (gapEm >= 0.15f && out.isNotEmpty()) out.space()
            emit(child, compact, out)
            previousTrailing = mathTrailingAtomKind(child)
            previousNode = child
        }
    }

    private fun atomStyle(atom: MathAtom): MathTextStyle = when (atom.fontStyle) {
        MathFontStyle.BOLD -> MathTextStyle.BOLD
        MathFontStyle.ITALIC -> MathTextStyle.ITALIC
        MathFontStyle.MONO -> MathTextStyle.MONO
        MathFontStyle.ROMAN, MathFontStyle.BLACKBOARD, MathFontStyle.SCRIPT -> MathTextStyle.UPRIGHT
        MathFontStyle.DEFAULT -> when (atom.kind) {
            MathAtomKind.TEXT -> MathTextStyle.TEXT
            MathAtomKind.VARIABLE -> MathTextStyle.ITALIC
            else -> MathTextStyle.UPRIGHT
        }
    }

    private fun emitDelimited(node: MathDelimited, compact: Boolean, out: RunBuilder) {
        val body = node.body
        if (body is MathFraction && !body.hasBar && node.open == "(" && node.close == ")") {
            // \binom：直接写成 C(n, k)，不再套一层括号
            emitFraction(body, compact, out)
            return
        }
        node.open?.let { out.text(it, MathTextStyle.UPRIGHT) }
        emit(body, compact, out)
        node.close?.let { out.text(it, MathTextStyle.UPRIGHT) }
    }

    private fun emitFraction(node: MathFraction, compact: Boolean, out: RunBuilder) {
        if (!node.hasBar) {
            // 二项式系数：线性化为 C(n, k)
            out.text("C(", MathTextStyle.UPRIGHT)
            emit(node.numerator, compact = false, out = out)
            out.text(", ", MathTextStyle.UPRIGHT)
            emit(node.denominator, compact = false, out = out)
            out.text(")", MathTextStyle.UPRIGHT)
            return
        }
        val wrapNumerator = needsDelimiterParens(node.numerator)
        if (wrapNumerator) out.text("(", MathTextStyle.UPRIGHT)
        emit(node.numerator, compact = false, out = out)
        if (wrapNumerator) out.text(")", MathTextStyle.UPRIGHT)
        out.text("/", MathTextStyle.UPRIGHT)
        val wrapDenominator = needsDelimiterParens(node.denominator)
        if (wrapDenominator) out.text("(", MathTextStyle.UPRIGHT)
        emit(node.denominator, compact = false, out = out)
        if (wrapDenominator) out.text(")", MathTextStyle.UPRIGHT)
    }

    /** 原子操作数（单个符号、数字、带上下标的简单底数、自带括号的结构）在 / 与 √ 后不需要再加括号。 */
    private fun isAtomicOperand(node: MathNode): Boolean = when (node) {
        is MathAtom -> node.kind != MathAtomKind.BINARY && node.kind != MathAtomKind.RELATION
        is MathScripts -> isAtomicOperand(node.base)
        is MathAccent -> isAtomicOperand(node.body)
        is MathSqrt, is MathDelimited -> true
        is MathRow -> {
            val meaningful = node.children.filterNot { it is MathSpace }
            meaningful.size == 1 && isAtomicOperand(meaningful[0])
        }
        else -> false
    }

    private fun needsDelimiterParens(node: MathNode): Boolean = !isAtomicOperand(node) && node !is MathSqrt && node !is MathDelimited && !node.isEmptyMath()

    private fun emitSqrt(node: MathSqrt, compact: Boolean, out: RunBuilder) {
        val index = node.index
        if (index != null) {
            val indexText = plain(index, compact = true)
            val superscript = mapSuperscript(indexText)
            if (superscript != null) {
                out.text(superscript, MathTextStyle.UPRIGHT)
                out.text("√", MathTextStyle.UPRIGHT)
            } else {
                out.text("√[", MathTextStyle.UPRIGHT)
                emit(index, compact = true, out = out)
                out.text("]", MathTextStyle.UPRIGHT)
            }
        } else {
            out.text("√", MathTextStyle.UPRIGHT)
        }
        val wrap = needsDelimiterParens(node.body)
        if (wrap) out.text("(", MathTextStyle.UPRIGHT)
        emit(node.body, compact, out)
        if (wrap) out.text(")", MathTextStyle.UPRIGHT)
    }

    private fun emitScripts(node: MathScripts, compact: Boolean, out: RunBuilder) {
        if (!node.base.isEmptyMath()) emit(node.base, compact, out)
        emitScriptParts(node.subscript, node.superscript, out)
    }

    private fun emitUnderOver(node: MathUnderOver, compact: Boolean, out: RunBuilder) {
        emit(node.base, compact, out)
        emitScriptParts(node.below, node.above, out)
    }

    /** 上下标线性化：下标在前（xᵢ²），优先 Unicode 上下标字符，无法映射时退回 `_(…)` / `^(…)`。 */
    private fun emitScriptParts(subscript: MathNode?, superscript: MathNode?, out: RunBuilder) {
        if (subscript != null) {
            val raw = plain(subscript, compact = true)
            val mapped = mapSubscript(raw)
            if (mapped != null) out.text(mapped, MathTextStyle.UPRIGHT) else out.text("_($raw)", MathTextStyle.UPRIGHT)
        }
        if (superscript != null) {
            val raw = plain(superscript, compact = true)
            val mapped = mapSuperscript(raw)
            if (mapped != null) out.text(mapped, MathTextStyle.UPRIGHT) else out.text("^($raw)", MathTextStyle.UPRIGHT)
        }
    }

    private fun emitMatrix(node: MathMatrix, compact: Boolean, out: RunBuilder) {
        // 行内形态补全成对括号：cases 只有左花括号、rcases 只有右花括号
        val open = node.left ?: if (node.right == "}") "{" else null
        val close = node.right ?: if (node.left == "{") "}" else null
        open?.let { out.text(it, MathTextStyle.UPRIGHT) }
        node.rows.forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) out.text("; ", MathTextStyle.UPRIGHT)
            row.forEachIndexed { cellIndex, cell ->
                if (cellIndex > 0) {
                    // 前一格自带逗号（cases 里常见的 "x," 写法）时不再重复补逗号
                    val lastChar = out.lastTextChar()
                    out.text(if (lastChar == ',' || lastChar == ';') " " else ", ", MathTextStyle.UPRIGHT)
                }
                emit(cell, compact, out)
            }
        }
        close?.let { out.text(it, MathTextStyle.UPRIGHT) }
    }

    private fun emitAccent(node: MathAccent, compact: Boolean, out: RunBuilder) {
        emit(node.body, compact, out)
        val mark = when (node.kind) {
            MathAccentKind.HAT, MathAccentKind.WIDE_HAT -> "\u0302"
            MathAccentKind.BAR, MathAccentKind.OVERLINE -> "\u0304"
            MathAccentKind.UNDERLINE -> "\u0332"
            MathAccentKind.VEC, MathAccentKind.OVER_RIGHT_ARROW, MathAccentKind.UNDER_RIGHT_ARROW -> "\u20D7"
            MathAccentKind.OVER_LEFT_ARROW, MathAccentKind.UNDER_LEFT_ARROW -> "\u20D6"
            MathAccentKind.TILDE, MathAccentKind.WIDE_TILDE -> "\u0303"
            MathAccentKind.DOT -> "\u0307"
            MathAccentKind.DDOT -> "\u0308"
            MathAccentKind.CHECK -> "\u030C"
            MathAccentKind.BREVE -> "\u0306"
            MathAccentKind.ACUTE -> "\u0301"
            MathAccentKind.GRAVE -> "\u0300"
        }
        out.attach(mark)
    }

    // —— Unicode 上下标映射 ——

    private val Superscripts: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '−' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ', 'f' to 'ᶠ', 'g' to 'ᵍ', 'h' to 'ʰ', 'i' to 'ⁱ', 'j' to 'ʲ',
        'k' to 'ᵏ', 'l' to 'ˡ', 'm' to 'ᵐ', 'n' to 'ⁿ', 'o' to 'ᵒ', 'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ', 't' to 'ᵗ', 'u' to 'ᵘ',
        'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ',
        'A' to 'ᴬ', 'B' to 'ᴮ', 'D' to 'ᴰ', 'E' to 'ᴱ', 'G' to 'ᴳ', 'H' to 'ᴴ', 'I' to 'ᴵ', 'J' to 'ᴶ', 'K' to 'ᴷ', 'L' to 'ᴸ',
        'M' to 'ᴹ', 'N' to 'ᴺ', 'O' to 'ᴼ', 'P' to 'ᴾ', 'R' to 'ᴿ', 'T' to 'ᵀ', 'U' to 'ᵁ', 'V' to 'ⱽ', 'W' to 'ᵂ',
        '′' to '′', '″' to '″', '*' to '*'
    )

    private val Subscripts: Map<Char, Char> = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '−' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ',
        'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ',
        'β' to 'ᵦ', 'γ' to 'ᵧ', 'ρ' to 'ᵨ', 'φ' to 'ᵩ', 'χ' to 'ᵪ'
    )

    /** 整串都能映射时返回 Unicode 上下标串；有任一字符无法映射则返回 null（调用方走 `_()` / `^()` 回退）。 */
    private fun mapScript(text: String, table: Map<Char, Char>): String? {
        if (text.isEmpty()) return null
        val builder = StringBuilder(text.length)
        for (ch in text) {
            val mapped = table[ch] ?: return null
            builder.append(mapped)
        }
        return builder.toString()
    }

    private fun mapSuperscript(text: String): String? = mapScript(text, Superscripts)

    private fun mapSubscript(text: String): String? = mapScript(text, Subscripts)

    // —— 运行段收集 ——

    private class RunBuilder {
        private val runs = ArrayList<MathTextRun>()

        fun isNotEmpty(): Boolean = runs.isNotEmpty()

        fun text(text: String, style: MathTextStyle) {
            if (text.isEmpty()) return
            val last = runs.lastOrNull()
            if (last != null && last.style == style) {
                runs[runs.size - 1] = MathTextRun(last.text + text, style)
            } else {
                runs.add(MathTextRun(text, style))
            }
        }

        fun space() = text(" ", MathTextStyle.UPRIGHT)

        /** 把组合用字符（重音符号）贴到上一段文本末尾，保持与主体同一字体样式。 */
        fun attach(text: String) {
            if (text.isEmpty()) return
            val last = runs.lastOrNull()
            if (last != null) {
                runs[runs.size - 1] = MathTextRun(last.text + text, last.style)
            } else {
                runs.add(MathTextRun(text, MathTextStyle.UPRIGHT))
            }
        }

        fun lastTextChar(): Char? = runs.lastOrNull()?.text?.lastOrNull()

        fun result(): List<MathTextRun> = runs
    }
}
