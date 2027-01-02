package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleNativeBlock
import cn.coppea.rssreader.feature.rss.ArticleNativeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleNativeParserTest {

    @Test
    fun parsesStandardArticleBlocksInlineRunsImagesAndCaptions() {
        val html = """
            <h2>章节标题 &amp; 要点</h2>
            <p>第一段包含 <strong>加粗</strong>、<em>斜体</em>、<code>println()</code>、<del>删除</del> 和 <a href="https://example.com/ref">参考链接</a>。</p>
            <blockquote>这是一段引用说明文字。</blockquote>
            <ul><li>列表第一项</li><li>列表第二项</li></ul>
            <ol><li>步骤一</li><li>步骤二</li></ol>
            <pre><code>val x = 1 &lt; 2</code></pre>
            <figure><img src="/img?u=1" data-proxy-src="/img?u=2" data-img-host="cdn.example" alt="配图" /><figcaption>图注说明文字</figcaption></figure>
            <hr />
            <p>OK</p>
            <p>https://example.com/pure-link</p>
            <p>12345</p>
        """.trimIndent()

        val doc = ArticleNativeParser.parse(html, "https://rss.example.com")
        assertNotNull(doc)
        doc!!

        assertEquals(1, doc.imageUrls.size)
        assertEquals("https://rss.example.com/img?u=1", doc.imageUrls.first())

        val heading = doc.blocks[0] as ArticleNativeBlock.Heading
        assertEquals(2, heading.level)
        assertEquals("章节标题 & 要点", heading.plainText)
        assertEquals("b0", heading.blockId)

        val para = doc.blocks[1] as ArticleNativeBlock.Paragraph
        assertTrue(para.runs.any { it.bold && it.text == "加粗" })
        assertTrue(para.runs.any { it.italic && it.text == "斜体" })
        assertTrue(para.runs.any { it.code && it.text == "println()" })
        assertTrue(para.runs.any { it.strike && it.text == "删除" })
        assertTrue(para.runs.any { it.linkUrl == "https://example.com/ref" && it.text == "参考链接" })

        assertTrue(doc.blocks[2] is ArticleNativeBlock.Quote)
        assertEquals("•", (doc.blocks[3] as ArticleNativeBlock.ListItem).marker)
        assertEquals("•", (doc.blocks[4] as ArticleNativeBlock.ListItem).marker)
        assertEquals("1.", (doc.blocks[5] as ArticleNativeBlock.ListItem).marker)
        assertEquals("2.", (doc.blocks[6] as ArticleNativeBlock.ListItem).marker)

        val code = doc.blocks[7] as ArticleNativeBlock.CodeBlock
        assertEquals("val x = 1 < 2", code.code)

        val img = doc.blocks[8] as ArticleNativeBlock.ImageBlock
        assertEquals("https://rss.example.com/img?u=1", img.src)
        assertEquals("https://rss.example.com/img?u=2", img.proxySrc)
        assertEquals("cdn.example", img.imgHost)
        assertEquals("配图", img.alt)
        assertEquals("图注说明文字", img.caption)

        assertTrue(doc.blocks[9] is ArticleNativeBlock.Divider)

        // Short/URL/symbol paragraphs should not be registered as translatable blocks
        assertFalse(doc.translatableBlocks.any { it.text == "OK" })
        assertFalse(doc.translatableBlocks.any { it.text == "https://example.com/pure-link" })
        assertFalse(doc.translatableBlocks.any { it.text == "12345" })
        assertTrue(doc.translatableBlocks.any { it.text.contains("第一段包含") })
    }

    @Test
    fun fallsBackToWebViewForComplexHtmlVideosAnchorsAndOversize() {
        assertNull(ArticleNativeParser.parse("<table><tr><td>A</td></tr></table>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<p>见视频</p><iframe src=\"https://player.bilibili.com/player.html\"></iframe>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<video src=\"https://a.example/v.mp4\"></video>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<svg><circle/></svg>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<p><a href=\"https://www.bilibili.com/video/BV1xx411c7mD\">看视频</a></p>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<p><a href=\"https://youtu.be/dQw4w9WgXcQ\">YouTube</a></p>", "https://rss.example.com"))
        assertNull(ArticleNativeParser.parse("<p><a href=\"#section-1\">跳转</a></p>", "https://rss.example.com"))

        val oversized = "<p>" + "a".repeat(ArticleNativeParser.MAX_NATIVE_HTML_CHARS + 10) + "</p>"
        assertFalse(ArticleNativeParser.canRenderNatively(oversized))
        assertNull(ArticleNativeParser.parse(oversized, "https://rss.example.com"))
    }

    @Test
    fun decodesEntitiesAndFindsMatchesCaseInsensitively() {
        assertEquals("A & B \"C\" 'D' — \uD83D\uDE80", ArticleNativeParser.decodeHtmlEntities("A &amp; B &quot;C&quot; &#39;D&#39; &mdash; &#x1F680;"))

        val doc = ArticleNativeParser.parse("<p>Hello Kotlin and kotlin coroutines</p><pre>val kotlinVersion = 2</pre>", "")!!
        val matches = ArticleNativeParser.findMatches(doc.blocks, "kotlin")
        assertEquals(3, matches.size)
        assertEquals(0, matches[0].blockIndex)
        assertEquals(0, matches[1].blockIndex)
        assertEquals(1, matches[2].blockIndex)
    }
}
