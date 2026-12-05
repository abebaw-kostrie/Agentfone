package com.example.voice

/**
 * Converts Envo Code Markdown/code responses into natural, conversational spoken English
 * for Text-to-Speech, skipping raw code syntax, diffs, URLs, and markdown punctuation.
 */
object SpeechTextFormatter {

    private val FENCED_CODE_REGEX = Regex("```([a-zA-Z0-9_+#.-]*)\\s*[\\s\\S]*?```")
    private val UNCLOSED_FENCE_REGEX = Regex("```[\\s\\S]*$")
    private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val RAW_URL_REGEX = Regex("https?://\\S+")
    private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
    private val HEADING_REGEX = Regex("(?m)^#{1,6}\\s*")
    private val BLOCKQUOTE_REGEX = Regex("(?m)^>\\s*")
    private val BULLET_REGEX = Regex("(?m)^\\s*[-*•+]\\s+")
    private val NUMBERED_LIST_REGEX = Regex("(?m)^\\s*\\d+\\.\\s+")
    private val TABLE_DIVIDER_REGEX = Regex("(?m)^\\|?[\\s:-]+\\|[\\s|:-]*$")
    private val BOLD_ITALIC_REGEX = Regex("[*_~]{1,3}")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]+")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{2,}")

    fun toSpokenText(markdown: String, maxChars: Int = 1400): String {
        if (markdown.isBlank()) return ""

        var codeMentioned = false
        var text = markdown.replace("\r\n", "\n")

        // Replace fenced code blocks with concise natural pair-programmer cues
        text = FENCED_CODE_REGEX.replace(text) { match ->
            val lang = match.groupValues.getOrElse(1) { "" }.trim().lowercase()
            if (codeMentioned) {
                " "
            } else {
                codeMentioned = true
                when (lang) {
                    "diff" -> " I updated the code changes in chat. "
                    "bash", "sh", "powershell", "ps1", "shell" -> " I put the command in chat. "
                    "" -> " I shared the code snippet in chat. "
                    else -> " I wrote the ${friendlyLanguageName(lang)} code in chat. "
                }
            }
        }

        // Drop any unclosed trailing fence (e.g., mid-stream)
        text = UNCLOSED_FENCE_REGEX.replace(text, "")

        // Remove markdown tables divider rows and convert pipes to pauses
        text = TABLE_DIVIDER_REGEX.replace(text, "")
        text = text.replace("|", ", ")

        // Links -> readable label; bare URLs -> "the link"
        text = MARKDOWN_LINK_REGEX.replace(text, "$1")
        text = RAW_URL_REGEX.replace(text, "the link")

        // Strip markdown syntax while preserving readable words
        text = INLINE_CODE_REGEX.replace(text) { m ->
            val inner = m.groupValues[1].trim()
            // Avoid reading huge file paths or JSON blobs character-by-character
            if (inner.length > 48 || inner.contains("{") || inner.contains("=>")) {
                "the snippet"
            } else {
                inner.replace("_", " ").replace("/", " slash ")
            }
        }
        text = HEADING_REGEX.replace(text, "")
        text = BLOCKQUOTE_REGEX.replace(text, "")
        text = BULLET_REGEX.replace(text, "")
        text = NUMBERED_LIST_REGEX.replace(text, "")
        text = BOLD_ITALIC_REGEX.replace(text, "")

        text = MULTI_SPACE_REGEX.replace(text, " ")
        text = MULTI_NEWLINE_REGEX.replace(text, ". ")
        text = text.replace("\n", ". ")
            .replace("..", ".")
            .replace(". .", ".")
            .replace(", .", ".")
            .trim()

        if (text.length > maxChars) {
            val cut = text.lastIndexOf('.', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
            text = text.substring(0, cut).trimEnd('.', ' ') + ". Check the chat for the rest of the details."
        }
        return text
    }

    /**
     * Splits spoken text into smooth TTS chunks (under [maxChunkChars]) at sentence boundaries.
     */
    fun splitIntoUtterances(spokenText: String, maxChunkChars: Int = 340): List<String> {
        val clean = spokenText.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxChunkChars) return listOf(clean)

        val chunks = mutableListOf<String>()
        var remaining = clean
        while (remaining.length > maxChunkChars) {
            val window = remaining.substring(0, maxChunkChars)
            val splitAt = maxOf(
                window.lastIndexOf(". "),
                window.lastIndexOf("! "),
                window.lastIndexOf("? "),
            ).takeIf { it >= maxChunkChars / 3 }
                ?: window.lastIndexOf(' ').takeIf { it >= maxChunkChars / 3 }
                ?: maxChunkChars

            val piece = remaining.substring(0, splitAt + 1).trim()
            if (piece.isNotEmpty()) chunks.add(piece)
            remaining = remaining.substring((splitAt + 1).coerceAtMost(remaining.length)).trim()
        }
        if (remaining.isNotEmpty()) chunks.add(remaining)
        return chunks
    }

    private fun friendlyLanguageName(lang: String): String = when (lang) {
        "js", "javascript" -> "JavaScript"
        "ts", "typescript" -> "TypeScript"
        "tsx" -> "React TypeScript"
        "jsx" -> "React"
        "py", "python" -> "Python"
        "kt", "kotlin" -> "Kotlin"
        "html" -> "HTML"
        "css" -> "CSS"
        "json" -> "JSON"
        "sql" -> "SQL"
        "yaml", "yml" -> "YAML"
        else -> lang.uppercase()
    }
}

