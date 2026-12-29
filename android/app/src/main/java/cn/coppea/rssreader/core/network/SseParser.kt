package cn.coppea.rssreader.core.network

data class SseEvent(
    val event: String,
    val data: String,
)

/**
 * Minimal RFC-compliant Server-Sent Events parser for streaming AI responses.
 */
object SseParser {
    fun parseSseSequence(lines: Sequence<String>, onEvent: (SseEvent) -> Unit) {
        var currentEvent = "message"
        val dataLines = ArrayList<String>()

        fun dispatch() {
            if (dataLines.isNotEmpty()) {
                onEvent(SseEvent(event = currentEvent, data = dataLines.joinToString("\n")))
                dataLines.clear()
            }
            currentEvent = "message"
        }

        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r')
            when {
                line.isEmpty() -> dispatch()
                line.startsWith(":") -> Unit
                line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trimStart()
                line.startsWith("data:") -> dataLines.add(line.removePrefix("data:").trimStart())
            }
        }
        dispatch()
    }
}
