package cn.coppea.rssreader.feature.rss

/**
 * 把 AI 摘要的 Markdown 子集转成可以安全注入 WebView 卡片的 HTML。
 *
 * 只覆盖摘要里可能出现的语法：段落（每行一段）、标题、粗体/斜体/删除线、行内代码、代码块、
 * 无序/有序列表、引用、分隔线和 http(s) 链接。所有普通文本都先做 HTML 转义，只放行
 * http/https 链接；不认识或流式阶段还没闭合的标记原样当文本显示，不抛异常。
 */
object SummaryMarkdownHtml {

    private const val SPECIALS = "\\`[*_~"
    private const val ESCAPABLE = "\\`*_{}[]()#+-.!~>"
    private const val MAX_DEPTH = 6

    private val HEADING_RE = Regex("""^(#{1,6})\s+(.*)$""")
    private val UL_RE = Regex("""^\s{0,3}[-*+]\s+(.*)$""")
    private val OL_RE = Regex("""^\s{0,3}\d{1,3}[.)]\s+(.*)$""")
    private val HR_RE = Regex("""^\s{0,3}(?:-{3,}|\*{3,}|_{3,})\s*$""")
    private val FENCE_RE = Regex("""^\s{0,3}```.*$""")

    fun toHtml(markdown: String): String = render(markdown, 0)

    private fun render(markdown: String, depth: Int): String {
        val source = markdown.replace("\r\n", "\n").replace('\r', '\n')
        if (source.isBlank()) return ""
        if (depth > MAX_DEPTH) return "<p>" + ArticleHtmlBuilder.escapeHtml(source.trim()) + "</p>"
        val out = StringBuilder(source.length * 2)
        val lines = source.split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> i++

                FENCE_RE.matches(line) -> {
                    i++
                    val code = StringBuilder()
                    while (i < lines.size && !FENCE_RE.matches(lines[i])) {
                        if (code.isNotEmpty()) code.append('\n')
                        code.append(lines[i])
                        i++
                    }
                    if (i < lines.size) i++
                    out.append("<pre><code>")
                        .append(ArticleHtmlBuilder.escapeHtml(code.toString()))
                        .append("</code></pre>")
                }

                HR_RE.matches(line) -> {
                    out.append("<hr>")
                    i++
                }

                HEADING_RE.matches(trimmed) -> {
                    val m = HEADING_RE.find(trimmed)!!
                    val level = m.groupValues[1].length.coerceIn(1, 6)
                    out.append("<h").append(level).append(">")
                        .append(inline(m.groupValues[2].trim(), depth + 1))
                        .append("</h").append(level).append(">")
                    i++
                }

                line.trimStart().startsWith(">") -> {
                    val inner = StringBuilder()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                        if (inner.isNotEmpty()) inner.append('\n')
                        val stripped = lines[i].trimStart().removePrefix(">")
                        inner.append(if (stripped.startsWith(" ")) stripped.substring(1) else stripped)
                        i++
                    }
                    out.append("<blockquote>").append(render(inner.toString(), depth + 1)).append("</blockquote>")
                }

                UL_RE.matches(line) -> {
                    out.append("<ul>")
                    while (i < lines.size && UL_RE.matches(lines[i])) {
                        val m = UL_RE.find(lines[i])!!
                        out.append("<li>").append(inline(m.groupValues[1].trim(), depth + 1)).append("</li>")
                        i++
                    }
                    out.append("</ul>")
                }

                OL_RE.matches(line) -> {
                    out.append("<ol>")
                    while (i < lines.size && OL_RE.matches(lines[i])) {
                        val m = OL_RE.find(lines[i])!!
                        out.append("<li>").append(inline(m.groupValues[1].trim(), depth + 1)).append("</li>")
                        i++
                    }
                    out.append("</ol>")
                }

