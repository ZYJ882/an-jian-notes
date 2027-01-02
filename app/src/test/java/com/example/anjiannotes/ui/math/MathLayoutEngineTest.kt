package com.example.anjiannotes.ui.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 排版引擎（纯 Kotlin 盒模型）契约：
 * - 分式比同内容的行内文本更高，并画出一条分数线；
 * - 分式 / 根式 / 上下标 / 矩阵各自产生有限且非负的几何结果；
 * - 残缺输入也能得到有限布局（不出现 NaN / 负尺寸）。
 *
 * 用等宽假字形测量器替代 Compose 的 TextMeasurer，测试在 JVM 上直接运行。
 */
class MathLayoutEngineTest {

    private class FakeMeasurer : MathGlyphMeasurer<String> {
        override fun measure(text: String, style: MathGlyphStyle): MeasuredGlyph<String> {
            val px = 20f * style.fontSizeScale
            var width = 0f
            for (ch in text) {
                width += if (ch.code > 0x2E80) px else px * 0.55f
            }
            val height = px * 1.25f
            return MeasuredGlyph(text, width, height, px * 0.95f)
        }
    }

    private fun typeset(latex: String): MathTypesetResult<String> =
        MathLayoutEngine(FakeMeasurer(), 20f).layout(MathLatexParser.parse(latex))

    @Test
    fun fraction_isTallerThanPlainRow_andDrawsOneBar() {
        val fraction = typeset("\\frac{a}{b}")
        val plain = typeset("a b")
        assertTrue("分式应高于同内容的行内文本", fraction.height > plain.height)
        assertEquals(1, fraction.rules.size)
        assertTrue(fraction.rules.single().thickness >= 1f)
        assertTrue(fraction.width > 0f)
    }

    @Test
    fun sqrt_drawsRadicalAndOverline() {
        val sqrt = typeset("\\sqrt{x+1}")
        assertTrue(sqrt.glyphs.isNotEmpty())
        assertEquals(1, sqrt.rules.size)
        val bar = sqrt.rules.single()
        assertTrue(bar.width > 0f)
        // 上划线位于盒子内部（平移后坐标非负且不超过总高）
        assertTrue(bar.top >= 0f && bar.top < sqrt.height)
    }

    @Test
    fun scriptsAndLimits_extendBoxWithoutNegativeSizes() {
        val plain = typeset("x")
        val script = typeset("x^2")
        assertTrue(script.width > plain.width)
        assertTrue(script.height >= plain.height)
        val limit = typeset("\\sum_{i=1}^{n} i")
        assertTrue(limit.height > typeset("i").height)
        assertTrue(limit.width.isFinite() && limit.width > 0f)
    }

    @Test
    fun matrixPlacesEveryCellAndBothDelimiters() {
        val matrix = typeset("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}")
        // 括号 ( ) 两个字形 + 四个单元格各一个字形
        assertEquals(6, matrix.glyphs.size)
        assertTrue(matrix.width > typeset("a").width)
        assertTrue(matrix.height > typeset("a").height)
    }

    @Test
    fun casesStretchLeftBraceOnly() {
        val cases = typeset("\\begin{cases} x, & x \\ge 0 \\\\ -x, & x < 0 \\end{cases}")
        assertTrue(cases.glyphs.isNotEmpty())
        assertTrue(cases.height > typeset("x").height)
        assertTrue(cases.rules.isEmpty())
    }

    @Test
    fun malformedInput_producesFiniteLayout() {
        val samples = listOf(
            "\\frac", "\\frac{", "\\sqrt[", "\\sqrt[]", "\\left(", "\\begin{matrix}", "\\end{matrix}",
            "\\text{", "a^", "a_", "{}", "}", "\\not", "\\frac{}{}", "\\left(\\right)"
        )
        samples.forEach { latex ->
            val result = typeset(latex)
            assertTrue("width 非有限: $latex", result.width.isFinite() && result.width > 0f)
            assertTrue("height 非有限: $latex", result.height.isFinite() && result.height > 0f)
            assertTrue(result.glyphs.all { it.x.isFinite() && it.y.isFinite() })
            assertTrue(result.rules.all { it.left.isFinite() && it.top.isFinite() && it.width.isFinite() && it.thickness > 0f })
        }
    }
}