/**
 * Buffers streaming assistant tokens and emits ready-to-speak clean sentences as soon as
 * sentence boundaries arrive, skipping anything inside open fenced code blocks.
 */
class StreamingSentenceExtractor {
    private val rawBuffer = StringBuilder()
    private var inCodeFence = false
    private var emittedChars = 0
    private var announcedCodeOnce = false

    fun reset() {
        rawBuffer.clear()
        inCodeFence = false
        emittedChars = 0
        announcedCodeOnce = false
    }

    fun appendAndExtract(token: String): List<String> {
        if (token.isEmpty()) return emptyList()
        rawBuffer.append(token)
        return extractReadySentences(flushAll = false)
    }

    fun flushRemainder(): List<String> = extractReadySentences(flushAll = true)

    private fun extractReadySentences(flushAll: Boolean): List<String> {
        val current = rawBuffer.toString()
        // If we are inside an unclosed ``` code fence, hold until it closes (unless flushing)
        val fenceCount = Regex("```").findAll(current).count()
        inCodeFence = (fenceCount % 2) == 1
        if (inCodeFence && !flushAll) {
            return emptyList()
        }

        val ready = mutableListOf<String>()
        if (flushAll) {
            val tail = current.trim()
            rawBuffer.clear()
            if (tail.isNotEmpty() && emittedChars < 1400) {
                val spoken = SpeechTextFormatter.toSpokenText(tail, maxChars = (1400 - emittedChars).coerceAtLeast(120))
                if (spoken.isNotBlank()) {
                    emittedChars += spoken.length
                    ready.addAll(SpeechTextFormatter.splitIntoUtterances(spoken))
                }
            }
            return ready
        }

        // Look for a complete sentence boundary outside code fences
        val boundaryIdx = findLastSafeBoundary(current)
        if (boundaryIdx <= 0) return emptyList()

        val segment = current.substring(0, boundaryIdx + 1)
        rawBuffer.delete(0, boundaryIdx + 1)

        if (emittedChars >= 1350) return emptyList()

        var spoken = SpeechTextFormatter.toSpokenText(segment, maxChars = 420)
        if (spoken.contains("in chat.") && announcedCodeOnce) {
            spoken = spoken.replace(Regex("I (wrote|shared|put|updated)[^.]+in chat\\."), "").trim()
        } else if (spoken.contains("in chat.")) {
            announcedCodeOnce = true
        }

        if (spoken.length >= 6) {
            emittedChars += spoken.length
            ready.addAll(SpeechTextFormatter.splitIntoUtterances(spoken))
        }
        return ready
    }

    private fun findLastSafeBoundary(text: String): Int {
        // Never split while text ends right after a numbered bullet like "1."
        val candidates = listOf(". ", "! ", "? ", ".\n", "!\n", "?\n", "\n\n")
        var best = -1
        for (marker in candidates) {
            val idx = text.lastIndexOf(marker)
            if (idx > best) {
                // Ensure we have at least a short meaningful phrase before speaking
                if (idx >= 24 || (marker == "\n\n" && idx >= 12)) {
                    best = idx + marker.length - 1
                }
            }
        }
        return best
    }
}
