package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * 内联 SVG 支持层的纯函数用例：data URI 解码、安全校验、行语法识别、摘要清洗与解析器集成。
 * AndroidSVG 的位图渲染依赖 android.graphics，不在 JVM 单测覆盖范围内。
 */
class SvgSupportTest {

    private fun base64Uri(svg: String): String {
        val encoded = Base64.getEncoder().encodeToString(svg.toByteArray(Charsets.UTF_8))
        return "data:image/svg+xml;base64,$encoded"
    }

    private fun utf8Uri(svg: String): String =
        "data:image/svg+xml," + svg.percentEncoded()

    private fun String.percentEncoded(): String = buildString {
        for (byte in toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt()
            if (c in '0'.code..'9'.code || c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code ||
                c in listOf('-', '.', '_', '~', '!', '*', '\'', '(', ')', ';', '/', '?', ':', '@', '=', '+', ',', '$', '#', '[', ']').map { it.code }
            ) append(c.toChar()) else append("%%%02X".format(c))
        }
    }

    private val validSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"80\" height=\"40\"><rect width=\"80\" height=\"40\" fill=\"teal\"/></svg>"

    // ---------- data URI 解码 ----------

    @Test
    fun base64DataUri_decodesToSvg() {
        val result = SvgSupport.parseSvgImageUri(base64Uri(validSvg), "图示")
        assertTrue(result is SvgParseResult.Success)
        assertEquals(validSvg, (result as SvgParseResult.Success).svg)
        assertEquals("图示", result.alt)
    }

    @Test
    fun utf8PercentEncodedDataUri_decodesToSvg() {
        val result = SvgSupport.parseSvgImageUri(utf8Uri(validSvg), "")
        assertTrue(result is SvgParseResult.Success)
        assertEquals(validSvg, (result as SvgParseResult.Success).svg)
    }

    @Test
    fun utf8Payload_plusSignStaysLiteral() {
        // data URI 里 '+' 是字面字符（URLDecoder 会错改为空格），这里必须保留。
        // 原实现用不含 '+' 的 validSvg 做断言，测试本身恒失败；这里改用载荷中确实带 '+' 的 SVG。
        val plusSvg = "<svg width=\"10\" height=\"10\"><!-- a+b --></svg>"
        val result = SvgSupport.parseSvgImageUri(utf8Uri(plusSvg), "")
        assertTrue(result is SvgParseResult.Success)
        assertEquals(plusSvg, (result as SvgParseResult.Success).svg)
        assertTrue(result.svg.contains("+"))
    }

    @Test
    fun invalidBase64_returnsInvalid() {
        val result = SvgSupport.parseSvgImageUri("data:image/svg+xml;base64,!!不是base64!!", "")
        assertTrue(result is SvgParseResult.Invalid)
    }

    @Test
    fun truncatedPercentEncoding_returnsInvalid() {
        val result = SvgSupport.parseSvgImageUri("data:image/svg+xml,%3Csvg%2", "")
        assertTrue(result is SvgParseResult.Invalid)
    }

    @Test
    fun nonHexPercentEscape_returnsInvalid() {
        // 旧实现的 "%2G" 会被 toIntOrNull(16) 放过或抛错，这里必须是明确的非法
        assertNull(SvgSupport.decodePercentEncoded("%2G"))
        assertNull(SvgSupport.decodePercentEncoded("%-1"))
        assertEquals("+", SvgSupport.decodePercentEncoded("+"))
        assertTrue(SvgSupport.parseSvgImageUri("data:image/svg+xml,%3Csvg%2G", "") is SvgParseResult.Invalid)
    }

    @Test
    fun nonSvgDataUri_returnsInvalid() {
        assertTrue(SvgSupport.parseSvgImageUri("data:image/png;base64,AAAA", "") is SvgParseResult.Invalid)
        assertTrue(SvgSupport.parseSvgImageUri("https://example.com/a.svg", "") is SvgParseResult.Invalid)
    }

