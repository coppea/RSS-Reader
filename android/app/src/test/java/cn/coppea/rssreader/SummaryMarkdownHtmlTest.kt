package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.SummaryMarkdownHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryMarkdownHtmlTest {

    @Test
    fun rendersParagraphsBoldHeadingsAndLists() {
        assertEquals("", SummaryMarkdownHtml.toHtml(""))
        assertEquals("", SummaryMarkdownHtml.toHtml("   \n\n "))
        assertEquals(
            "<p>第一句 <strong>重点</strong> 结尾</p><p>作者立场：看好</p>",
            SummaryMarkdownHtml.toHtml("第一句 **重点** 结尾\n作者立场：看好"),
        )
        assertEquals("<h2>小标题</h2>", SummaryMarkdownHtml.toHtml("## 小标题"))
        assertEquals(
            "<ul><li>一</li><li>二</li></ul><ol><li>甲</li><li>乙</li></ol>",
            SummaryMarkdownHtml.toHtml("- 一\n- 二\n1. 甲\n2. 乙"),
        )
        assertEquals("<hr>", SummaryMarkdownHtml.toHtml("---"))
    }

    @Test
    fun rendersCodeQuotesItalicStrikeAndLinks() {
        assertEquals(
            "<pre><code>val a = 1 &lt; 2</code></pre>",
            SummaryMarkdownHtml.toHtml("```kotlin\nval a = 1 < 2\n```"),
        )
        assertEquals(
            "<p>看 <code>a &lt; b</code> 这里</p>",
            SummaryMarkdownHtml.toHtml("看 `a < b` 这里"),
        )
        assertEquals(
            "<blockquote><p>引用 <strong>粗</strong></p></blockquote>",
            SummaryMarkdownHtml.toHtml("> 引用 **粗**"),
        )
        assertEquals("<p>这是 <em>斜体</em> 字</p>", SummaryMarkdownHtml.toHtml("这是 *斜体* 字"))
        assertEquals("<p><del>删掉</del></p>", SummaryMarkdownHtml.toHtml("~~删掉~~"))
        assertEquals("<p>snake_case_name</p>", SummaryMarkdownHtml.toHtml("snake_case_name"))
        assertEquals(
            "<p><a href=\"https://example.com/a?x=1&amp;y=2\">官网</a></p>",
            SummaryMarkdownHtml.toHtml("[官网](https://example.com/a?x=1&y=2)"),
        )
    }

    @Test
    fun escapesHtmlAndBlocksUnsafeLinks() {
        assertEquals(
            "<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>",
            SummaryMarkdownHtml.toHtml("<script>alert(1)</script>"),
        )
        assertEquals(
            "<p>&lt;img src=x onerror=alert(1)&gt;</p>",
            SummaryMarkdownHtml.toHtml("<img src=x onerror=alert(1)>"),
        )
        // 只放行 http/https，其他协议与相对地址原样当文本
        val jsLink = SummaryMarkdownHtml.toHtml("[x](javascript:alert(1))")
        assertFalse(jsLink.contains("<a "))
        assertTrue(jsLink.contains("javascript:alert(1)"))
        assertFalse(SummaryMarkdownHtml.toHtml("[x](/relative/path)").contains("<a "))
        assertFalse(SummaryMarkdownHtml.toHtml("[x](data:text/html,1)").contains("<a "))
        // 流式阶段未闭合的标记降级成普通文本
        assertEquals("<p>第一句 **核</p>", SummaryMarkdownHtml.toHtml("第一句 **核"))
        assertEquals("<p>看 `a &lt; b</p>", SummaryMarkdownHtml.toHtml("看 `a < b"))
        assertEquals("<p>[还没写完</p>", SummaryMarkdownHtml.toHtml("[还没写完"))
    }

    @Test
    fun buildsSummaryUpdateJsWithEscapedHtml() {
        val js = ArticleHtmlBuilder.buildSummaryUpdateJs(
            expanded = true,
            loading = false,
            error = null,
            model = "gpt-4o-mini",
            markdown = "第一句 **重点**\n</script><script>alert(1)</script>",
        )
        assertTrue(js.startsWith("window.__applyAiSummary && window.__applyAiSummary("))
        assertTrue(js.contains("\"expanded\":true"))
        assertTrue(js.contains("\"loading\":false"))
        assertTrue(js.contains("\"error\":null"))
        assertTrue(js.contains("\"model\":\"gpt-4o-mini\""))
        // jsonString 会把生成的标签 < > 转成 \u003C \u003E，运行时的 JS 字符串仍是 HTML；
        // 正文里的 </script> 先被 Markdown 转换器转义成 &lt;/script&gt;，两层都不会逃出 payload
        assertTrue(js.contains("\\u003Cstrong\\u003E重点\\u003C/strong\\u003E"))
        assertTrue(js.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(js.contains("</script>"))

        val errJs = ArticleHtmlBuilder.buildSummaryUpdateJs(
            expanded = false,
            loading = false,
            error = "尚未配置 AI 摘要接口",
            model = "",
            markdown = "",
        )
        assertTrue(errJs.contains("\"error\":\"尚未配置 AI 摘要接口\""))
        assertTrue(errJs.contains("\"html\":\"\""))
    }
}
