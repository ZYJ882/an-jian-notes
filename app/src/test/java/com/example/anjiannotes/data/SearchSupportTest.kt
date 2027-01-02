package com.example.anjiannotes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSupportTest {
    private val meetingNote = NoteEntity(
        id = 1,
        title = "项目会议记录",
        content = "确认发布计划和负责人"
    )

    @Test
    fun parseSearchTerms_supportsWhitespaceAndCommonCommaSeparators() {
        assertEquals(listOf("项目", "发布", "计划"), parseSearchTerms(" 项目，发布 计划 "))
        assertEquals(listOf("项目", "发布", "计划"), parseSearchTerms("项目,发布、计划"))
    }

    @Test
    fun escapeLikePattern_escapesWildcardsAndEscapeCharacter() {
        // 搜索词里的 % 与 _ 必须按字面匹配：旧实现直接拼进 LIKE，搜 % 会列出全部笔记。
        assertEquals("100\\%", escapeLikePattern("100%"))
        assertEquals("a\\_b", escapeLikePattern("a_b"))
        assertEquals("c\\\\d", escapeLikePattern("c\\d"))
        assertEquals("普通关键词", escapeLikePattern("普通关键词"))
    }

    @Test
    fun matchesSearchTerms_requiresEveryTerm() {
        assertTrue(meetingNote.matchesSearchTerms(parseSearchTerms("项目 发布")))
        assertTrue(meetingNote.matchesSearchTerms(parseSearchTerms("会议，负责人")))
        assertFalse(meetingNote.matchesSearchTerms(parseSearchTerms("项目 缺失")))
    }

    @Test
    fun matchesSearchTerms_allowsTermsAcrossTitleAndContent() {
        assertTrue(meetingNote.matchesSearchTerms(listOf("会议", "计划")))
    }

    @Test
    fun blankSearchProducesNoTermsAndMatchesWithoutFiltering() {
        val terms = parseSearchTerms(" ， ,  ")
        assertTrue(terms.isEmpty())
        assertTrue(meetingNote.matchesSearchTerms(terms))
    }

    @Test
    fun findSearchMatch_returnsBodyOffsetAndReadableContext() {
        val note = NoteEntity(
            title = "观测日志",
            content = "第一段背景。\n\n今天看到太阳是一颗恒星，适合记录。\n\n第三段。"
        )

        val match = requireNotNull(note.findSearchMatch("太阳"))
        assertEquals(note.content.indexOf("太阳"), match.contentOffset)
        assertTrue(match.snippet.contains("太阳是一颗恒星"))
    }

    @Test
    fun findSearchMatch_keepsTitleOnlyResultWithoutFalseBodyPosition() {
        val note = NoteEntity(title = "太阳观测", content = "只有正文背景信息")

        val match = requireNotNull(note.findSearchMatch("太阳"))
        assertEquals(null, match.contentOffset)
        assertEquals("只有正文背景信息", match.snippet)
    }

    @Test
    fun findSearchMatch_headSnippetOnlySamplesOpeningWindow() {
        // 标题命中时摘要只取样正文开头窗口：超长正文不应触发全量空白归一化。
        val note = NoteEntity(
            title = "长笔记标题",
            content = "开头摘要。".padEnd(4_000, '补')
        )

        val match = requireNotNull(note.findSearchMatch("长笔记标题"))
        assertEquals(null, match.contentOffset)
        assertEquals("开头摘要。" + "补".repeat(87), match.snippet)
    }

    @Test
    fun findSearchMatch_headSnippetFallsBackWhenWindowIsAllWhitespace() {
        // 极端边界：正文以超过 256 字符的连续空白开头，取样窗口 trim 后为空。
        // 摘要必须回退到全量归一化，不能出现空摘要（卡片摘要区域空白）。
        val note = NoteEntity(
            title = "空白开头的笔记",
            content = "\n".repeat(400) + "正文真正内容从这一段开始，前面全是空白。"
        )

        val match = requireNotNull(note.findSearchMatch("空白开头"))
        assertEquals(null, match.contentOffset)
        assertTrue("摘要不应为空", match.snippet.isNotEmpty())
        assertTrue(match.snippet.startsWith("正文真正内容"))
    }

    @Test
    fun findSearchMatch_titleOnlyOnBlankContentHasExplicitSnippet() {
        // 正文为空的纯标题命中：给出明确文案而非空串。
        val note = NoteEntity(title = "只有标题的笔记", content = "   \n\t ")

        val match = requireNotNull(note.findSearchMatch("只有标题"))
        assertEquals(null, match.contentOffset)
        assertEquals("标题匹配", match.snippet)
    }

    @Test
    fun findSearchMatch_termsOverloadMatchesQueryOverload() {
        val note = NoteEntity(title = "观测日志", content = "今天看到太阳是一颗恒星")

        val fromQuery = note.findSearchMatch("观测 太阳")
        val fromTerms = note.findSearchMatch(parseSearchTerms("观测 太阳"))

        assertEquals(fromQuery, fromTerms)
    }

    @Test
    fun fiveThousandNotes_keepMultiTermFilteringDeterministic() {
        val notes = List(5_000) { index ->
            NoteEntity(
                id = index.toLong() + 1L,
                title = if (index % 250 == 0) "项目发布 #$index" else "普通笔记 #$index",
                content = if (index % 250 == 0) "包含计划与负责人" else "日常记录"
            )
        }

        val results = notes.filter { it.matchesSearchTerms(parseSearchTerms("项目 发布 计划")) }
        assertEquals(20, results.size)
        assertTrue(results.all { it.title.contains("项目") && it.content.contains("计划") })
    }
}
