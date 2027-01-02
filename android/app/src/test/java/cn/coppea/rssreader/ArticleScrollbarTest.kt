package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ScrollbarItemSpan
import cn.coppea.rssreader.feature.rss.computeLazyListScrollbarGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ArticleScrollbarTest {

    @Test
    fun returnsNullWhenEmptyOrNotScrollable() {
        assertNull(
            computeLazyListScrollbarGeometry(
                totalItemsCount = 0,
                visibleItems = emptyList(),
                viewportStartOffset = 0,
                viewportEndOffset = 1000,
                beforeContentPadding = 0,
                afterContentPadding = 0,
                canScrollForward = false,
                canScrollBackward = false,
            ),
        )
        assertNull(
            computeLazyListScrollbarGeometry(
                totalItemsCount = 2,
                visibleItems = listOf(
                    ScrollbarItemSpan(index = 0, offset = 0, size = 300),
                    ScrollbarItemSpan(index = 1, offset = 300, size = 400),
                ),
                viewportStartOffset = 0,
                viewportEndOffset = 1000,
                beforeContentPadding = 50,
                afterContentPadding = 50,
                canScrollForward = false,
                canScrollBackward = false,
            ),
        )
    }

    @Test
    fun handlesSingleTallItemAtTopMiddleAndBottom() {
        val top = computeLazyListScrollbarGeometry(
            totalItemsCount = 1,
            visibleItems = listOf(ScrollbarItemSpan(index = 0, offset = 0, size = 2000)),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = true,
            canScrollBackward = false,
        )
        assertNotNull(top)
        assertEquals(0.5f, top!!.thumbFraction, 0.001f)
        assertEquals(0f, top.offsetFraction, 0.001f)

        val mid = computeLazyListScrollbarGeometry(
            totalItemsCount = 1,
            visibleItems = listOf(ScrollbarItemSpan(index = 0, offset = -500, size = 2000)),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = true,
            canScrollBackward = true,
        )
        assertNotNull(mid)
        assertEquals(0.5f, mid!!.thumbFraction, 0.001f)
        assertEquals(0.5f, mid.offsetFraction, 0.001f)

        val bottom = computeLazyListScrollbarGeometry(
            totalItemsCount = 1,
            visibleItems = listOf(ScrollbarItemSpan(index = 0, offset = -1000, size = 2000)),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = false,
            canScrollBackward = true,
        )
        assertNotNull(bottom)
        assertEquals(0.5f, bottom!!.thumbFraction, 0.001f)
        assertEquals(1f, bottom.offsetFraction, 0.001f)
    }

    @Test
    fun handlesShortMultiItemListWithContentPadding() {
        val items = listOf(
            ScrollbarItemSpan(index = 0, offset = 100, size = 500),
            ScrollbarItemSpan(index = 1, offset = 600, size = 600),
        )
        val top = computeLazyListScrollbarGeometry(
            totalItemsCount = 2,
            visibleItems = items,
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 100,
            afterContentPadding = 200,
            canScrollForward = true,
            canScrollBackward = false,
        )
        // totalContentPx = (1200 + 200) - (100 - 100) = 1400
        assertNotNull(top)
        assertEquals(1000f / 1400f, top!!.thumbFraction, 0.001f)
        assertEquals(0f, top.offsetFraction, 0.001f)

        val mid = computeLazyListScrollbarGeometry(
            totalItemsCount = 2,
            visibleItems = listOf(
                ScrollbarItemSpan(index = 0, offset = -100, size = 500),
                ScrollbarItemSpan(index = 1, offset = 400, size = 600),
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 100,
            afterContentPadding = 200,
            canScrollForward = true,
            canScrollBackward = true,
        )
        // contentTop = -200, contentBottom = 1200, totalContent = 1400, maxScroll = 400, scrolled = 200
        assertNotNull(mid)
        assertEquals(1000f / 1400f, mid!!.thumbFraction, 0.001f)
        assertEquals(0.5f, mid.offsetFraction, 0.001f)

        val bottom = computeLazyListScrollbarGeometry(
            totalItemsCount = 2,
            visibleItems = listOf(
                ScrollbarItemSpan(index = 0, offset = -300, size = 500),
                ScrollbarItemSpan(index = 1, offset = 200, size = 600),
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 100,
            afterContentPadding = 200,
            canScrollForward = false,
            canScrollBackward = true,
        )
        assertNotNull(bottom)
        assertEquals(1f, bottom!!.offsetFraction, 0.001f)
    }

    @Test
    fun handlesLongMultiItemListAndClampsMinThumbFraction() {
        val top = computeLazyListScrollbarGeometry(
            totalItemsCount = 20,
            visibleItems = (0..4).map { ScrollbarItemSpan(index = it, offset = it * 200, size = 200) },
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = true,
            canScrollBackward = false,
        )
        assertNotNull(top)
        assertEquals(0.25f, top!!.thumbFraction, 0.001f)
        assertEquals(0f, top.offsetFraction, 0.001f)

        val mid = computeLazyListScrollbarGeometry(
            totalItemsCount = 20,
            visibleItems = listOf(
                ScrollbarItemSpan(index = 7, offset = -100, size = 200),
                ScrollbarItemSpan(index = 8, offset = 100, size = 200),
                ScrollbarItemSpan(index = 9, offset = 300, size = 200),
                ScrollbarItemSpan(index = 10, offset = 500, size = 200),
                ScrollbarItemSpan(index = 11, offset = 700, size = 200),
                ScrollbarItemSpan(index = 12, offset = 900, size = 200),
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = true,
            canScrollBackward = true,
        )
        // visibleItemsSpan = 0.5 + 4 + 0.5 = 5, firstFractionalIndex = 7.5, maxScrollIndex = 15
        assertNotNull(mid)
        assertEquals(0.25f, mid!!.thumbFraction, 0.001f)
        assertEquals(0.5f, mid.offsetFraction, 0.001f)

        val bottom = computeLazyListScrollbarGeometry(
            totalItemsCount = 20,
            visibleItems = (15..19).map { ScrollbarItemSpan(index = it, offset = (it - 15) * 200, size = 200) },
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = false,
            canScrollBackward = true,
        )
        assertNotNull(bottom)
        assertEquals(0.25f, bottom!!.thumbFraction, 0.001f)
        assertEquals(1f, bottom.offsetFraction, 0.001f)

        val tinyThumb = computeLazyListScrollbarGeometry(
            totalItemsCount = 200,
            visibleItems = (0..1).map { ScrollbarItemSpan(index = it, offset = it * 500, size = 500) },
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            beforeContentPadding = 0,
            afterContentPadding = 0,
            canScrollForward = true,
            canScrollBackward = false,
            minThumbFraction = 0.06f,
        )
        assertNotNull(tinyThumb)
        assertEquals(0.06f, tinyThumb!!.thumbFraction, 0.001f)
    }
}