    @Test
    fun oversizeDataUri_rejectedBeforeDecoding() {
        // 解码前先按编码后长度拒绝：避免超长 base64 / 百分号载荷先分配内存再被拒绝
        val huge = "data:image/svg+xml;base64," + "A".repeat(SvgSupport.MAX_SVG_URI_LENGTH + 16)
        assertTrue(SvgSupport.parseSvgImageUri(huge, "") is SvgParseResult.Invalid)
        val hugeUtf8 = "data:image/svg+xml," + "%3C".repeat(SvgSupport.MAX_SVG_URI_LENGTH / 2)
        assertTrue(SvgSupport.parseSvgImageUri(hugeUtf8, "") is SvgParseResult.Invalid)
    }

    // ---------- 安全校验 ----------

    @Test
    fun oversizeSvg_rejected() {
        val huge = "<svg " + "a".repeat(SvgSupport.MAX_SVG_TEXT_LENGTH) + "/>"
        assertTrue(SvgSupport.validateSvg(huge, "") is SvgParseResult.Invalid)
    }

    @Test
    fun scriptElement_rejected() {
        val evil = "<svg><script>alert(1)</script></svg>"
        assertTrue(SvgSupport.validateSvg(evil, "") is SvgParseResult.Invalid)
    }

    @Test
    fun missingSvgRoot_rejected() {
        assertTrue(SvgSupport.validateSvg("<rect/>", "") is SvgParseResult.Invalid)
        // 修复：只做 contains("<svg") 会把 HTML 包裹的 SVG 放行到渲染层才失败
        assertTrue(SvgSupport.validateSvg("<html><svg></svg></html>", "") is SvgParseResult.Invalid)
    }

    @Test
    fun svgRootAfterXmlDeclarationOrComment_isAccepted() {
        val withDeclaration = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- 说明 -->\n<svg viewBox=\"0 0 4 4\"></svg>"
        val withBom = "\uFEFF<svg width=\"4\" height=\"4\"/>"
        assertTrue(SvgSupport.validateSvg(withDeclaration, "") is SvgParseResult.Success)
        assertTrue(SvgSupport.validateSvg(withBom, "") is SvgParseResult.Success)
    }

    // ---------- 行语法识别 ----------

    @Test
    fun imageLineMatches_andCapturesAltAndUri() {
        val line = "![系统架构](data:image/svg+xml,%3Csvg%3E%3C/svg%3E)"
        val match = SvgSupport.SvgImageLinePattern.matchEntire(line)
        assertTrue(match != null)
        assertEquals("系统架构", match!!.groupValues[1])
        assertEquals("data:image/svg+xml,%3Csvg%3E%3C/svg%3E", match.groupValues[2])
    }

    @Test
    fun imageLineInsideParagraph_doesNotMatch() {
        assertNull(SvgSupport.SvgImageLinePattern.matchEntire("前文 ![a](data:image/svg+xml,%3Csvg/%3E) 后文"))
    }

    @Test
    fun rawSvgStartLine_matches() {
        assertTrue(SvgSupport.RawSvgStartPattern.containsMatchIn("<svg viewBox=\"0 0 4 4\">"))
        assertTrue(SvgSupport.RawSvgStartPattern.containsMatchIn("<svg>"))
        assertTrue(SvgSupport.RawSvgStartPattern.containsMatchIn("  <SVG "))
        assertFalse(SvgSupport.RawSvgStartPattern.containsMatchIn("<svgfoo>"))
        assertFalse(SvgSupport.RawSvgStartPattern.containsMatchIn("普通 <svg> 文本段落")) // 行首不是 <svg
    }

    @Test
    fun rawSvgEndLine_findsClosing_andSupportsUnclosed() {
        val lines = listOf("前文", "<svg>", "rect", "</svg>", "后文")
        assertEquals(3, SvgSupport.rawSvgEndLine({ lines[it] }, 1, lines.size))
        assertNull(SvgSupport.rawSvgEndLine({ listOf("a", "b")[it] }, 0, 2))
    }

