package cn.coppea.rssreader

import cn.coppea.rssreader.core.network.SseEvent
import cn.coppea.rssreader.core.network.SseParser
import org.junit.Assert.assertEquals
import org.junit.Test

class SseParserTest {
    @Test
    fun parsesEventsMultiLineDataCommentsAndEofFlush() {
        val rawLines = listOf(
            ": keepalive",
            "event: meta",
            "data: {\"model\":\"gpt-4o-mini\"}",
            "",
            "event: delta",
            "data: line1",
            "data: line2",
            "",
            "event: done",
            "data: {\"ok\":true}",
        )
        val received = ArrayList<SseEvent>()
        SseParser.parseSseSequence(rawLines.asSequence()) { received.add(it) }

        assertEquals(3, received.size)
        assertEquals("meta", received[0].event)
        assertEquals("{\"model\":\"gpt-4o-mini\"}", received[0].data)
        assertEquals("delta", received[1].event)
        assertEquals("line1\nline2", received[1].data)
        assertEquals("done", received[2].event)
        assertEquals("{\"ok\":true}", received[2].data)
    }
}