                else -> {
                    out.append("<p>").append(inline(trimmed, depth + 1)).append("</p>")
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun inline(raw: String, depth: Int): String {
        if (raw.isEmpty()) return ""
        if (depth > MAX_DEPTH) return ArticleHtmlBuilder.escapeHtml(raw)
        val out = StringBuilder(raw.length + 16)
        val n = raw.length
        var i = 0
        while (i < n) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < n && ESCAPABLE.indexOf(raw[i + 1]) >= 0) {
                out.append(ArticleHtmlBuilder.escapeHtml(raw.substring(i + 1, i + 2)))
                i += 2
                continue
            }
            if (ch == '`') {
                val end = raw.indexOf('`', i + 1)
                if (end > i + 1) {
                    out.append("<code>")
                        .append(ArticleHtmlBuilder.escapeHtml(raw.substring(i + 1, end).trim()))
                        .append("</code>")
                    i = end + 1
                    continue
                }
            }
            if (ch == '[') {
                val link = parseLink(raw, i)
                if (link != null) {
                    out.append("<a href=\"").append(ArticleHtmlBuilder.escapeHtml(link.url)).append("\">")
                        .append(inline(link.label, depth + 1))
                        .append("</a>")
                    i = link.end
                    continue
                }
            }
            if (ch == '*' || ch == '_' || ch == '~') {
                val isDouble = i + 1 < n && raw[i + 1] == ch
                if (ch == '~' && !isDouble) {
                    out.append("~")
                    i++
                    continue
                }
                val markerLen = if (isDouble) 2 else 1
                val marker = raw.substring(i, i + markerLen)
                val afterIdx = i + markerLen
                val nextChar = raw.getOrNull(afterIdx)
                val openOk = nextChar != null && !nextChar.isWhitespace()
                val end = if (openOk) findClose(raw, afterIdx, ch, markerLen) else -1
                if (end > afterIdx) {
                    val tag = when {
                        ch == '~' -> "del"
                        markerLen == 2 -> "strong"
                        else -> "em"
                    }
                    out.append("<").append(tag).append(">")
                        .append(inline(raw.substring(afterIdx, end), depth + 1))
                        .append("</").append(tag).append(">")
                    i = end + markerLen
                    continue
                }
                out.append(marker)
                i += markerLen
                continue
            }
            if (SPECIALS.indexOf(ch) < 0) {
                val start = i
                while (i < n && SPECIALS.indexOf(raw[i]) < 0) i++
                out.append(ArticleHtmlBuilder.escapeHtml(raw.substring(start, i)))
                continue
            }
            out.append(ArticleHtmlBuilder.escapeHtml(raw.substring(i, i + 1)))
            i++
        }
        return out.toString()
    }

    private fun findClose(raw: String, from: Int, ch: Char, markerLen: Int): Int {
        val marker = if (markerLen == 2) "$ch$ch" else ch.toString()
        var idx = raw.indexOf(marker, from)
        while (idx > from) {
            val prev = raw[idx - 1]
            if (!prev.isWhitespace()) {
                if (markerLen == 2 || ch == '*') return idx
                // 下划线强调避免误伤 snake_case
                val beforeOpen = raw.getOrNull(from - 2)
                val afterClose = raw.getOrNull(idx + markerLen)
                val openBoundary = beforeOpen == null || !beforeOpen.isLetterOrDigit()
                val closeBoundary = afterClose == null || !afterClose.isLetterOrDigit()
                if (openBoundary && closeBoundary) return idx
            }
            idx = raw.indexOf(marker, idx + 1)
        }
        return -1
    }

    private data class LinkMatch(val label: String, val url: String, val end: Int)

    private fun parseLink(raw: String, start: Int): LinkMatch? {
        var depth = 0
        var i = start
        var closeBracket = -1
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '[') depth++
            if (c == ']') {
                depth--
                if (depth == 0) {
                    closeBracket = i
                    break
                }
            }
            i++
        }
        if (closeBracket < 0) return null
        val parenStart = closeBracket + 1
        if (raw.getOrNull(parenStart) != '(') return null
        val parenEnd = raw.indexOf(')', parenStart + 1)
        if (parenEnd < 0) return null
        var rawUrl = raw.substring(parenStart + 1, parenEnd).trim()
        if (rawUrl.contains(' ') || rawUrl.contains('\t')) rawUrl = rawUrl.split(Regex("\\s+")).firstOrNull().orEmpty()
        val url = rawUrl.trim('<', '>')
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (url.any { it.isWhitespace() }) return null
        val label = raw.substring(start + 1, closeBracket).trim().ifBlank { url }
        return LinkMatch(label = label, url = url, end = parenEnd + 1)
    }
}
