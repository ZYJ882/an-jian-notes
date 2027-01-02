package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 文本格式识别纯函数契约（v2.25.0）：
 * 任务清单标记、Setext 下划线、ATX 标题闭合 #、行内高亮 `==…==`、`<u>` 下划线、
 * 尖括号自动链接、独占一行的图片语法，以及列表摘要的任务标记清洗。
 */
class MarkdownTextSupportTest {

    @Test
    fun taskListMarker_parsesUncheckedCheckedAndSkipsOthers() {
        assertEquals(TaskListMarker(false, 4), parseTaskListMarker("[ ] 待办"))
        assertEquals(TaskListMarker(true, 4), parseTaskListMarker("[x] 完成"))
        assertEquals(TaskListMarker(true, 4), parseTaskListMarker("[X] 完成"))
        assertEquals(TaskListMarker(false, 3), parseTaskListMarker("[ ]"))
        assertEquals(TaskListMarker(true, 6), parseTaskListMarker("[x]   多空格"))
        assertNull(parseTaskListMarker("[ ]紧跟文字"))
        assertNull(parseTaskListMarker("[y] 不是任务标记"))
        assertNull(parseTaskListMarker("普通列表项"))
        assertNull(parseTaskListMarker("[]"))
    }

    @Test
    fun setextHeadingLevel_recognizesEqualsAndDashes() {
        assertEquals(1, setextHeadingLevel("==="))
        assertEquals(1, setextHeadingLevel("  =  "))
        assertEquals(2, setextHeadingLevel("---"))
        assertEquals(2, setextHeadingLevel("-----"))
        assertEquals(0, setextHeadingLevel("-"))
        assertEquals(0, setextHeadingLevel("-- x"))
        assertEquals(0, setextHeadingLevel("===-"))
        assertEquals(0, setextHeadingLevel(""))
    }

    @Test
    fun headingContentLength_trimsOnlyValidClosingHashes() {
        assertEquals(2, headingContentLength("标题"))
        assertEquals(2, headingContentLength("标题 ##"))
        assertEquals(2, headingContentLength("标题 ###  "))
        assertEquals(0, headingContentLength("###"))
        assertEquals(5, headingContentLength("标题###"))
        assertEquals(4, headingContentLength("a#b#"))
    }

    @Test
    fun findHighlightClose_requiresTightClosingMarker() {
        val text = "前 ==重点== 后"
        val open = text.indexOf("==")
        assertEquals(text.lastIndexOf("=="), findHighlightClose(text, open + 2, text.length))
        // "a == b ==" 的闭标记前是空白：不算高亮
        val spaced = "a == b =="
        assertEquals(-1, findHighlightClose(spaced, spaced.indexOf("==") + 2, spaced.length))
        // 转义的 == 不闭合
        val escaped = "==a\\==b=="
        assertEquals(escaped.length - 2, findHighlightClose(escaped, 2, escaped.length))
    }

    @Test
    fun findAngleAutolinkEnd_acceptsOnlyBareUrls() {
        val url = "<https://example.com>"
        assertEquals(url.indexOf('>'), findAngleAutolinkEnd(url, 0, url.length))
        val mail = "<mailto:a@b.com>"
        assertEquals(mail.indexOf('>'), findAngleAutolinkEnd(mail, 0, mail.length))
        assertEquals(-1, findAngleAutolinkEnd("<b>粗体</b>", 0, 9))
        assertEquals(-1, findAngleAutolinkEnd("<https://a b>", 0, 13))
        assertEquals(-1, findAngleAutolinkEnd("<https://a<b>", 0, 13))
        assertEquals(-1, findAngleAutolinkEnd("https://a.com", 0, 13))
    }

    @Test
    fun findUnderlineClose_findsClosingTagOnly() {
        val tagged = "<u>下划线</u>"
        assertEquals(tagged.indexOf("</u>"), findUnderlineClose(tagged, 3, tagged.length))
        assertEquals(-1, findUnderlineClose("<u>没有闭合", 3, 7))
        assertEquals(-1, findUnderlineClose("<u></u>", 3, 7))
    }

    @Test
    fun standaloneImageLine_parsesOnlyWholeLineImageSyntax() {
        val image = parseStandaloneImageLine("![架构图](https://example.com/a.png)")
        assertEquals("架构图", image?.alt)
        assertEquals("https://example.com/a.png", image?.url)
        assertEquals("", parseStandaloneImageLine("![](https://example.com/a.png)")?.alt)
        assertNull(parseStandaloneImageLine("正文 ![图](https://example.com/a.png)"))
        assertNull(parseStandaloneImageLine("![图](https://example.com/a.png) 后缀"))
        assertNull(parseStandaloneImageLine("![图](/local/path.png)"))
        assertNull(parseStandaloneImageLine("普通文本"))
    }

    @Test
    fun stripTaskMarkerForPreview_removesLeadingTaskMarker() {
        assertEquals("待办", stripTaskMarkerForPreview("[ ] 待办"))
        assertEquals("完成", stripTaskMarkerForPreview("[x] 完成"))
        assertEquals("多空格", stripTaskMarkerForPreview("[X]  多空格"))
        assertEquals("[x]紧跟", stripTaskMarkerForPreview("[x]紧跟"))
        assertEquals("普通文本", stripTaskMarkerForPreview("普通文本"))
    }
}
