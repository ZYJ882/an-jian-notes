package com.example.anjiannotes.ui.math

/**
 * 公式排版引擎（纯 Kotlin，不依赖 Compose / Android）。
 *
 * 采用简化的 TeX 盒模型：每个节点排成一个「盒子」，记录宽、基线以上的高度（ascent）与
 * 基线以下的高度（descent），子节点用相对左边缘与基线的坐标记录字形与线段（分数线、根号上划线、
 * 上下划线）。字形本身由外部 [MathGlyphMeasurer] 测量（Compose 侧用 TextMeasurer，
 * 单元测试用等宽假字形），因此整套排版计算可以在 JVM 上直接验证。
 *
 * 约定：坐标 y 向下为正，基线在 y = 0；「基线以上」为负。最终输出时整体平移 ascent 转为左上角原点。
 */
internal enum class MathGlyphFont { SERIF, MONO, TEXT }

/** 一次字形测量的输入：字号相对基准字号的倍率 + 斜体 / 粗体 / 字族。 */
internal data class MathGlyphStyle(
    val fontSizeScale: Float,
    val italic: Boolean,
    val bold: Boolean,
    val font: MathGlyphFont
)

internal class MeasuredGlyph<G>(val glyph: G, val width: Float, val height: Float, val ascent: Float)

internal interface MathGlyphMeasurer<G> {
    fun measure(text: String, style: MathGlyphStyle): MeasuredGlyph<G>
}

internal data class MathPlacedGlyph<G>(val glyph: G, val x: Float, val y: Float)

/** 需要单独绘制的线段（分数线 / 根号上划线 / 上下划线），坐标为左上角原点。 */
internal data class MathRuleRect(val left: Float, val top: Float, val width: Float, val thickness: Float)

internal class MathTypesetResult<G>(
    val width: Float,
    val height: Float,
    val glyphs: List<MathPlacedGlyph<G>>,
    val rules: List<MathRuleRect>
)

// —— 内部盒模型 ——

private class MathGlyphDraw<G>(val glyph: G, val x: Float, val y: Float)

private class MathRuleDraw(val left: Float, val top: Float, val width: Float, val thickness: Float)

private class MathBox<G>(
    val width: Float,
    val ascent: Float,
    val descent: Float,
    val glyphs: List<MathGlyphDraw<G>>,
    val rules: List<MathRuleDraw>
)

private fun <G> emptyMathBox(): MathBox<G> = MathBox(0f, 0f, 0f, emptyList(), emptyList())

private fun <G> MathBox<G>.shifted(dx: Float, dy: Float): MathBox<G> {
    if (dx == 0f && dy == 0f) return this
    return MathBox(
        width, ascent, descent,
        glyphs.map { MathGlyphDraw(it.glyph, it.x + dx, it.y + dy) },
        rules.map { MathRuleDraw(it.left + dx, it.top + dy, it.width, it.thickness) }
    )
}

