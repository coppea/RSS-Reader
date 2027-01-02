package cn.coppea.rssreader.feature.rss

import kotlin.math.roundToInt

/**
 * Pure-Kotlin HTML-to-block parser for the native Compose article reader.
 *
 * Converts regular text + image articles (the vast majority of RSS posts) into immutable
 * blocks for instant (<16ms) first-frame rendering without spinning up Chromium. Complex
 * HTML (`<table>`, `<video>`, `<iframe>`, `<svg>`, `#anchor`, video links, or >120KB)
 * returns `null` so the caller seamlessly falls back to [ArticleWebViewPool].
 */
data class ArticleInlineImage(
    val src: String,
    val proxySrc: String? = null,
    val imgHost: String? = null,
    val alt: String = "",
    val widthPx: Int? = null,
    val heightPx: Int? = null,
)

data class ArticleInlineRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val linkUrl: String? = null,
    val inlineImage: ArticleInlineImage? = null,
)

sealed interface ArticleNativeBlock {
    data class Heading(
        val blockId: String?,
        val level: Int,
        val runs: List<ArticleInlineRun>,
        val plainText: String,
    ) : ArticleNativeBlock

    data class Paragraph(
        val blockId: String?,
        val runs: List<ArticleInlineRun>,
        val plainText: String,
    ) : ArticleNativeBlock

    data class Quote(
        val blockId: String?,
        val runs: List<ArticleInlineRun>,
        val plainText: String,
    ) : ArticleNativeBlock

    data class ListItem(
        val blockId: String?,
        val marker: String,
        val runs: List<ArticleInlineRun>,
        val plainText: String,
    ) : ArticleNativeBlock

    data class CodeBlock(
        val code: String,
    ) : ArticleNativeBlock

    data class ImageBlock(
        val src: String,
        val proxySrc: String? = null,
        val imgHost: String? = null,
        val alt: String = "",
        val caption: String? = null,
        val widthPx: Int? = null,
        val heightPx: Int? = null,
    ) : ArticleNativeBlock

    data object Divider : ArticleNativeBlock
}

data class NativeArticleDocument(
    val blocks: List<ArticleNativeBlock>,
    val translatableBlocks: List<TranslatableBlockDto>,
    val imageUrls: List<String>,
)

data class NativeFindMatch(
    val blockIndex: Int,
    val start: Int,
    val end: Int,
)

object ArticleNativeParser {
    const val MAX_NATIVE_HTML_CHARS = 120_000

