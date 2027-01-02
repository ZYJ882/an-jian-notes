package com.example.anjiannotes.ui.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LaTeX 数学解析与行内线性化契约：
 * - 分式 / 根式 / 上下标 / 大型运算符 / 矩阵 / 分段函数 / 定界符 / 重音都能解析并输出可读文本；
 * - 运算符按 TeX 数学间距留空，上下标优先用 Unicode 上下标字符；
 * - 残缺输入不抛异常（解析器对脏输入是「尽力而为」）。
 */
class MathLatexParserTest {

    private fun linear(latex: String): String = MathLinearizer.text(latex)

    @Test
    fun fractionAndRoot_areLinearizedReadably() {
        assertEquals("1/2", linear("\\frac{1}{2}"))
        assertEquals("(-b ± √(b² - 4ac))/(2a)", linear("\\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}"))
        assertEquals("√(x + 1)", linear("\\sqrt{x+1}"))
        assertEquals("³√x", linear("\\sqrt[3]{x}"))
        // 不带花括号的单字符参数与 TeX 语义一致：\frac12 = 1/2
        assertEquals("1/2", linear("\\frac12"))
        assertEquals("√(a/b)", linear("\\sqrt{\\frac{a}{b}}"))
    }

    @Test
    fun scriptsAndLimits_useUnicodeScriptsAndCompactBodies() {
        assertEquals("x² + y² = r²", linear("x^2 + y^2 = r^2"))
        assertEquals("x₁ + x₂", linear("x_1 + x_2"))
        assertEquals("aₙ₊₁", linear("a_{n+1}"))
        assertEquals("∑ᵢ₌₁ⁿ i = (n(n + 1))/2", linear("\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}"))
        assertEquals("lim_(x→0) (sin x)/x = 1", linear("\\lim_{x \\to 0} \\frac{\\sin x}{x} = 1"))
        assertEquals("∫₀¹ x² dx", linear("\\int_0^1 x^2 \\, dx"))
        assertEquals("ℝⁿ", linear("\\mathbb{R}^n"))
    }

    @Test
    fun operatorsRelationsAndFunctions_keepTexSpacing() {
        assertEquals("sin(α + 2kπ) = sin α", linear("\\sin(\\alpha + 2k\\pi)=\\sin\\alpha"))
        assertEquals("tan(-α) = -tan α", linear("\\tan(-\\alpha)=-\\tan\\alpha"))
        assertEquals("k ∈ ℤ", linear("k\\in\\mathbb{Z}"))
        assertEquals("面积 = πr²", linear("\\text{面积} = \\pi r^2"))
        assertEquals("sgn(x)", linear("\\operatorname{sgn}(x)"))
    }

    @Test
    fun matricesCasesAndDelimiters_areSupported() {
        assertEquals("(a, b; c, d)", linear("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}"))
        assertEquals("[1, 0; 0, 1]", linear("\\begin{bmatrix} 1 & 0 \\\\ 0 & 1 \\end{bmatrix}"))
        assertEquals("{x, x ≥ 0; -x, x < 0}", linear("\\begin{cases} x, & x \\ge 0 \\\\ -x, & x < 0 \\end{cases}"))
        assertEquals("(a/b)²", linear("\\left( \\frac{a}{b} \\right)^2"))
        assertEquals("[0, 1)", linear("\\left[ 0, 1 \\right)"))
        assertEquals("{x|x > 0}", linear("\\left\\{ x \\middle| x > 0 \\right\\}"))
        assertEquals("C(n, k)", linear("\\binom{n}{k}"))
    }

    @Test
    fun accentsAndFonts_areApplied() {
        assertEquals("a⃗ · b⃗", linear("\\vec{a} \\cdot \\vec{b}"))
        assertEquals("AB\u0304", linear("\\overline{AB}"))
        assertEquals("x\u0302", linear("\\hat{x}"))
        assertEquals("ℒ", linear("\\mathcal{L}"))
        assertEquals("dx", linear("\\mathrm{d}x"))
        assertEquals("∉", linear("\\not\\in"))
    }

    @Test
    fun parser_buildsStructuredNodesRatherThanFlatText() {
        assertTrue(MathLatexParser.parse("\\frac{1}{2}") is MathFraction)
        assertTrue(MathLatexParser.parse("\\sqrt{x}") is MathSqrt)
        assertTrue(MathLatexParser.parse("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}") is MathMatrix)
        val sum = MathLatexParser.parse("\\sum_{i=1}^{n} i")
        assertTrue(sum is MathRow && sum.children.firstOrNull() is MathUnderOver)
        val script = MathLatexParser.parse("x^2")
        assertTrue(script is MathScripts)
    }

    @Test
    fun malformedInput_neverThrows() {
        val samples = listOf(
            "$", "$$", "\\", "{", "}", "^", "_", "\\frac", "\\frac{", "\\frac{1}", "\\sqrt[", "\\sqrt[]",
            "\\left(", "\\left( x", "\\right)", "\\begin{matrix}", "\\begin{matrix} a &", "\\end{matrix}",
            "\\text{", "\\text", "\\begin", "\\\\", "\\not", "\\mathbb", "a^", "a_", "{}", "{{{{",
            "\\begin{cases} a \\\\ \\end{cases}", "\\left( \\right", "\\sqrt[{x}]", "\\unknowncommand"
        )
        samples.forEach { sample ->
            // 只要不抛异常即可；结果允许退化（空串、缺括号等）
            val result = MathLinearizer.text(sample)
            assertTrue(result.length <= 64)
        }
    }
}