internal class MathLayoutEngine<G>(
    private val measurer: MathGlyphMeasurer<G>,
    private val baseFontSizePx: Float
) {

    fun layout(root: MathNode): MathTypesetResult<G> {
        val box = layoutNode(root, 1f)
        val top = box.ascent
        val height = (box.ascent + box.descent).coerceAtLeast(1f)
        return MathTypesetResult(
            width = box.width.coerceAtLeast(1f),
            height = height,
            glyphs = box.glyphs.map { MathPlacedGlyph(it.glyph, it.x, it.y + top) },
            rules = box.rules.map { MathRuleRect(it.left, it.top + top, it.width, it.thickness) }
        )
    }

    // —— 基础辅助 ——

    private fun em(scale: Float): Float = baseFontSizePx * scale

    private fun addBox(
        targetGlyphs: MutableList<MathGlyphDraw<G>>,
        targetRules: MutableList<MathRuleDraw>,
        box: MathBox<G>,
        dx: Float,
        dy: Float
    ) {
        box.glyphs.forEach { targetGlyphs.add(MathGlyphDraw(it.glyph, it.x + dx, it.y + dy)) }
        box.rules.forEach { targetRules.add(MathRuleDraw(it.left + dx, it.top + dy, it.width, it.thickness)) }
    }

    /** 测量一段文本字形；ascent 取文本首行基线到顶部的距离。 */
    private fun glyphBox(text: String, style: MathGlyphStyle): MathBox<G> {
        if (text.isEmpty()) return emptyMathBox()
        val measured = measurer.measure(text, style)
        val height = measured.height.coerceAtLeast(0f)
        val ascent = measured.ascent.coerceIn(0f, height)
        return MathBox(
            width = measured.width.coerceAtLeast(0f),
            ascent = ascent,
            descent = (height - ascent).coerceAtLeast(0f),
            glyphs = listOf(MathGlyphDraw(measured.glyph, 0f, -ascent)),
            rules = emptyList()
        )
    }

    private fun displayText(atom: MathAtom): String = when (atom.text) {
        "-" -> "−"
        "*" -> "∗"
        else -> atom.text
    }

    private fun styleFor(atom: MathAtom, scale: Float): MathGlyphStyle {
        val italic = when (atom.fontStyle) {
            MathFontStyle.ITALIC -> true
            MathFontStyle.BOLD, MathFontStyle.ROMAN, MathFontStyle.MONO, MathFontStyle.BLACKBOARD, MathFontStyle.SCRIPT -> false
            MathFontStyle.DEFAULT -> atom.kind == MathAtomKind.VARIABLE
        }
        val font = when {
            atom.fontStyle == MathFontStyle.MONO -> MathGlyphFont.MONO
            atom.kind == MathAtomKind.TEXT -> MathGlyphFont.TEXT
            else -> MathGlyphFont.SERIF
        }
        return MathGlyphStyle(
            fontSizeScale = scale,
            italic = italic,
            bold = atom.fontStyle == MathFontStyle.BOLD,
            font = font
        )
    }

    // —— 节点分派 ——

    private fun layoutNode(node: MathNode, scale: Float): MathBox<G> = when (node) {
        is MathRow -> layoutRow(node.children, scale)
        is MathSpace -> MathBox((em(scale) * node.em).coerceAtLeast(0f), 0f, 0f, emptyList(), emptyList())
        is MathAtom -> layoutAtom(node, scale)
        is MathFraction -> layoutFraction(node, scale)
        is MathSqrt -> layoutSqrt(node, scale)
        is MathScripts -> layoutScripts(node, scale)
        is MathDelimited -> layoutDelimited(node, scale)
        is MathMatrix -> layoutMatrix(node, scale)
        is MathUnderOver -> layoutUnderOver(node, scale)
        is MathAccent -> layoutAccent(node, scale)
    }

    private fun layoutRow(children: List<MathNode>, scale: Float): MathBox<G> {
        if (children.isEmpty()) return emptyMathBox()
        val em = em(scale)
        val placements = ArrayList<Pair<MathBox<G>, Float>>(children.size)
        var previousNode: MathNode? = null
        var previousTrailing: MathAtomKind? = null
        var pendingGap = 0f
        for (child in children) {
            if (child is MathSpace) {
                pendingGap += em * child.em
                continue
            }
            val leading = mathLeadingAtomKind(child)
            var gap = pendingGap + MathSpacing.spacingLeft(leading) * em + MathSpacing.spacingRight(previousTrailing) * em
            if (mathNeedsFollowingGap(previousNode) && leading != MathAtomKind.OPEN) {
                gap += MathSpacing.FUNCTION_GAP_EM * em
            }
            if (placements.isEmpty()) gap = 0f // 行首不留运算符间距
            val box = layoutNode(child, scale)
            placements.add(box to gap)
            pendingGap = 0f
            previousNode = child
            previousTrailing = mathTrailingAtomKind(child)
        }
        var width = 0f
        var ascent = 0f
        var descent = 0f
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        for ((box, gap) in placements) {
            width += gap
            addBox(glyphs, rules, box, width, 0f)
            width += box.width
            if (box.ascent > ascent) ascent = box.ascent
            if (box.descent > descent) descent = box.descent
        }
        return MathBox(width, ascent, descent, glyphs, rules)
    }

    private fun layoutAtom(atom: MathAtom, scale: Float): MathBox<G> =
        glyphBox(displayText(atom), styleFor(atom, scale))

    private fun layoutFraction(node: MathFraction, scale: Float): MathBox<G> {
        if (node.numerator.isEmptyMath() && node.denominator.isEmptyMath()) return emptyMathBox()
        val innerScale = if (scale > 0.85f) scale * 0.84f else scale * 0.96f
        val numerator = layoutNode(node.numerator, innerScale)
        val denominator = layoutNode(node.denominator, innerScale)
        val emValue = em(scale)
        val axis = 0.26f * emValue
        val gap = 0.14f * emValue
        val thickness = (0.055f * emValue).coerceAtLeast(1f)
        val barHalf = if (node.hasBar) thickness / 2f else 0f
        val sidePadding = 0.1f * emValue
        val width = maxOf(numerator.width, denominator.width) + sidePadding * 2f
        // 分子基线：让分子底部落在分数线（或数学轴）上方 gap 处
        val numeratorBaseline = -(axis + barHalf + gap) + numerator.descent
        val denominatorBaseline = (-axis + barHalf + gap) + denominator.ascent
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        addBox(glyphs, rules, numerator, (width - numerator.width) / 2f, numeratorBaseline)
        addBox(glyphs, rules, denominator, (width - denominator.width) / 2f, denominatorBaseline)
        if (node.hasBar) {
            rules.add(MathRuleDraw(0f, -axis - thickness / 2f, width, thickness))
        }
        val top = minOf(numeratorBaseline - numerator.ascent, denominatorBaseline - denominator.ascent, if (node.hasBar) -axis - thickness / 2f else Float.MAX_VALUE)
        val bottom = maxOf(numeratorBaseline + numerator.descent, denominatorBaseline + denominator.descent, if (node.hasBar) -axis + thickness / 2f else -Float.MAX_VALUE)
        return MathBox(width, (-top).coerceAtLeast(0f), bottom.coerceAtLeast(0f), glyphs, rules)
    }

    private fun layoutSqrt(node: MathSqrt, scale: Float): MathBox<G> {
        if (node.body.isEmptyMath()) return emptyMathBox()
        val body = layoutNode(node.body, scale)
        val emValue = em(scale)
        val clearance = 0.1f * emValue
        val thickness = (0.05f * emValue).coerceAtLeast(1f)
        val index = node.index?.let { layoutNode(it, scale * 0.55f) }
        val indexWidth = index?.width ?: 0f
        val bodyHeight = (body.ascent + body.descent).coerceAtLeast(1f)
        val totalTop = -(body.ascent + clearance + thickness)
        val contentHeight = body.descent - totalTop
        // 根号字形按正文高度放大：先测当前字号下的高度，再按比例放大到覆盖整段内容
        val probe = measurer.measure("√", MathGlyphStyle(scale, italic = false, bold = false, font = MathGlyphFont.SERIF))
        val probeHeight = probe.height.coerceAtLeast(1f)
        val factor = ((contentHeight + clearance * 0.5f) / probeHeight).coerceIn(1f, 4.5f)
        val radical = if (factor > 1.03f) {
            measurer.measure("√", MathGlyphStyle(scale * factor, italic = false, bold = false, font = MathGlyphFont.SERIF))
        } else {
            probe
        }
        val radicalHeight = radical.height.coerceAtLeast(1f)
        val radicalAscent = radical.ascent.coerceIn(0f, radicalHeight)
        val radicalWidth = radical.width.coerceAtLeast(0f)
        val radicalTop = body.descent - radicalHeight + clearance * 0.25f
        val radicalLeft = if (index != null) (indexWidth * 0.5f).coerceAtLeast(0f) else 0f
        val bodyLeft = radicalLeft + radicalWidth * 0.95f + 0.03f * emValue
        val width = maxOf(bodyLeft + body.width, radicalLeft + radicalWidth, indexWidth)
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        glyphs.add(MathGlyphDraw(radical.glyph, radicalLeft, radicalTop))
        addBox(glyphs, rules, body, bodyLeft, 0f)
        val overlineLeft = radicalLeft + radicalWidth * 0.6f
        rules.add(MathRuleDraw(overlineLeft, totalTop, width - overlineLeft, thickness))
        var ascent = -totalTop
        if (index != null) {
            // 根指数压在根号左上：基线略低于上划线顶，使其底边与上划线相接
            val indexBaseline = totalTop + 0.02f * emValue
            addBox(glyphs, rules, index, 0f, indexBaseline)
            ascent = maxOf(ascent, -(indexBaseline - index.ascent))
        }
        return MathBox(width, ascent.coerceAtLeast(0f), body.descent.coerceAtLeast(0f), glyphs, rules)
    }

    private fun layoutScripts(node: MathScripts, scale: Float): MathBox<G> {
        val base = layoutNode(node.base, scale)
        val scriptScale = if (scale > 0.8f) scale * 0.7f else scale * 0.58f
        val emValue = em(scale)
        val supShift = 0.42f * emValue
        val subShift = 0.16f * emValue
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        addBox(glyphs, rules, base, 0f, 0f)
        var width = base.width
        var ascent = base.ascent
        var descent = base.descent
        val sup = node.superscript?.let { layoutNode(it, scriptScale) }
        val sub = node.subscript?.let { layoutNode(it, scriptScale) }
        val scriptWidth = maxOf(sup?.width ?: 0f, sub?.width ?: 0f)
        if (scriptWidth > 0f) width = base.width + scriptWidth + 0.03f * emValue
        if (sup != null) {
            addBox(glyphs, rules, sup, base.width, -supShift)
            ascent = maxOf(ascent, supShift + sup.ascent)
            descent = maxOf(descent, sup.descent - supShift)
        }
        if (sub != null) {
            addBox(glyphs, rules, sub, base.width, subShift)
            ascent = maxOf(ascent, sub.ascent - subShift)
            descent = maxOf(descent, subShift + sub.descent)
        }
        return MathBox(width, ascent.coerceAtLeast(0f), descent.coerceAtLeast(0f), glyphs, rules)
    }

    private fun layoutDelimited(node: MathDelimited, scale: Float): MathBox<G> {
        val body = layoutNode(node.body, scale)
        return wrapWithDelimiters(body, node.open, node.close, scale)
    }

    /** 给一段内容套上按内容高度缩放、并以数学轴居中的定界符（\left…\right、矩阵与分段函数共用）。 */
    private fun wrapWithDelimiters(body: MathBox<G>, open: String?, close: String?, scale: Float): MathBox<G> {
        val emValue = em(scale)
        val axis = 0.26f * emValue
        val targetHeight = maxOf(body.ascent + body.descent, emValue * 1.05f)
        val openBox = open?.let { delimiterBox(it, scale, targetHeight) }
        val closeBox = close?.let { delimiterBox(it, scale, targetHeight) }
        val gap = 0.04f * emValue
        val openWidth = openBox?.width ?: 0f
        val closeWidth = closeBox?.width ?: 0f
        val openGap = if (openBox != null) gap else 0f
        val closeGap = if (closeBox != null) gap else 0f
        val width = openWidth + openGap + body.width + closeGap + closeWidth
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        var ascent = body.ascent
        var descent = body.descent
        if (openBox != null) {
            val dy = centerOnAxisOffset(openBox, axis)
            addBox(glyphs, rules, openBox, 0f, dy)
            ascent = maxOf(ascent, -(dy - openBox.ascent))
            descent = maxOf(descent, dy + openBox.descent)
        }
        addBox(glyphs, rules, body, openWidth + openGap, 0f)
        if (closeBox != null) {
            val dy = centerOnAxisOffset(closeBox, axis)
            addBox(glyphs, rules, closeBox, openWidth + openGap + body.width + closeGap, dy)
            ascent = maxOf(ascent, -(dy - closeBox.ascent))
            descent = maxOf(descent, dy + closeBox.descent)
        }
        return MathBox(width, ascent.coerceAtLeast(0f), descent.coerceAtLeast(0f), glyphs, rules)
    }

    /** 让盒子垂直中心落在数学轴（基线以上 axis）上所需的向下平移量。 */
    private fun centerOnAxisOffset(box: MathBox<G>, axis: Float): Float =
        (box.ascent - box.descent) / 2f - axis

    private fun delimiterBox(text: String, scale: Float, targetHeight: Float): MathBox<G> {
        val style = MathGlyphStyle(scale, italic = false, bold = false, font = MathGlyphFont.SERIF)
        val probe = measurer.measure(text, style)
        val naturalHeight = probe.height.coerceAtLeast(1f)
        if (naturalHeight >= targetHeight) return glyphBox(text, style)
        val factor = (targetHeight / naturalHeight).coerceIn(1f, 4.5f)
        return glyphBox(text, MathGlyphStyle(scale * factor, italic = false, bold = false, font = MathGlyphFont.SERIF))
    }

    private fun layoutMatrix(node: MathMatrix, scale: Float): MathBox<G> {
        val columnCount = node.rows.maxOfOrNull { it.size } ?: 0
        val rowCount = node.rows.size
        if (columnCount == 0 || rowCount == 0) return wrapWithDelimiters(emptyMathBox(), node.left, node.right, scale)
        val cellScale = if (scale > 0.85f) scale * 0.88f else scale * 0.96f
        val emValue = em(scale)
        val columnGap = 0.7f * emValue
        val rowGap = 0.32f * emValue
        val cells: List<List<MathBox<G>>> = node.rows.map { row ->
            List(columnCount) { column ->
                row.getOrNull(column)?.let { layoutNode(it, cellScale) } ?: emptyMathBox()
            }
        }
        val columnWidths = FloatArray(columnCount) { column -> cells.maxOf { row -> row[column].width } }
        val rowAscents = FloatArray(rowCount) { row -> cells[row].maxOf { it.ascent } }
        val rowDescents = FloatArray(rowCount) { row -> cells[row].maxOf { it.descent } }
        val contentWidth = columnWidths.sum() + columnGap * (columnCount - 1)
        val contentHeight = rowAscents.sum() + rowDescents.sum() + rowGap * (rowCount - 1)
        val axis = 0.26f * emValue
        val top = -axis - contentHeight / 2f
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        var y = top
        for (row in 0 until rowCount) {
            val baseline = y + rowAscents[row]
            var x = 0f
            for (column in 0 until columnCount) {
                val cell = cells[row][column]
                val cellX = when (node.columnAlign) {
                    MathColumnAlign.LEFT -> x
                    MathColumnAlign.CENTER -> x + (columnWidths[column] - cell.width) / 2f
                    MathColumnAlign.RIGHT -> x + (columnWidths[column] - cell.width)
                }
                addBox(glyphs, rules, cell, cellX, baseline)
                x += columnWidths[column] + columnGap
            }
            y += rowAscents[row] + rowDescents[row] + rowGap
        }
        val matrixBox = MathBox(
            width = contentWidth,
            ascent = (-top).coerceAtLeast(0f),
            descent = (top + contentHeight).coerceAtLeast(0f),
            glyphs = glyphs,
            rules = rules
        )
        return wrapWithDelimiters(matrixBox, node.left, node.right, scale)
    }

    private fun layoutUnderOver(node: MathUnderOver, scale: Float): MathBox<G> {
        val base = layoutNode(node.base, scale)
        val limitScale = if (scale > 0.8f) scale * 0.7f else scale * 0.58f
        val above = node.above?.let { layoutNode(it, limitScale) }
        val below = node.below?.let { layoutNode(it, limitScale) }
        val emValue = em(scale)
        val axis = 0.26f * emValue
        val gap = 0.1f * emValue
        val width = maxOf(base.width, above?.width ?: 0f, below?.width ?: 0f)
        val baseShift = centerOnAxisOffset(base, axis)
        val baseTop = baseShift - base.ascent
        val baseBottom = baseShift + base.descent
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        addBox(glyphs, rules, base, (width - base.width) / 2f, baseShift)
        var top = baseTop
        var bottom = baseBottom
        if (above != null) {
            val aboveShift = baseTop - gap - above.descent
            addBox(glyphs, rules, above, (width - above.width) / 2f, aboveShift)
            top = minOf(top, aboveShift - above.ascent)
        }
        if (below != null) {
            val belowShift = baseBottom + gap + below.ascent
            addBox(glyphs, rules, below, (width - below.width) / 2f, belowShift)
            bottom = maxOf(bottom, belowShift + below.descent)
        }
        return MathBox(width, (-top).coerceAtLeast(0f), bottom.coerceAtLeast(0f), glyphs, rules)
    }

    private fun layoutAccent(node: MathAccent, scale: Float): MathBox<G> {
        val body = layoutNode(node.body, scale)
        val emValue = em(scale)
        val clearance = 0.08f * emValue
        val thickness = (0.05f * emValue).coerceAtLeast(1f)
        val glyphs = ArrayList<MathGlyphDraw<G>>()
        val rules = ArrayList<MathRuleDraw>()
        addBox(glyphs, rules, body, 0f, 0f)
        var width = body.width
        var ascent = body.ascent
        var descent = body.descent
        when (node.kind) {
            MathAccentKind.OVERLINE -> {
                rules.add(MathRuleDraw(0f, -body.ascent - clearance - thickness, body.width, thickness))
                ascent = body.ascent + clearance + thickness
            }
            MathAccentKind.UNDERLINE -> {
                rules.add(MathRuleDraw(0f, body.descent + clearance, body.width, thickness))
                descent = body.descent + clearance + thickness
            }
            else -> {
                val symbol = accentSymbol(node.kind)
                if (symbol != null) {
                    val accentScale = (scale * 0.72f).coerceAtLeast(0.5f)
                    val accent = glyphBox(symbol, MathGlyphStyle(accentScale, italic = false, bold = false, font = MathGlyphFont.SERIF))
                    width = maxOf(body.width, accent.width)
                    val accentX = (width - accent.width) / 2f
                    val accentBaseline = -body.ascent - clearance - accent.descent
                    addBox(glyphs, rules, accent, accentX, accentBaseline)
                    ascent = maxOf(ascent, -(accentBaseline - accent.ascent))
                }
            }
        }
        return MathBox(width, ascent.coerceAtLeast(0f), descent.coerceAtLeast(0f), glyphs, rules)
    }

    /** 重音符号选用 Unicode 组合 / 间距修饰符，比 ASCII 的 ^ ~ 更贴字形。 */
    private fun accentSymbol(kind: MathAccentKind): String? = when (kind) {
        MathAccentKind.HAT -> "\u02C6"      // ˆ
        MathAccentKind.WIDE_HAT -> "\u02C6"
        MathAccentKind.BAR -> "\u00AF"      // ¯
        MathAccentKind.VEC, MathAccentKind.OVER_RIGHT_ARROW -> "→"
        MathAccentKind.OVER_LEFT_ARROW -> "←"
        MathAccentKind.UNDER_RIGHT_ARROW -> "→"
        MathAccentKind.UNDER_LEFT_ARROW -> "←"
        MathAccentKind.TILDE -> "\u02DC"    // ˜
        MathAccentKind.WIDE_TILDE -> "\u02DC"
        MathAccentKind.DOT -> "\u02D9"      // ˙
        MathAccentKind.DDOT -> "\u00A8"     // ¨
        MathAccentKind.CHECK -> "\u02C7"    // ˇ
        MathAccentKind.BREVE -> "\u02D8"    // ˘
        MathAccentKind.ACUTE -> "\u00B4"    // ´
        MathAccentKind.GRAVE -> "\u0060"    // `
        MathAccentKind.OVERLINE, MathAccentKind.UNDERLINE -> null
    }
}