    private val COMPLEX_TAG_RE = Regex(
        """<\s*(?:table|iframe|video|audio|svg|canvas|form|math|details|summary|script|style|object|embed|ruby)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val VIDEO_URL_RE = Regex(
        """(?:bilibili\.com/video|player\.bilibili\.com|youtube\.com/watch|youtube\.com/embed|youtu\.be/|vimeo\.com/|\.(?:mp4|webm)(?:[?#]|$))""",
        RegexOption.IGNORE_CASE,
    )
    private val ANCHOR_HREF_RE = Regex("""href\s*=\s*(?:"#|'#)""", RegexOption.IGNORE_CASE)
    private val ATTR_RE = Regex(
        """([a-zA-Z_:][a-zA-Z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
    )
    private val WHITESPACE_RE = Regex("""\s+""")
    private val PURE_URL_RE = Regex("""^https?://\S+$""", RegexOption.IGNORE_CASE)
    private val PURE_SYMBOL_RE = Regex("""^[\d\s.,:%$€¥£+\-*/=<>()\[\]{}|\\/_~!?@#&^'"`·—–…]+$""")
    private val ENTITY_RE = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")
    private val EMOJI_URL_STRONG_RE = Regex(
        """(?:^|[/_.-])(?:emoji|emojis|twemoji|smiley|smilies|emoticon|emoticons|biaoqing)(?:[/_.-]|$)|face\.t\.sinajs\.cn|/ugc/images/face/|/images/smilies/|/images/emoji/|/expression/""",
        RegexOption.IGNORE_CASE,
    )
    private val EMOJI_URL_WEAK_RE = Regex("""/(?:face|faces|icon|icons)/""", RegexOption.IGNORE_CASE)
    private val EMOJI_ALT_RE = Regex("""^(?:\[[^\]]{1,12}\]|:[a-z0-9_+-]{1,32}:)$""", RegexOption.IGNORE_CASE)

    fun parseHtmlPixelDimension(raw: String?): Int? {
        val cleaned = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && !it.endsWith('%') } ?: return null
        val numberPart = if (cleaned.endsWith("px")) cleaned.dropLast(2).trim() else cleaned
        val parsed = numberPart.toDoubleOrNull() ?: return null
        if (!parsed.isFinite() || parsed <= 0.0) return null
        val rounded = parsed.roundToInt()
        return if (rounded > 0) rounded else null
    }

    fun isInlineEmojiImage(
        src: String,
        alt: String,
        widthPx: Int?,
        heightPx: Int?,
    ): Boolean {
        if ((widthPx != null && widthPx > 48) || (heightPx != null && heightPx > 48)) return false
        if ((widthPx != null || heightPx != null) && (widthPx == null || widthPx <= 40) && (heightPx == null || heightPx <= 40)) {
            return true
        }
        if (EMOJI_URL_STRONG_RE.containsMatchIn(src)) return true
        if (EMOJI_URL_WEAK_RE.containsMatchIn(src) && EMOJI_ALT_RE.matches(alt.trim())) return true
        return false
    }

    private val VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr",
    )

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "mdash" to "—",
        "ndash" to "–",
        "hellip" to "…",
        "ldquo" to "“",
        "rdquo" to "”",
        "lsquo" to "‘",
        "rsquo" to "’",
        "middot" to "·",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
    )

    fun canRenderNatively(html: String): Boolean {
        if (html.length > MAX_NATIVE_HTML_CHARS) return false
        if (COMPLEX_TAG_RE.containsMatchIn(html)) return false
        if (VIDEO_URL_RE.containsMatchIn(html)) return false
        if (ANCHOR_HREF_RE.containsMatchIn(html)) return false
        return true
    }

    fun decodeHtmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        return ENTITY_RE.replace(raw) { m ->
            val token = m.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) -> {
                    val cp = token.substring(2).toIntOrNull(16)
                    if (cp != null && cp in 1..0x10FFFF) {
                        String(Character.toChars(cp))
                    } else {
                        m.value
                    }
                }
                token.startsWith("#") -> {
                    val cp = token.substring(1).toIntOrNull(10)
                    if (cp != null && cp in 1..0x10FFFF) {
                        String(Character.toChars(cp))
                    } else {
                        m.value
                    }
                }
                else -> NAMED_ENTITIES[token.lowercase()] ?: m.value
            }
        }
    }

    fun parse(bodyHtml: String, serverBase: String): NativeArticleDocument? {
        val rewritten = ArticleHtmlBuilder.rewriteRelativeProxyUrls(bodyHtml, serverBase)
        if (!canRenderNatively(rewritten)) return null
        if (rewritten.isBlank()) {
            return NativeArticleDocument(
                blocks = emptyList(),
                translatableBlocks = emptyList(),
                imageUrls = emptyList(),
            )
        }

        val blocks = ArrayList<ArticleNativeBlock>()
        val translatable = ArrayList<TranslatableBlockDto>()
        val imageUrls = ArrayList<String>()

        var boldDepth = 0
        var italicDepth = 0
        var codeDepth = 0
        var strikeDepth = 0
        var quoteDepth = 0
        var preDepth = 0
        var captionDepth = 0
        var headingLevel = 0
        val linkStack = ArrayDeque<String?>()
        val listStack = ArrayDeque<Pair<Boolean, Int>>() // (isOrdered, counter)
        var currentListMarker: String? = null
        var inListItem = false

        val runs = ArrayList<ArticleInlineRun>()
        val preBuf = StringBuilder()
        val captionBuf = StringBuilder()

        fun registerTranslatable(plainText: String): String? {
            val clean = WHITESPACE_RE.replace(plainText, " ").trim()
            if (clean.length < 4 || PURE_URL_RE.matches(clean) || PURE_SYMBOL_RE.matches(clean)) {
                return null
            }
            val id = "b${translatable.size}"
            translatable.add(TranslatableBlockDto(id = id, text = clean.take(4000)))
            return id
        }

        fun mergeAndTrimRuns(rawRuns: List<ArticleInlineRun>): List<ArticleInlineRun> {
            val merged = ArrayList<ArticleInlineRun>(rawRuns.size)
            for (r in rawRuns) {
                if (r.inlineImage == null && r.text.isEmpty()) continue
                val prev = merged.lastOrNull()
                if (prev != null &&
                    prev.inlineImage == null &&
                    r.inlineImage == null &&
                    prev.bold == r.bold &&
                    prev.italic == r.italic &&
                    prev.code == r.code &&
                    prev.strike == r.strike &&
                    prev.linkUrl == r.linkUrl
                ) {
                    merged[merged.lastIndex] = prev.copy(text = prev.text + r.text)
                } else {
                    merged.add(r)
                }
            }
            while (merged.isNotEmpty() && merged.first().inlineImage == null && merged.first().text.isBlank()) {
                merged.removeAt(0)
            }
            while (merged.isNotEmpty() && merged.last().inlineImage == null && merged.last().text.isBlank()) {
                merged.removeAt(merged.lastIndex)
            }
            if (merged.isNotEmpty() && merged.first().inlineImage == null) {
                merged[0] = merged[0].copy(text = merged[0].text.trimStart())
            }
            if (merged.isNotEmpty() && merged.last().inlineImage == null) {
                val last = merged.lastIndex
                merged[last] = merged[last].copy(text = merged[last].text.trimEnd())
            }
            return merged.filter { it.inlineImage != null || it.text.isNotEmpty() }
        }

        fun flushRuns() {
            val cleanRuns = mergeAndTrimRuns(runs)
            runs.clear()
            if (cleanRuns.isEmpty()) return
            val plain = cleanRuns.joinToString("") { it.text }
            val hasInlineImage = cleanRuns.any { it.inlineImage != null }
            if (!hasInlineImage && plain.isBlank()) return
            val translatablePlain = cleanRuns.filter { it.inlineImage == null }.joinToString("") { it.text }
            val blockId = registerTranslatable(translatablePlain)
            val block: ArticleNativeBlock = when {
                headingLevel in 1..6 -> ArticleNativeBlock.Heading(
                    blockId = blockId,
                    level = headingLevel,
                    runs = cleanRuns,
                    plainText = plain,
                )
                inListItem -> ArticleNativeBlock.ListItem(
                    blockId = blockId,
                    marker = currentListMarker ?: "•",
                    runs = cleanRuns,
                    plainText = plain,
                )
                quoteDepth > 0 -> ArticleNativeBlock.Quote(
                    blockId = blockId,
                    runs = cleanRuns,
                    plainText = plain,
                )
                else -> ArticleNativeBlock.Paragraph(
                    blockId = blockId,
                    runs = cleanRuns,
                    plainText = plain,
                )
            }
            blocks.add(block)
        }

        fun appendText(raw: String) {
            if (raw.isEmpty()) return
            val decoded = decodeHtmlEntities(raw)
            if (preDepth > 0) {
                preBuf.append(decoded)
                return
            }
            if (captionDepth > 0) {
                captionBuf.append(WHITESPACE_RE.replace(decoded, " "))
                return
            }
            val normalized = if (codeDepth > 0) decoded else WHITESPACE_RE.replace(decoded, " ")
            if (normalized.isEmpty()) return
            if (normalized == " " && runs.isEmpty()) return
            val prevText = runs.lastOrNull()?.text.orEmpty()
            if (normalized == " " && prevText.endsWith(" ")) return
            runs.add(
                ArticleInlineRun(
                    text = normalized,
                    bold = boldDepth > 0,
                    italic = italicDepth > 0,
                    code = codeDepth > 0,
                    strike = strikeDepth > 0,
                    linkUrl = linkStack.lastOrNull(),
                ),
            )
        }

        fun parseAttributes(rawAttrs: String): Map<String, String> {
            if (rawAttrs.isBlank()) return emptyMap()
            val map = HashMap<String, String>()
            for (m in ATTR_RE.findAll(rawAttrs)) {
                val key = m.groupValues[1].lowercase()
                val value = when {
                    m.groups[2] != null -> m.groupValues[2]
                    m.groups[3] != null -> m.groupValues[3]
                    else -> m.groupValues[4]
                }
                map[key] = decodeHtmlEntities(value)
            }
            return map
        }

        var pos = 0
        val len = rewritten.length
        while (pos < len) {
            val lt = rewritten.indexOf('<', pos)
            if (lt < 0) {
                appendText(rewritten.substring(pos))
                break
            }
            if (lt > pos) {
                appendText(rewritten.substring(pos, lt))
            }
            // HTML comment
            if (rewritten.startsWith("<!--", lt)) {
                val endComment = rewritten.indexOf("-->", lt + 4)
                pos = if (endComment >= 0) endComment + 3 else len
                continue
            }
            val gt = findTagEnd(rewritten, lt + 1)
            if (gt < 0) {
                appendText(rewritten.substring(lt))
                break
            }
            val tagBody = rewritten.substring(lt + 1, gt).trim()
            pos = gt + 1
            if (tagBody.isEmpty() || tagBody.startsWith("!")) continue

            val isClosing = tagBody.startsWith("/")
            val bodyNoSlash = if (isClosing) tagBody.substring(1).trim() else tagBody
            val isSelfClosing = !isClosing && bodyNoSlash.endsWith("/")
            val cleanBody = if (isSelfClosing) bodyNoSlash.dropLast(1).trim() else bodyNoSlash
            val spaceIdx = cleanBody.indexOfFirst { it.isWhitespace() }
            val tagName = (if (spaceIdx >= 0) cleanBody.substring(0, spaceIdx) else cleanBody).lowercase()
            val rawAttrs = if (spaceIdx >= 0) cleanBody.substring(spaceIdx + 1) else ""

            if (isClosing) {
                when (tagName) {
                    "b", "strong" -> if (boldDepth > 0) boldDepth -= 1
                    "i", "em" -> if (italicDepth > 0) italicDepth -= 1
                    "code" -> if (codeDepth > 0) codeDepth -= 1
                    "s", "del", "strike" -> if (strikeDepth > 0) strikeDepth -= 1
                    "a" -> if (linkStack.isNotEmpty()) linkStack.removeLast()
                    "pre" -> {
                        if (preDepth > 0) preDepth -= 1
                        if (preDepth == 0) {
                            val codeText = preBuf.toString().trim('\n', '\r')
                            preBuf.setLength(0)
                            if (codeText.isNotEmpty()) {
                                blocks.add(ArticleNativeBlock.CodeBlock(codeText))
                            }
                        }
                    }
                    "figcaption" -> {
                        if (captionDepth > 0) captionDepth -= 1
                        if (captionDepth == 0) {
                            val cap = captionBuf.toString().trim()
                            captionBuf.setLength(0)
                            if (cap.isNotEmpty()) {
                                val lastIdx = blocks.lastIndex
                                val last = blocks.getOrNull(lastIdx)
                                if (last is ArticleNativeBlock.ImageBlock && last.caption.isNullOrBlank()) {
                                    blocks[lastIdx] = last.copy(caption = cap)
                                } else {
                                    val id = registerTranslatable(cap)
                                    blocks.add(
                                        ArticleNativeBlock.Quote(
                                            blockId = id,
                                            runs = listOf(ArticleInlineRun(cap, italic = true)),
                                            plainText = cap,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    "h1", "h2", "h3", "h4", "h5", "h6" -> {
                        flushRuns()
                        headingLevel = 0
                    }
                    "p", "div", "section", "article", "main", "header", "footer", "figure" -> {
                        flushRuns()
                    }
                    "blockquote" -> {
                        flushRuns()
                        if (quoteDepth > 0) quoteDepth -= 1
                    }
                    "li" -> {
                        flushRuns()
                        inListItem = false
                        currentListMarker = null
                    }
                    "ul", "ol" -> {
                        flushRuns()
                        if (listStack.isNotEmpty()) listStack.removeLast()
                    }
                }
                continue
            }

            // Opening / void tag
            when (tagName) {
                "br" -> {
                    if (preDepth > 0) preBuf.append('\n')
                    else if (captionDepth > 0) captionBuf.append(' ')
                    else runs.add(ArticleInlineRun("\n"))
                }
                "hr" -> {
                    flushRuns()
                    blocks.add(ArticleNativeBlock.Divider)
                }
                "img" -> {
                    val attrs = parseAttributes(rawAttrs)
                    val src = attrs["src"]?.trim().orEmpty()
                    if (src.isNotEmpty() && !src.startsWith("data:")) {
                        val proxy = attrs["data-proxy-src"]?.trim()?.takeIf { it.isNotEmpty() }
                            ?: attrs["data-proxy"]?.trim()?.takeIf { it.isNotEmpty() }
                            ?: attrs["data-fallback"]?.trim()?.takeIf { it.isNotEmpty() }
                        val host = attrs["data-img-host"]?.trim()?.takeIf { it.isNotEmpty() }
                            ?: attrs["data-host"]?.trim()?.takeIf { it.isNotEmpty() }
                        val alt = attrs["alt"]?.trim().orEmpty()
                        val widthPx = parseHtmlPixelDimension(attrs["width"])
                        val heightPx = parseHtmlPixelDimension(attrs["height"])
                        if (widthPx == 1 && heightPx == 1) {
                            continue
                        }
                        if (preDepth == 0 && captionDepth == 0 && isInlineEmojiImage(src, alt, widthPx, heightPx)) {
                            runs.add(
                                ArticleInlineRun(
                                    text = alt.takeIf { it.isNotEmpty() && it.length <= 24 } ?: "\uFFFC",
                                    linkUrl = linkStack.lastOrNull(),
                                    inlineImage = ArticleInlineImage(
                                        src = src,
                                        proxySrc = proxy,
                                        imgHost = host,
                                        alt = alt,
                                        widthPx = widthPx,
                                        heightPx = heightPx,
                                    ),
                                ),
                            )
                        } else {
                            flushRuns()
                            blocks.add(
                                ArticleNativeBlock.ImageBlock(
                                    src = src,
                                    proxySrc = proxy,
                                    imgHost = host,
                                    alt = alt,
                                    widthPx = widthPx,
                                    heightPx = heightPx,
                                ),
                            )
                            imageUrls.add(src)
                        }
                    }
                }
                "b", "strong" -> boldDepth += 1
                "i", "em" -> italicDepth += 1
                "code" -> codeDepth += 1
                "s", "del", "strike" -> strikeDepth += 1
                "a" -> {
                    val attrs = parseAttributes(rawAttrs)
                    val href = attrs["href"]?.trim()?.takeIf {
                        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                    }
                    linkStack.addLast(href)
                }
                "pre" -> {
                    flushRuns()
                    preDepth += 1
                }
                "figcaption" -> {
                    flushRuns()
                    captionDepth += 1
                }
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    flushRuns()
                    headingLevel = tagName[1].digitToIntOrNull() ?: 2
                }
                "p", "div", "section", "article", "main", "header", "footer", "figure" -> {
                    flushRuns()
                }
                "blockquote" -> {
                    flushRuns()
                    quoteDepth += 1
                }
                "ul" -> {
                    flushRuns()
                    listStack.addLast(false to 0)
                }
                "ol" -> {
                    flushRuns()
                    listStack.addLast(true to 0)
                }
                "li" -> {
                    flushRuns()
                    val top = listStack.lastOrNull()
                    if (top != null && top.first) {
                        val nextNum = top.second + 1
                        listStack[listStack.lastIndex] = true to nextNum
                        currentListMarker = "$nextNum."
                    } else {
                        currentListMarker = "•"
                    }
                    inListItem = true
                }
                else -> {
                    if (tagName in VOID_TAGS) continue
                }
            }
        }
        flushRuns()

        if (preBuf.isNotEmpty()) {
            val leftover = preBuf.toString().trim('\n', '\r')
            if (leftover.isNotEmpty()) blocks.add(ArticleNativeBlock.CodeBlock(leftover))
        }

        if (blocks.isEmpty()) {
            return null
        }
        return NativeArticleDocument(
            blocks = blocks,
            translatableBlocks = translatable,
            imageUrls = imageUrls,
        )
    }

    private fun findTagEnd(html: String, start: Int): Int {
        var inSingle = false
        var inDouble = false
        var i = start
        while (i < html.length) {
            val ch = html[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle) inDouble = !inDouble
            else if (ch == '>' && !inSingle && !inDouble) return i
            i += 1
        }
        return -1
    }

    fun findMatches(blocks: List<ArticleNativeBlock>, query: String): List<NativeFindMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val matches = ArrayList<NativeFindMatch>()
        val lowerNeedle = needle.lowercase()
        for ((idx, block) in blocks.withIndex()) {
            val text = when (block) {
                is ArticleNativeBlock.Heading -> block.plainText
                is ArticleNativeBlock.Paragraph -> block.plainText
                is ArticleNativeBlock.Quote -> block.plainText
                is ArticleNativeBlock.ListItem -> block.plainText
                is ArticleNativeBlock.CodeBlock -> block.code
                is ArticleNativeBlock.ImageBlock, ArticleNativeBlock.Divider -> continue
            }
            if (text.isEmpty()) continue
            val lowerText = text.lowercase()
            var from = 0
            while (from <= lowerText.length - lowerNeedle.length) {
                val found = lowerText.indexOf(lowerNeedle, from)
                if (found < 0) break
                matches.add(NativeFindMatch(blockIndex = idx, start = found, end = found + lowerNeedle.length))
                from = found + maxOf(1, lowerNeedle.length)
            }
        }
        return matches
    }
}
