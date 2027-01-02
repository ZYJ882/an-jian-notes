package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun markdownToPlainText_removesSupportedSyntaxAndPreservesWords() {
        val markdown = """
            # 今天的记录
            - **完成** *Markdown* 编辑
            > `保持` 流畅
            ~~旧内容~~
        """.trimIndent()

        assertEquals("今天的记录 完成 Markdown 编辑 保持 流畅 旧内容", markdownToPlainText(markdown))
    }

    @Test
    fun markdownToPlainText_keepsOrdinaryTextReadable() {
        assertEquals("简洁的普通笔记", markdownToPlainText("简洁的普通笔记"))
    }

    @Test
    fun parser_mergesContinuousLinesIntoParagraphs() {
        val document = MarkdownParser.parse("第一行\n第二行\n\n第三段")
        val paragraphs = document.blocks.filterIsInstance<MarkdownBlock.Paragraph>()

        assertEquals(2, paragraphs.size)
        assertEquals("第一行\n第二行", paragraphs[0].text.text)
        assertEquals("第三段", paragraphs[1].text.text)
    }

    @Test
    fun parser_supportsEveryHeadingLevel() {
        val markdown = (1..6).joinToString("\n") { level -> "${"#".repeat(level)} 标题$level" }
        val headings = MarkdownParser.parse(markdown).blocks.filterIsInstance<MarkdownBlock.Heading>()

        assertEquals(listOf(1, 2, 3, 4, 5, 6), headings.map { it.level })
        assertEquals("标题6", headings.last().text.text)
    }

    @Test
    fun parser_keepsNestedListDepthAndListItemsAfterCodeBlock() {
        val markdown = """
            ```kotlin
            val message = "安笺"
            ```
            - 第一项
              - 子项目
            1. 第二项
               1. 子项目
        """.trimIndent()
        val blocks = MarkdownParser.parse(markdown).blocks
        val code = blocks.filterIsInstance<MarkdownBlock.Code>().single()
        val list = blocks.filterIsInstance<MarkdownBlock.ListBlock>().single()

        assertEquals("kotlin", code.language)
        assertEquals(4, list.items.size)
        assertEquals(listOf(0, 1, 0, 1), list.items.map { it.depth })
        assertEquals(listOf("•", "•", "1.", "1."), list.items.map { it.marker })
    }

    @Test
    fun inlineParser_supportsNestedFormattingAndUnderscoreMarkers() {
        assertEquals("这是 粗体斜体", markdownInlineDisplayText("**这是 *粗体斜体***"))
        assertEquals("粗体 斜体 删除 代码", markdownInlineDisplayText("__粗体__ _斜体_ ~~删除~~ `代码`"))
        assertEquals("重要链接", markdownInlineDisplayText("[**重要链接**](https://example.com)"))
        assertEquals("*不是斜体*", markdownInlineDisplayText("\\*不是斜体\\*"))
    }

    @Test
    fun inlineParser_rendersCommonOfflineMathSyntax() {
        // 新线性化器按 TeX 数学间距在运算符 / 关系符两侧留空格：sin(α + 2kπ) = sin α
        assertEquals("sin(α + 2kπ) = sin α", markdownInlineDisplayText("\u0024\\sin(\\alpha + 2k\\pi)=\\sin\\alpha\u0024"))
        assertEquals("tan(-α) = -tan α", markdownInlineDisplayText("\u0024\\tan(-\\alpha)=-\\tan\\alpha\u0024"))
        assertEquals("k ∈ ℤ", markdownInlineDisplayText("\u0024k\\in\\mathbb{Z}\u0024"))
    }

    @Test
    fun plainTextWithLatexFormula_isDetectedForMarkdownPreview() {
        assertTrue(containsMathFormula("普通文字\n\u0024\\sin(\\alpha)\u0024"))
        assertTrue(!containsMathFormula("普通文字，没有公式"))
        assertTrue(looksLikeMarkdown("三角函数：\n\u0024\\sin(\\alpha + 2k\\pi) = \\sin\\alpha\u0024"))
        assertTrue(looksLikeMarkdown("只有一处 **粗体** 也应识别为 Markdown"))
    }

    @Test
    fun markdownListPreview_rendersMathInsteadOfRawLatex() {
        val preview = markdownToListPreview("三角函数：\n\u0024\\sin(\\alpha + 2k\\pi)=\\sin\\alpha\u0024")

        assertTrue(preview.contains("sin(α + 2kπ) = sin α"))
        assertTrue(!preview.contains("\\sin"))
    }

    @Test
    fun linkHitTesting_onlyOpensWhenTheTappedDisplayCharacterIsALink() {
        val markdown = "请访问 [帮助页面](https://example.com/help) 后继续"
        assertEquals("https://example.com/help", markdownInlineLinkAt(markdown, 4))
        assertNull(markdownInlineLinkAt(markdown, 1))
    }

    @Test
    fun parser_mapsCrLfParagraphDisplayOffsetsBackToOriginalText() {
        val markdown = "第一行\r\n第二行"
        assertEquals(5, markdownFirstParagraphSourceOffset(markdown, 4))
    }

    @Test
    fun parser_preservesEscapedTablePipesAndAlignment() {
        val markdown = """
            | 左 | 中 | 右 |
            |:---|:---:|---:|
            | A | CPU \| GPU | 42 |
        """.trimIndent()
        val table = MarkdownParser.parse(markdown).blocks.filterIsInstance<MarkdownBlock.Table>().single()

        assertEquals(listOf(TableAlignment.START, TableAlignment.CENTER, TableAlignment.END), table.alignments)
        assertEquals("CPU | GPU", table.rows.single()[1].text)
    }

    @Test
    fun extractFirstLink_recognizesOnlyTheTargetForLongPressConfirmation() {
        assertEquals("https://example.com/a", extractFirstLink("请访问 https://example.com/a 查看"))
        assertEquals("https://example.com/b", extractFirstLink("[帮助页面](https://example.com/b)"))
        assertNull(extractFirstLink("没有链接的笔记"))
    }

    @Test
    fun extractLinkAt_onlyReturnsLinkWhenTheTappedOffsetIsInsideIt() {
        val text = "先读 https://example.com/a 再继续"
        assertEquals("https://example.com/a", extractLinkAt(text, text.indexOf("example")))
        assertNull(extractLinkAt(text, 1))
    }

    @Test
    fun linkifyPlainText_marksUrlsWithAnExplicitStyle() {
        val result = linkifyPlainText("访问 https://example.com", previewLinkColor(darkTheme = false))
        assertEquals("访问 https://example.com", result.text)
        assertNotNull(result.spanStyles.firstOrNull())
    }

    @Test
    fun markdownPreview_documentContainsNoUnexpectedLineLoss() {
        val markdown = """
            本次做性能优化
            1. 改善冷启动
            2. 提升页面运行流畅度
            3. 优化动画
        """.trimIndent()
        val document = MarkdownParser.parse(markdown)

        assertEquals(2, document.blocks.size)
        assertTrue(markdownToPlainText(markdown).contains("优化动画"))
    }

    @Test
    fun markdownToListPreview_rendersTableRowsAsPlainWords() {
        val markdown = """
            | 游戏 | 平台 | 官方链接 | 实测状态 |
            | --- | --- | --- | --- |
            | 视眈眈（Out of Sight） | PC | [商店页](https://store.epicgames.com/zh-CN/p/xxx) | 已通关 |
        """.trimIndent()

        val preview = markdownToListPreview(markdown)

        assertTrue(preview, !preview.contains("|"))
        assertTrue(preview, !preview.contains("---"))
        assertTrue(preview, preview.contains("游戏 平台 官方链接 实测状态"))
        assertTrue(preview, preview.contains("视眈眈（Out of Sight） PC"))
        assertTrue(preview, preview.contains("商店页"))
    }

    @Test
    fun markdownToListPreview_removesTableSeparatorOnlyLines() {
        val markdown = """
            标题行
            |---|---|
            | :--- | ---: |
        """.trimIndent()

        val preview = markdownToListPreview(markdown)

        assertTrue(preview, !preview.contains("|"))
        assertTrue(preview, preview.contains("标题行"))
    }

    @Test
    fun markdownToListPreview_keepsEscapedPipeInsideTableCell() {
        val markdown = """
            | 选项 | 说明 |
            | --- | --- |
            | A \| B | 第二列 |
        """.trimIndent()

        val preview = markdownToListPreview(markdown)

        assertTrue(preview, preview.contains("A | B 第二列"))
    }

    @Test
    fun markdownToListPreview_stripsEdgePipesOfSingleColumnRow() {
        assertEquals("单独一列", markdownToListPreview("| 单独一列 |"))
    }

    @Test
    fun markdownToListPreview_keepsOrdinaryTextLinesUntouched() {
        assertEquals("简洁的普通笔记", markdownToListPreview("简洁的普通笔记"))
        assertEquals("价格是 5", markdownToListPreview("价格是 5"))
    }

    @Test
    fun markdownToListPreview_convertsFullWidthPipeTableRows() {
        val markdown = "｜游戏｜平台｜实测状态｜\n｜---｜---｜---｜\n｜视眈眈｜PC｜已通关｜"

        val preview = markdownToListPreview(markdown)

        assertTrue(preview, !preview.contains("｜"))
        assertTrue(preview, !preview.contains("|"))
        assertTrue(preview, preview.contains("游戏 平台 实测状态"))
        assertTrue(preview, preview.contains("视眈眈 PC 已通关"))
    }

    @Test
    fun searchIndexFromCachedDisplayTexts_matchesBlockBasedComputation() {
        // 展示文本缓存路径必须与按 block 直接计算完全一致：命中总数、每块区间与当前命中都不漂移。
        val markdown = """
            # 会议记录
            **今天**讨论了 *发布* 计划
            - 第一项 `代码`
            - 第二项
            | 列甲 | 列乙 |
            | --- | --- |
            | 今天 | 明天 |
        """.trimIndent()
        val blocks = MarkdownParser.parse(markdown).blocks

        val fromBlocks = computeMarkdownSearchIndex(blocks, query = "今天", activeOrdinal = 1)
        val displayTexts = blocks.map { block ->
            blockSearchSegments(block).map { segment -> blockSearchDisplayText(block, segment) }
        }
        val fromTexts = computeMarkdownSearchIndexFromTexts(displayTexts, query = "今天", activeOrdinal = 1)

        assertEquals(fromBlocks.totalMatches, fromTexts.totalMatches)
        assertEquals(fromBlocks.blockSegments.size, fromTexts.blockSegments.size)
        fromBlocks.blockSegments.forEachIndexed { index, segments ->
            assertEquals(segments.size, fromTexts.blockSegments[index].size)
            segments.forEachIndexed { segmentIndex, segment ->
                assertEquals(segment.ranges, fromTexts.blockSegments[index][segmentIndex].ranges)
                assertEquals(segment.activeRange, fromTexts.blockSegments[index][segmentIndex].activeRange)
            }
        }
        assertTrue(fromTexts.totalMatches > 0)
    }

    @Test
    fun searchIndexFromCachedDisplayTexts_blankQueryYieldsNoMatches() {
        val blocks = MarkdownParser.parse("普通正文\n\n第二段").blocks

        val index = computeMarkdownSearchIndex(blocks, query = "   ", activeOrdinal = 0)

        assertEquals(0, index.totalMatches)
        assertTrue(index.blockSegments.all { segments -> segments.all { it.ranges.isEmpty() } })
    }

    // —— 公式识别与显示（v2.24.0）——

    @Test
    fun parser_treatsMultilineDisplayMathAsMathBlock() {
        val document = MarkdownParser.parse("前文\n\n$$\nE = mc^2\n$$\n\n后文")

        val math = document.blocks.filterIsInstance<MarkdownBlock.Math>().single()
        assertEquals("E = mc^2", math.content.text)
        assertEquals(3, document.blocks.size)
    }

    @Test
    fun parser_treatsSingleLineAndBracketDisplayMathAsMathBlock() {
        assertEquals(
            "x^2",
            MarkdownParser.parse("$$x^2$$").blocks.filterIsInstance<MarkdownBlock.Math>().single().content.text
        )
        assertEquals(
            "a+b",
            MarkdownParser.parse("\\[a+b\\]").blocks.filterIsInstance<MarkdownBlock.Math>().single().content.text
        )
    }

    @Test
    fun parser_treatsMathFenceAsMathBlockAndKeepsOtherFencesAsCode() {
        val mathBlocks = MarkdownParser.parse("```math\n\\frac{1}{2}\n```").blocks
        assertEquals(1, mathBlocks.size)
        assertTrue(mathBlocks.single() is MarkdownBlock.Math)

        val codeBlocks = MarkdownParser.parse("```kotlin\nval x = 1\n```").blocks
        assertTrue(codeBlocks.single() is MarkdownBlock.Code)
    }

    @Test
    fun parser_keepsUnclosedDisplayDelimiterAsText() {
        val blocks = MarkdownParser.parse("$$\nx^2").blocks

        assertTrue(blocks.none { it is MarkdownBlock.Math })
        assertTrue(blocks.isNotEmpty())
        assertTrue(blocks.filterIsInstance<MarkdownBlock.Paragraph>().any { it.text.text.contains("x^2") })
    }

    @Test
    fun inlineMath_supportsLatexParenDelimitersAndDollarRules() {
        assertEquals("x + 1", markdownInlineDisplayText("\\(x+1\\)"))
        assertEquals("x²", markdownInlineDisplayText("\$x^2\$"))
        // 价格写法与转义美元符号保持原样，不会被当成公式
        assertEquals("价格 $5，售价 $6", markdownInlineDisplayText("价格 $5，售价 $6"))
        assertEquals("价格 $5", markdownInlineDisplayText("价格 \\$5"))
    }

    @Test
    fun listPreview_linearizesDisplayMathInsteadOfRawLatex() {
        val preview = markdownToListPreview("$$\n\\frac{1}{2}\n$$")
        assertTrue(preview, preview.contains("1/2"))
        assertTrue(preview, !preview.contains("$"))
        assertTrue(preview, !preview.contains("\\frac"))

        val bracket = markdownToListPreview("\\[\\sum_{i=1}^n i\\]")
        assertTrue(bracket, bracket.contains("∑ᵢ₌₁ⁿ"))
    }

    @Test
    fun mathBlocks_areExcludedFromTextSearchIndex() {
        val blocks = MarkdownParser.parse("正文关键词\n\n$$\nx^2\n$$\n\n另一个关键词").blocks

        val index = computeMarkdownSearchIndex(blocks, query = "关键词", activeOrdinal = 0)

        assertEquals(2, index.totalMatches)
    }

    // —— 文本格式增强（v2.25.0）——

    @Test
    fun parser_marksTaskListItemsAndKeepsTheirText() {
        val items = MarkdownParser.parse("- [ ] 待办\n- [x] 已完成\n- 普通项").blocks
            .filterIsInstance<MarkdownBlock.ListBlock>().single().items

        assertEquals(3, items.size)
        assertEquals(false, items[0].task)
        assertEquals(true, items[1].task)
        assertEquals(null, items[2].task)
        assertEquals("待办", items[0].text.text)
        assertEquals("已完成", items[1].text.text)
        assertEquals("普通项", items[2].text.text)
    }

    @Test
    fun parser_supportsSetextHeadings() {
        val blocks = MarkdownParser.parse("一级标题\n===\n\n二级标题\n---").blocks
        val headings = blocks.filterIsInstance<MarkdownBlock.Heading>()

        assertEquals(listOf(1, 2), headings.map { it.level })
        assertEquals(listOf("一级标题", "二级标题"), headings.map { it.text.text })
        assertTrue(blocks.none { it is MarkdownBlock.Paragraph })
    }

    @Test
    fun parser_trimsClosingHashesOfAtxHeadings() {
        val heading = MarkdownParser.parse("## 小节标题 ##").blocks
            .filterIsInstance<MarkdownBlock.Heading>().single()

        assertEquals(2, heading.level)
        assertEquals("小节标题", heading.text.text)
    }

    @Test
    fun parser_keepsNestedQuoteDepthAndBlankQuoteLines() {
        val quote = MarkdownParser.parse("> 第一层\n>> 第二层\n> > 也是第二层\n>\n> 新段落").blocks
            .filterIsInstance<MarkdownBlock.Quote>().single()

        assertEquals(listOf(1, 2, 2, 1, 1), quote.lines.map { it.depth })
        assertEquals("第一层", quote.lines[0].text.text)
        assertEquals("第二层", quote.lines[1].text.text)
        assertEquals("也是第二层", quote.lines[2].text.text)
        assertEquals("", quote.lines[3].text.text)
        assertEquals("新段落", quote.lines[4].text.text)
    }

    @Test
    fun parser_treatsStandaloneImageLineAsImageBlock() {
        val document = MarkdownParser.parse("![架构图](https://example.com/a.png)\n\n正文")
        val image = document.blocks.filterIsInstance<MarkdownBlock.Image>().single()

        assertEquals("架构图", image.alt)
        assertEquals("https://example.com/a.png", image.url)
        assertEquals(2, document.blocks.size)
    }

    @Test
    fun inlineText_supportsHighlightUnderlineAutolinkAndImage() {
        assertEquals("重点内容", markdownInlineDisplayText("==重点内容=="))
        assertEquals("下划线文字", markdownInlineDisplayText("<u>下划线文字</u>"))
        assertEquals("https://example.com", markdownInlineDisplayText("<https://example.com>"))
        assertEquals("图片说明", markdownInlineDisplayText("![图片说明](https://example.com/a.png)"))
        assertEquals("图片", markdownInlineDisplayText("![](https://example.com/a.png)"))
        // 带空格的等号比较不会被当成高亮
        assertEquals("a == b 与 c == d", markdownInlineDisplayText("a == b 与 c == d"))
    }

    @Test
    fun listPreview_stripsTaskMarkersAndImageSyntax() {
        val preview = markdownToListPreview("- [x] 已完成的任务\n- [ ] 待办事项")

        assertTrue(preview, preview.contains("已完成的任务"))
        assertTrue(preview, preview.contains("待办事项"))
        assertTrue(preview, !preview.contains("[x]"))
        assertTrue(preview, !preview.contains("[ ]"))

        // 独占一行的图片在摘要里显示替代文字（空 alt 显示「图片」），不再露出 Markdown 语法
        val imagePreview = markdownToListPreview("![架构图](https://example.com/a.png)")
        assertTrue(imagePreview, imagePreview.contains("架构图"))
        assertTrue(imagePreview, !imagePreview.contains("!["))
        assertEquals("图片", markdownToListPreview("![](https://example.com/a.png)"))
    }

    @Test
    fun quoteLines_areIncludedInTextSearchSegments() {
        val blocks = MarkdownParser.parse("> 关键词在引用里").blocks

        val index = computeMarkdownSearchIndex(blocks, query = "关键词", activeOrdinal = 0)

        assertEquals(1, index.totalMatches)
    }

    // —— 图片渲染增强（v2.27.0）：内嵌位图 data URI 与 HTML <img> ——

    private val onePixelPngBase64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="

    @Test
    fun parser_rasterDataImageLine_becomesRasterImageBlock() {
        val doc = MarkdownParser.parse("前文\n\n![架构图](data:image/png;base64,$onePixelPngBase64)\n\n后文")
        val image = doc.blocks.filterIsInstance<MarkdownBlock.RasterImage>().single()

        assertEquals("image/png", image.mimeType)
        assertEquals("架构图", image.alt.text)
        assertTrue(image.bytes.isNotEmpty())
        assertEquals(3, doc.blocks.size)
    }

    @Test
    fun parser_htmlImgTag_withDataOrRemoteSource_isRecognized() {
        val raster = MarkdownParser.parse("<img src=\"data:image/png;base64,$onePixelPngBase64\" alt=\"位图节点\">").blocks
            .filterIsInstance<MarkdownBlock.RasterImage>().single()
        assertEquals("位图节点", raster.alt.text)

        val remote = MarkdownParser.parse("<img src=\"https://example.com/a.png\" alt=\"远程图\">").blocks
            .filterIsInstance<MarkdownBlock.Image>().single()
        assertEquals("https://example.com/a.png", remote.url)
        assertEquals("远程图", remote.alt)
    }

    @Test
    fun parser_invalidRasterImageLine_fallsBackToParagraph() {
        val doc = MarkdownParser.parse("![坏图](data:image/png;base64,@@@)")

        assertEquals(1, doc.blocks.size)
        assertTrue(doc.blocks[0] is MarkdownBlock.Paragraph)
    }

    @Test
    fun inlineDataImage_showsAltTextInsteadOfBase64() {
        val line = "图示：![示意图](data:image/png;base64,$onePixelPngBase64) 完"

        val text = markdownInlineDisplayText(line)

        assertTrue(text, text.contains("示意图"))
        assertTrue(text, !text.contains("base64"))
        assertEquals("图片", markdownInlineDisplayText("![](data:image/png;base64,$onePixelPngBase64)"))
    }

    @Test
    fun listPreview_stripsRasterDataImageToAlt() {
        val preview = markdownToListPreview("![架构图](data:image/png;base64,$onePixelPngBase64)")

        assertEquals("架构图", preview)
    }

    @Test
    fun searchSegments_rasterImage_contributesAltOnly() {
        val doc = MarkdownParser.parse("![关键图示](data:image/png;base64,$onePixelPngBase64)")
        val block = doc.blocks[0] as MarkdownBlock.RasterImage

        assertEquals(listOf("关键图示"), blockSearchSegments(block).map { it.text })
        assertEquals(1, computeMarkdownSearchIndex(listOf(block), "关键图示", 0).totalMatches)
        assertEquals(0, computeMarkdownSearchIndex(listOf(block), "PNG", 0).totalMatches)
    }

    // —— 图片渲染再增强（v2.28.0）：图注 / 尺寸属性 / 行内 <img> ——

    @Test
    fun parser_capturesImageTitleAndHtmlDimensionHints() {
        val raster = MarkdownParser.parse("![架构图](data:image/png;base64,$onePixelPngBase64 \"整体架构\")").blocks
            .filterIsInstance<MarkdownBlock.RasterImage>().single()
        assertEquals("架构图", raster.alt.text)
        assertEquals("整体架构", raster.caption)

        val svgImage = MarkdownParser.parse(
            "<img src=\"data:image/svg+xml,%3Csvg%20xmlns%3D%22http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg%22%3E%3C%2Fsvg%3E\" " +
                "alt=\"矢量图\" title=\"矢量说明\" width=\"300\" height=\"180\">"
        ).blocks.filterIsInstance<MarkdownBlock.InlineSvg>().single()
        assertEquals("矢量说明", svgImage.caption)
        assertEquals(300, svgImage.widthHintDp)
        assertEquals(180, svgImage.heightHintDp)
    }

    @Test
    fun inlineHtmlImgTag_showsAltInsteadOfRawTag() {
        assertEquals("流程说明", markdownInlineDisplayText("前文 <img src=\"https://example.com/a.png\" alt=\"流程说明\"> 后文"))
        assertEquals("图片", markdownInlineDisplayText("<img src=\"data:image/png;base64,$onePixelPngBase64\" alt=\"\">"))
        assertEquals("文字 <img 不完整", markdownInlineDisplayText("文字 <img 不完整"))
    }
}
