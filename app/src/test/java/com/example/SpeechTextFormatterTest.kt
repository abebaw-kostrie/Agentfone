package com.example

import com.example.voice.SpeechTextFormatter
import com.example.voice.StreamingSentenceExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextFormatterTest {

    @Test
    fun toSpokenText_stripsMarkdownAndSummarizesCodeBlocks() {
        val md = """
            ## Fix Applied
            I updated `server.py` and **restarted** the worker.

            ```python
            def start():
                return True
            ```

            Everything is passing now! Check [the logs](https://example.com/logs).
        """.trimIndent()

        val spoken = SpeechTextFormatter.toSpokenText(md)
        assertFalse("Should not contain raw code fences", spoken.contains("```"))
        assertFalse("Should not contain raw function body", spoken.contains("def start"))
        assertFalse("Should not contain raw URL", spoken.contains("https://"))
        assertTrue("Should preserve natural prose", spoken.contains("Fix Applied"))
        assertTrue("Should preserve inline identifier cleanly", spoken.contains("server.py"))
        assertTrue("Should preserve markdown link label", spoken.contains("the logs"))
        assertTrue("Should include spoken cue for code", spoken.contains("in chat", ignoreCase = true))
    }

    @Test
    fun splitIntoUtterances_chunksLongTextOnSentenceBoundaries() {
        val longText = (1..12).joinToString(" ") { idx ->
            "Step $idx completed successfully on your workstation without any errors."
        }
        val chunks = SpeechTextFormatter.splitIntoUtterances(longText, maxChunkChars = 200)
        assertTrue("Expected multiple chunks", chunks.size >= 3)
        assertTrue("Each chunk should fit reasonably within limit", chunks.all { it.length <= 210 })
    }

    @Test
    fun streamingSentenceExtractor_emitsReadySentencesAndSkipsCodeFences() {
        val extractor = StreamingSentenceExtractor()
        val first = extractor.appendAndExtract("I found the root cause in auth right away. ")
        assertEquals(listOf("I found the root cause in auth right away."), first)

        // Open a code fence: should NOT speak code while inside fence
        val mid1 = extractor.appendAndExtract("```kotlin\nfun login() { return true }\n")
        assertTrue("Should stay silent inside open code fence", mid1.isEmpty())

        // Close code fence + add closing sentence
        val mid2 = extractor.appendAndExtract("```\nAll unit tests are green on the workstation now. ")
        assertTrue("Should emit summary after closing code fence", mid2.any { it.contains("All unit tests are green") })
        assertFalse("Should not speak raw Kotlin syntax", mid2.any { it.contains("fun login") })

        val tail = extractor.flushRemainder()
        assertTrue("Tail should be empty or clean", tail.all { !it.contains("```") })
    }
}
