package com.example.anjiannotes.ui.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 公式定界符识别契约：
 * - `$…$`、`$$…$$`、`\(…\)`、`\[…\]`、```math 围栏都会被识别；
 * - 单个 `$` 收紧边界：价格写法（$5，$6 / $123.50）与转义的 `\$` 不算公式。
 */
class MathNotationTest {

    @Test
    fun containsMath_recognizesAllDelimiterForms() {
        assertTrue(MathNotation.containsMath("普通文字\n\$\$\\sin(\\alpha)\$\$"))
        assertTrue(MathNotation.containsMath("公式 \$\$E=mc^2\$\$ 结束"))
        assertTrue(MathNotation.containsMath("\\[x^2\\]"))
        assertTrue(MathNotation.containsMath("行内 \\(x\\) 公式"))
        assertTrue(MathNotation.containsMath("```math\nx^2\n```"))
        assertTrue(MathNotation.containsMath("设 \$x\$ 为未知数"))
        assertTrue(MathNotation.containsMath("看 \$x+1\$ 这里"))
        assertFalse(MathNotation.containsMath("```kotlin\nval x = 1\n```"))
        assertFalse(MathNotation.containsMath("普通文字，没有公式"))
    }

    @Test
    fun containsMath_keepsCurrencyTextPlain() {
        assertFalse(MathNotation.containsMath("价格 \$5，售价 \$6"))
        assertFalse(MathNotation.containsMath("合计 \$123.50"))
        assertFalse(MathNotation.containsMath("价格 \$5\$ 元"))
        assertFalse(MathNotation.containsMath("价格 \\\$5 美元"))
        assertFalse(MathNotation.containsMath("共 5\$ 和 \$6"))
        assertFalse(MathNotation.containsMath("只有 \$x"))
    }

    @Test
    fun inlineDollarBoundaries_matchMathRules() {
        // 开头 $ 后不能是空白
        assertFalse(MathNotation.canOpenInlineDollar("a \$ x\$", 2, 7))
        // 结尾 $ 前不能是空白、后不能是数字
        assertEquals(8, MathNotation.findInlineDollarClose("a \$x + y\$ b", 3, 11))
        assertEquals(-1, MathNotation.findInlineDollarClose("a \$x \$ b", 3, 8))
        assertEquals(-1, MathNotation.findInlineDollarClose("\$x\$2", 1, 4))
        // 跨行不成立
        assertEquals(-1, MathNotation.findInlineDollarClose("\$x\ny\$", 1, 5))
    }

    @Test
    fun previewLinearization_replacesDisplayMathWithUnicode() {
        assertEquals("前文 1/2 后文", MathNotation.linearizeDisplayMathForPreview("前文 \$\$\\frac{1}{2}\$\$ 后文").trim())
        assertEquals("∑ᵢ₌₁ⁿ i", MathNotation.linearizeDisplayMathForPreview("\\[\\sum_{i=1}^n i\\]").trim())
        assertEquals("x²", MathNotation.linearizeDisplayMathForPreview("```math\nx^2\n```").trim())
        // 行内公式不在这里处理，保持原样交给行内解析器
        assertEquals("看 \$x^2\$ 这里", MathNotation.linearizeDisplayMathForPreview("看 \$x^2\$ 这里"))
        assertEquals("没有公式", MathNotation.linearizeDisplayMathForPreview("没有公式"))
    }

    @Test
    fun mathFenceLanguages_areRecognized() {
        assertTrue(MathNotation.isMathFenceLanguage("math"))
        assertTrue(MathNotation.isMathFenceLanguage("LaTeX"))
        assertTrue(MathNotation.isMathFenceLanguage("katex"))
        assertFalse(MathNotation.isMathFenceLanguage("kotlin"))
        assertFalse(MathNotation.isMathFenceLanguage(""))
    }
}