    @Test
    fun containsSvgContent_detectsRawBlocksAndDataImageLines() {
        assertTrue(SvgSupport.containsSvgContent("前文\n<svg>\n<rect/>\n</svg>\n后文"))
        assertTrue(SvgSupport.containsSvgContent(base64Uri(validSvg).let { "![图]($it)" }))
        assertFalse(SvgSupport.containsSvgContent("普通笔记，没有图片"))
        assertFalse(SvgSupport.containsSvgContent("<svg> 未闭合的一段说明"))
    }

    @Test
    fun linearizeSvgImageLinesForPreview_usesAltInsteadOfPayload() {
        val uri = base64Uri(validSvg)
        val preview = SvgSupport.linearizeSvgImageLinesForPreview("前文\n![架构图]($uri)\n后文")
        assertTrue(preview.contains("前文\n架构图\n后文"))
        assertFalse(preview.contains("base64"))
        assertEquals("图片", SvgSupport.linearizeSvgImageLinesForPreview("![](data:image/svg+xml,%3Csvg/%3E)"))
        // 不是 SVG 图片行的文本保持原样
        assertEquals("普通文本", SvgSupport.linearizeSvgImageLinesForPreview("普通文本"))
    }

    // ---------- 解析器集成 ----------

    @Test
    fun parser_imageLine_becomesInlineSvgBlock() {
        val uri = utf8Uri(validSvg)
        val doc = MarkdownParser.parse("前一段\n\n![架构图]($uri)\n\n后一段")
        assertEquals(3, doc.blocks.size)
        val svg = doc.blocks[1] as MarkdownBlock.InlineSvg
        // 修复：alt 只能取捕获组本身，旧实现的 SourceText 会连带 "](data:…)" 一起截入
        assertEquals("架构图", svg.alt.text)
        assertFalse(svg.alt.text.contains("data:"))
        assertTrue(doc.blocks[0].toString().contains("Paragraph"))
    }

    @Test
    fun parser_invalidSvgImage_fallsBackToParagraph() {
        val doc = MarkdownParser.parse("![坏图](data:image/svg+xml;base64,@@@)")
        assertEquals(1, doc.blocks.size)
        assertTrue(doc.blocks[0] is MarkdownBlock.Paragraph)
    }

    @Test
    fun parser_rawSvgBlock_rendered_andUnclosedKeptAsText() {
        val raw = "<svg>\n<rect/>\n</svg>"
        val closed = MarkdownParser.parse("说明\n\n$raw\n\n结尾")
        val svg = closed.blocks[1] as MarkdownBlock.InlineSvg
        assertEquals(raw, svg.svg)
        assertTrue(svg.alt.text.isEmpty())

        val unclosed = MarkdownParser.parse("说明\n\n<svg>\n<rect/>")
        assertTrue(unclosed.blocks[1] is MarkdownBlock.Paragraph)
    }

    @Test
    fun searchSegments_inlineSvg_contributesAltOnly() {
        val uri = utf8Uri(validSvg)
        val doc = MarkdownParser.parse("![关键字]($uri)")
        val block = doc.blocks[0] as MarkdownBlock.InlineSvg
        val segments = blockSearchSegments(block)
        assertEquals(listOf("关键字"), segments.map { it.text })
        // SVG 原文不进入搜索文本：搜 rect 不应命中
        val index = computeMarkdownSearchIndex(listOf(block), "rect", 0)
        assertEquals(0, index.totalMatches)
        val altIndex = computeMarkdownSearchIndex(listOf(block), "关键字", 0)
        assertEquals(1, altIndex.totalMatches)
    }

    @Test
    fun listPreview_showsAltInsteadOfSvgPayload() {
        val uri = utf8Uri(validSvg)
        val preview = markdownToListPreview("![架构图]($uri)")

        assertEquals("架构图", preview)
    }
}
