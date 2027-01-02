package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleNativeBlock
import cn.coppea.rssreader.feature.rss.ArticleNativeParser
import cn.coppea.rssreader.feature.rss.resolveNativeImageSizeDp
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

    @Test
    fun keepsInlineEmojisInParagraphAndFiltersTrackingPixels() {
        val html = """
            <p>出尽了风头。<img src="https://assets.imedao.com/ugc/images/face/emoji_41.png?v=1" alt="[呲牙]" height="24" />继续写 Kotlin。</p>
            <p><img src="https://assets.imedao.com/ugc/images/face/emoji_01_smile.png?v=1" alt="[笑]" height="24" /></p>
            <p>跟踪像素<img src="https://tracker.example/p.gif" width="1" height="1" />不影响。</p>
            <img src="https://cdn.example/photos/face/portrait.jpg" alt="人像摄影" width="600" height="400" />
        """.trimIndent()

        val doc = ArticleNativeParser.parse(html, "https://rss.example.com")
        assertNotNull(doc)
        doc!!

        // Only the large portrait image becomes a block ImageBlock / lightbox entry
        assertEquals(1, doc.imageUrls.size)
        assertEquals("https://cdn.example/photos/face/portrait.jpg", doc.imageUrls.first())
        assertEquals(4, doc.blocks.size)

        val p0 = doc.blocks[0] as ArticleNativeBlock.Paragraph
        assertEquals(3, p0.runs.size)
        assertEquals("出尽了风头。", p0.runs[0].text)
        assertNotNull(p0.runs[1].inlineImage)
        assertEquals("[呲牙]", p0.runs[1].text)
        assertEquals(24, p0.runs[1].inlineImage!!.heightPx)
        assertEquals("继续写 Kotlin。", p0.runs[2].text)

        // findMatches offset remains aligned with plainText after inline emoji
        val matches = ArticleNativeParser.findMatches(doc.blocks, "kotlin")
        assertEquals(1, matches.size)
        assertEquals(0, matches[0].blockIndex)
        assertEquals("Kotlin", p0.plainText.substring(matches[0].start, matches[0].end))

        // Emoji-only paragraph stays rendered as inline run and is not translatable
        val p1 = doc.blocks[1] as ArticleNativeBlock.Paragraph
        assertEquals(1, p1.runs.size)
        assertNotNull(p1.runs[0].inlineImage)
        assertNull(p1.blockId)

        // 1x1 tracking pixel is dropped without splitting paragraph
        val p2 = doc.blocks[2] as ArticleNativeBlock.Paragraph
        assertEquals("跟踪像素不影响。", p2.plainText)
        assertTrue(p2.runs.none { it.inlineImage != null })

        // Large image keeps declared width/height
        val imgBlock = doc.blocks[3] as ArticleNativeBlock.ImageBlock
        assertEquals(600, imgBlock.widthPx)
        assertEquals(400, imgBlock.heightPx)
    }

    @Test
    fun resolvesNativeImageSizesWithoutUpscalingSmallImages() {
        val small = resolveNativeImageSizeDp(
            declaredWidthPx = null,
            declaredHeightPx = null,
            decodedWidthPx = 90,
            decodedHeightPx = 90,
            maxContainerWidthDp = 360f,
        )
        assertFalse(small.fillWidth)
        assertEquals(90f, small.widthDp!!, 0.01f)
        assertEquals(1f, small.aspectRatio!!, 0.01f)

        val medium = resolveNativeImageSizeDp(
            declaredWidthPx = null,
            declaredHeightPx = null,
            decodedWidthPx = 200,
            decodedHeightPx = 100,
            maxContainerWidthDp = 360f,
        )
        assertFalse(medium.fillWidth)
        assertEquals(200f, medium.widthDp!!, 0.01f)
        assertEquals(2f, medium.aspectRatio!!, 0.01f)

        val large = resolveNativeImageSizeDp(
            declaredWidthPx = null,
            declaredHeightPx = null,
            decodedWidthPx = 800,
            decodedHeightPx = 600,
            maxContainerWidthDp = 360f,
        )
        assertTrue(large.fillWidth)
        assertEquals(360f, large.widthDp!!, 0.01f)
        assertEquals(4f / 3f, large.aspectRatio!!, 0.01f)

        val heightOnly = resolveNativeImageSizeDp(
            declaredWidthPx = null,
            declaredHeightPx = 60,
            decodedWidthPx = 180,
            decodedHeightPx = 180,
            maxContainerWidthDp = 360f,
        )
        assertFalse(heightOnly.fillWidth)
        assertEquals(60f, heightOnly.widthDp!!, 0.01f)
        assertEquals(1f, heightOnly.aspectRatio!!, 0.01f)

        val declaredBoth = resolveNativeImageSizeDp(
            declaredWidthPx = 120,
            declaredHeightPx = 40,
            decodedWidthPx = null,
            decodedHeightPx = null,
            maxContainerWidthDp = 360f,
        )
        assertFalse(declaredBoth.fillWidth)
        assertEquals(120f, declaredBoth.widthDp!!, 0.01f)
        assertEquals(3f, declaredBoth.aspectRatio!!, 0.01f)

        val loading = resolveNativeImageSizeDp(
            declaredWidthPx = null,
            declaredHeightPx = null,
            decodedWidthPx = null,
            decodedHeightPx = null,
            maxContainerWidthDp = 360f,
        )
        assertFalse(loading.fillWidth)
        assertNull(loading.widthDp)
        assertNull(loading.maxHeightDp)
        assertNull(loading.aspectRatio)
    }
}
