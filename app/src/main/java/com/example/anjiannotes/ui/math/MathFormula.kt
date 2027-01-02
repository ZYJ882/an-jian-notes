package com.example.anjiannotes.ui.math

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.anjiannotes.ui.LocalMarkdownFontFamily

/**
 * Compose 侧的字形测量适配：把 [MathGlyphStyle] 翻译成 TextStyle，用 [TextMeasurer] 量出
 * 文本布局后交给排版引擎（[MathLayoutEngine]），最终以 [drawText] 画到 Canvas 上。
 *
 * 这样公式与正文共享同一套字体解析与字号缩放，且不依赖任何在线服务或第三方渲染库。
 */
private class ComposeMathGlyphMeasurer(
    private val textMeasurer: TextMeasurer,
    private val baseFontSize: TextUnit,
    private val serifFamily: FontFamily,
    private val bodyFamily: FontFamily,
    private val color: Color
) : MathGlyphMeasurer<TextLayoutResult> {
    override fun measure(text: String, style: MathGlyphStyle): MeasuredGlyph<TextLayoutResult> {
        val family = when (style.font) {
            MathGlyphFont.SERIF -> serifFamily
            MathGlyphFont.MONO -> FontFamily.Monospace
            MathGlyphFont.TEXT -> bodyFamily
        }
        val textStyle = TextStyle(
            fontFamily = family,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            fontSize = (baseFontSize.value * style.fontSizeScale).coerceAtLeast(5f).sp,
            color = color
        )
        val result = textMeasurer.measure(
            text = text,
            style = textStyle,
            overflow = TextOverflow.Visible,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints()
        )
        val ascent = result.firstBaseline.coerceAtLeast(0f)
        return MeasuredGlyph(result, result.size.width.toFloat(), result.size.height.toFloat(), ascent)
    }
}

/**
 * 结构化排版一条 LaTeX 公式（独立公式用）。
 *
 * - 内容比可用宽度窄时水平居中；比可用宽度宽时改为横向滚动，不裁切、不缩小；
 * - 解析 / 测量失败时退回等宽源码展示，笔记内容始终可见；
 * - 排版结果按（源码、字号、颜色、字族、密度）记忆化：滚动、重组不会重复测量。
 */
@Composable
internal fun MathFormula(
    latex: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 19.sp,
    color: Color = MaterialTheme.colorScheme.onSurface,
    serifFamily: FontFamily = FontFamily.Serif,
    bodyFontFamily: FontFamily = FontFamily.SansSerif
) {
    if (latex.isBlank()) return
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val basePx = with(density) { fontSize.toPx() }
    val typeset: MathTypesetResult<TextLayoutResult>? = remember(latex, fontSize, color, serifFamily, bodyFontFamily, density, layoutDirection) {
        runCatching {
            val measurer = ComposeMathGlyphMeasurer(textMeasurer, fontSize, serifFamily, bodyFontFamily, color)
            MathLayoutEngine(measurer, basePx).layout(MathLatexParser.parse(latex))
        }.getOrNull()
    }
    if (typeset == null) {
        // 兜底：排版失败时显示等宽源码，绝不让整篇预览崩掉
        Text(
            text = latex,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = modifier
        )
        return
    }
    if (typeset.glyphs.isEmpty() && typeset.rules.isEmpty()) return
    val widthDp = with(density) { typeset.width.toDp() }
    val heightDp = with(density) { typeset.height.toDp() }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fits = widthDp <= maxWidth
        if (fits) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                MathCanvas(typeset, color, Modifier.size(widthDp, heightDp))
            }
        } else {
            // 超宽公式：横向滚动，起点左对齐（不居中，避免首屏只看到中间一截）
            Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                MathCanvas(typeset, color, Modifier.size(widthDp, heightDp))
            }
        }
    }
}

@Composable
private fun MathCanvas(
    typeset: MathTypesetResult<TextLayoutResult>,
    color: Color,
    modifier: Modifier
) {
    Canvas(modifier = modifier) {
        typeset.rules.forEach { rule ->
            drawRect(
                color = color,
                topLeft = Offset(rule.left, rule.top),
                size = Size(rule.width.coerceAtLeast(0f), rule.thickness.coerceAtLeast(0f))
            )
        }
        typeset.glyphs.forEach { placed ->
            drawText(textLayoutResult = placed.glyph, topLeft = Offset(placed.x, placed.y))
        }
    }
}

/** Markdown 独立公式块：与正文同宽区域居中（或超宽滚动）显示，上下留少量呼吸空间。 */
@Composable
internal fun MathBlockView(latex: String, modifier: Modifier = Modifier) {
    if (latex.isBlank()) return
    MathFormula(
        latex = latex,
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        fontSize = 19.sp,
        color = MaterialTheme.colorScheme.onSurface,
        serifFamily = FontFamily.Serif,
        bodyFontFamily = LocalMarkdownFontFamily.current
    )
}
