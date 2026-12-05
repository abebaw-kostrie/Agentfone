package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

enum class VoiceBuddyPhase {
    OFF,
    LISTENING,
    THINKING,
    SPEAKING,
    PAUSED,
}

data class VoiceBuddyState(
    val phase: VoiceBuddyPhase = VoiceBuddyPhase.OFF,
    val partialTranscript: String = "",
    val lastUserUtterance: String = "",
    val lastSpokenCaption: String = "",
    val micLevel: Float = 0f,
    val speechRate: Float = 1.08f,
    val autoContinue: Boolean = true,
    val announceProgress: Boolean = true,
    val isTtsReady: Boolean = false,
    val speakingMessageId: String? = null,
    val errorText: String? = null,
)

/**
 * Hands-Free Voice Coding Buddy Engine combining Android SpeechRecognizer (live partial
 * transcripts + RMS audio metering + quiet backoff auto-restart) and Android TextToSpeech
 * (sentence-by-sentence streaming playback + barge-in interruption + standalone read-aloud).
 */
class EnvoVoiceController(
    context: Context,
    private val onSendPrompt: (String) -> Unit,
    private val onCancelTurn: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(VoiceBuddyState())
    val state: StateFlow<VoiceBuddyState> = _state.asStateFlow()

    private val sentenceExtractor = StreamingSentenceExtractor()
    private val pendingUtterances = AtomicInteger(0)
    private val utteranceTextMap = mutableMapOf<String, String>()

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isTurnCurrentlyRunning: Boolean = false
    private var turnSpokeAnything: Boolean = false
    private var lastAnnouncedMilestone: String = ""
    private var lastMilestoneAtMs: Long = 0L
    private var released = false

    private val restartListenRunnable = Runnable {
        if (!released && _state.value.phase == VoiceBuddyPhase.LISTENING) {
            startRecognizerOnMain()
        }
    }

    init {
        initTts()
    }

    private fun initTts() {
        tts = TextToSpeech(appContext) { status ->
            if (released) return@TextToSpeech
            val ok = status == TextToSpeech.SUCCESS
            if (ok) {
                val engine = tts
                if (engine != null) {
                    val langRes = engine.setLanguage(Locale.getDefault())
                    if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        engine.setLanguage(Locale.US)
                    }
                    // Prefer a high-quality non-legacy voice if available
                    runCatching {
                        val preferred = engine.voices
                            ?.filter { it.locale.language == Locale.getDefault().language && !it.isNetworkConnectionRequired }
                            ?.maxByOrNull { it.quality }
                        if (preferred != null) {
                            engine.voice = preferred
                        }
                    }
                    engine.setSpeechRate(_state.value.speechRate)
                    engine.setPitch(1.0f)
                    engine.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                mainHandler.post {
                                    if (released) return@post
                                    val caption = utteranceId?.let { utteranceTextMap[it] }
                                    if (!caption.isNullOrBlank()) {
                                        _state.update { it.copy(lastSpokenCaption = caption) }
                                    }
                                }
                            }

                            override fun onDone(utteranceId: String?) {
                                handleUtteranceEnded(utteranceId)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                handleUtteranceEnded(utteranceId)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                handleUtteranceEnded(utteranceId)
                            }
                        },
                    )
                }
            }
            mainHandler.post {
                _state.update {
                    it.copy(
                        isTtsReady = ok,
                        errorText = if (ok) it.errorText else "Text-to-Speech engine unavailable on this device.",
                    )
                }
            }
        }
    }

    private fun handleUtteranceEnded(utteranceId: String?) {
        mainHandler.post {
            if (released) return@post
            if (utteranceId != null) {
                utteranceTextMap.remove(utteranceId)
            }
            val remaining = pendingUtterances.decrementAndGet().coerceAtLeast(0)
            if (remaining == 0) {
                val st = _state.value
                if (st.speakingMessageId != null) {
                    _state.update { it.copy(speakingMessageId = null) }
                }
                if (st.phase == VoiceBuddyPhase.SPEAKING) {
                    if (isTurnCurrentlyRunning) {
                        _state.update { it.copy(phase = VoiceBuddyPhase.THINKING) }
                    } else if (st.autoContinue) {
                        // Brief natural breath before resuming hands-free listening
                        _state.update {
                            it.copy(
                                phase = VoiceBuddyPhase.LISTENING,
                                partialTranscript = "",
                                micLevel = 0f,
                            )
                        }
                        mainHandler.removeCallbacks(restartListenRunnable)
                        mainHandler.postDelayed(restartListenRunnable, 450L)
                    } else {
                        _state.update { it.copy(phase = VoiceBuddyPhase.PAUSED, micLevel = 0f) }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Hands-Free Session Controls
    // ------------------------------------------------------------------

    fun startHandsFreeSession() {
        mainHandler.post {
            if (released) return@post
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _state.update {
                    it.copy(
                        phase = VoiceBuddyPhase.PAUSED,
                        errorText = "Speech recognition service is unavailable on this device.",
                    )
                }
                return@post
            }
            stopTtsInternal()
            sentenceExtractor.reset()
            turnSpokeAnything = false
            _state.update {
                it.copy(
                    phase = if (isTurnCurrentlyRunning) VoiceBuddyPhase.THINKING else VoiceBuddyPhase.LISTENING,
                    partialTranscript = "",
                    lastSpokenCaption = "",
                    micLevel = 0f,
                    errorText = null,
                    speakingMessageId = null,
                )
            }
            if (!isTurnCurrentlyRunning) {
                startRecognizerOnMain()
            }
        }
    }

    fun exitHandsFreeSession() {
        mainHandler.post {
            mainHandler.removeCallbacks(restartListenRunnable)
            stopRecognizerOnMain()
            stopTtsInternal()
            sentenceExtractor.reset()
            _state.update {
                it.copy(
                    phase = VoiceBuddyPhase.OFF,
                    partialTranscript = "",
                    lastSpokenCaption = "",
                    micLevel = 0f,
                    errorText = null,
                    speakingMessageId = null,
                )
            }
        }
    }

    fun pauseListening() {
        mainHandler.post {
            mainHandler.removeCallbacks(restartListenRunnable)
            stopRecognizerOnMain()
            stopTtsInternal()
            _state.update {
                it.copy(
                    phase = VoiceBuddyPhase.PAUSED,
                    partialTranscript = "",
                    micLevel = 0f,
                )
            }
        }
    }

    /**
     * Barge-in / Tap-to-Talk: interrupts Envo if speaking, or resumes listening from paused state.
     */
    fun interruptAndListen() {
        mainHandler.post {
            if (released) return@post
            mainHandler.removeCallbacks(restartListenRunnable)
            stopTtsInternal()
            sentenceExtractor.reset()
            _state.update {
                it.copy(
                    phase = VoiceBuddyPhase.LISTENING,
                    partialTranscript = "",
                    micLevel = 0f,
                    errorText = null,
                )
            }
            startRecognizerOnMain()
        }
    }

    fun cycleSpeechRate() {
        val speeds = listOf(0.92f, 1.08f, 1.22f, 1.38f)
        val cur = _state.value.speechRate
        val next = speeds.firstOrNull { it > cur + 0.03f } ?: speeds.first()
        _state.update { it.copy(speechRate = next) }
        tts?.setSpeechRate(next)
    }

    fun toggleAutoContinue() {
        _state.update { it.copy(autoContinue = !it.autoContinue) }
    }

    fun toggleAnnounceProgress() {
        _state.update { it.copy(announceProgress = !it.announceProgress) }
    }

    // ------------------------------------------------------------------
    // Standalone Message Read-Aloud (for normal chat screen)
    // ------------------------------------------------------------------

    fun toggleSpeakMessage(messageId: String, markdown: String) {
        mainHandler.post {
            if (released) return@post
            if (_state.value.speakingMessageId == messageId) {
                stopTtsInternal()
                _state.update { it.copy(speakingMessageId = null) }
                return@post
            }
            val spoken = SpeechTextFormatter.toSpokenText(markdown)
            if (spoken.isBlank()) return@post
            stopTtsInternal()
            _state.update { it.copy(speakingMessageId = messageId) }
            val chunks = SpeechTextFormatter.splitIntoUtterances(spoken)
            chunks.forEachIndexed { index, chunk ->
                enqueueUtterance(chunk, flush = index == 0)
            }
        }
    }

    // ------------------------------------------------------------------
    // Agent Streaming & Turn Signals (called from ConsoleScreen LaunchedEffect)
    // ------------------------------------------------------------------

    fun onAgentTurnStateChanged(running: Boolean) {
        mainHandler.post {
            isTurnCurrentlyRunning = running
            if (_state.value.phase == VoiceBuddyPhase.OFF) return@post
            if (running) {
                mainHandler.removeCallbacks(restartListenRunnable)
                stopRecognizerOnMain()
                if (_state.value.phase == VoiceBuddyPhase.LISTENING) {
                    _state.update { it.copy(phase = VoiceBuddyPhase.THINKING, micLevel = 0f) }
                }
            }
        }
    }

    fun onAgentTokenChunk(token: String) {
        mainHandler.post {
            val st = _state.value
            if (st.phase == VoiceBuddyPhase.OFF || st.phase == VoiceBuddyPhase.PAUSED) return@post
            val readySentences = sentenceExtractor.appendAndExtract(token)
            if (readySentences.isNotEmpty()) {
                turnSpokeAnything = true
                _state.update { it.copy(phase = VoiceBuddyPhase.SPEAKING) }
                readySentences.forEach { sentence ->
                    enqueueUtterance(sentence, flush = false)
                }
            }
        }
    }

    fun onAgentMilestone(phase: String, label: String) {
        mainHandler.post {
            val st = _state.value
            if (st.phase == VoiceBuddyPhase.OFF || st.phase == VoiceBuddyPhase.PAUSED || !st.announceProgress) {
                return@post
            }
            // Only speak genuinely useful brief milestones (not noisy repeated heartbeats)
            val now = System.currentTimeMillis()
            val clean = when (phase) {
                "preview" -> "Live preview is ready."
                "tool" -> if (label.startsWith("Running ") || label.startsWith("Editing ") || label.startsWith("Writing ")) {
                    label.take(46)
                } else {
                    ""
                }
                else -> ""
            }
            if (clean.isBlank()) return@post
            if (clean == lastAnnouncedMilestone || now - lastMilestoneAtMs < 6500L) return@post
            if (pendingUtterances.get() > 0) return@post

            lastAnnouncedMilestone = clean
            lastMilestoneAtMs = now
            _state.update { it.copy(phase = VoiceBuddyPhase.SPEAKING) }
            enqueueUtterance(clean, flush = false)
        }
    }

    fun onAgentTurnComplete(finalText: String, reason: String) {
        mainHandler.post {
            isTurnCurrentlyRunning = false
            val st = _state.value
            if (st.phase == VoiceBuddyPhase.OFF) {
                sentenceExtractor.reset()
                turnSpokeAnything = false
                return@post
            }
            if (reason == "cancelled") {
                sentenceExtractor.reset()
                turnSpokeAnything = false
                if (st.phase != VoiceBuddyPhase.PAUSED) {
                    if (st.autoContinue) {
                        _state.update { it.copy(phase = VoiceBuddyPhase.LISTENING, partialTranscript = "") }
                        mainHandler.postDelayed(restartListenRunnable, 450L)
                    } else {
                        _state.update { it.copy(phase = VoiceBuddyPhase.PAUSED) }
                    }
                }
                return@post
            }

            val remainingSentences = sentenceExtractor.flushRemainder().toMutableList()
            if (!turnSpokeAnything && remainingSentences.isEmpty() && finalText.isNotBlank()) {
                val spoken = SpeechTextFormatter.toSpokenText(finalText)
                remainingSentences.addAll(SpeechTextFormatter.splitIntoUtterances(spoken))
            }
            turnSpokeAnything = false
            sentenceExtractor.reset()

            if (remainingSentences.isNotEmpty() && st.phase != VoiceBuddyPhase.PAUSED) {
                _state.update { it.copy(phase = VoiceBuddyPhase.SPEAKING) }
                remainingSentences.forEach { sentence ->
                    enqueueUtterance(sentence, flush = false)
                }
            } else if (pendingUtterances.get() == 0 && st.phase != VoiceBuddyPhase.PAUSED) {
                if (st.autoContinue) {
                    _state.update { it.copy(phase = VoiceBuddyPhase.LISTENING, partialTranscript = "") }
                    mainHandler.postDelayed(restartListenRunnable, 450L)
                } else {
                    _state.update { it.copy(phase = VoiceBuddyPhase.PAUSED) }
                }
            }
        }
    }

    fun onAgentTurnError(message: String) {
        mainHandler.post {
            isTurnCurrentlyRunning = false
            sentenceExtractor.reset()
            turnSpokeAnything = false
            val st = _state.value
            if (st.phase == VoiceBuddyPhase.OFF) return@post
            _state.update { it.copy(phase = VoiceBuddyPhase.SPEAKING, errorText = message) }
            enqueueUtterance("Heads up, I hit an error: ${message.take(120)}", flush = true)
        }
    }

    // ------------------------------------------------------------------
    // Internal SpeechRecognizer & TTS plumbing
    // ------------------------------------------------------------------

    private fun startRecognizerOnMain() {
        if (released || _state.value.phase != VoiceBuddyPhase.LISTENING) return
        stopRecognizerOnMain()

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
        if (sr == null) {
            _state.update {
                it.copy(
                    phase = VoiceBuddyPhase.PAUSED,
                    errorText = "Unable to initialize Android SpeechRecognizer.",
                )
            }
            return
        }
        speechRecognizer = sr
        sr.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.update { it.copy(errorText = null, micLevel = 0.08f) }
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    // Normalize typical Android mic RMS (-2..10 dB) into 0f..1f
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _state.update { it.copy(micLevel = norm) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _state.update { it.copy(micLevel = 0f) }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _state.update { it.copy(partialTranscript = partial) }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()

                    if (_state.value.phase != VoiceBuddyPhase.LISTENING) return
                    if (spoken.isBlank()) {
                        scheduleListenRetry(550L)
                        return
                    }

                    val low = spoken.lowercase(Locale.ROOT)
                    if (low in setOf("stop", "cancel", "never mind", "nevermind", "be quiet")) {
                        onCancelTurn()
                        _state.update {
                            it.copy(
                                lastUserUtterance = spoken,
                                partialTranscript = "",
                                lastSpokenCaption = "Stopped.",
                                micLevel = 0f,
                            )
                        }
                        scheduleListenRetry(700L)
                        return
                    }

                    if (low in setOf("exit voice", "close voice", "goodbye envo", "stop listening")) {
                        exitHandsFreeSession()
                        return
                    }

                    sentenceExtractor.reset()
                    turnSpokeAnything = false
                    lastAnnouncedMilestone = ""
                    _state.update {
                        it.copy(
                            phase = VoiceBuddyPhase.THINKING,
                            lastUserUtterance = spoken,
                            partialTranscript = "",
                            micLevel = 0f,
                            errorText = null,
                        )
                    }
                    isTurnCurrentlyRunning = true
                    onSendPrompt(spoken)
                }

                override fun onError(error: Int) {
                    if (_state.value.phase != VoiceBuddyPhase.LISTENING) return
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        -> {
                            // Normal silence while user is typing on RDP: stay live hands-free
                            _state.update { it.copy(micLevel = 0f) }
                            scheduleListenRetry(650L)
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            _state.update {
                                it.copy(
                                    phase = VoiceBuddyPhase.PAUSED,
                                    micLevel = 0f,
                                    errorText = "Microphone permission is required for Voice Buddy.",
                                )
                            }
                        }
                        else -> {
                            _state.update { it.copy(micLevel = 0f) }
                            scheduleListenRetry(1100L)
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            },
        )

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            scheduleListenRetry(900L)
        }
    }

    private fun scheduleListenRetry(delayMs: Long) {
        mainHandler.removeCallbacks(restartListenRunnable)
        mainHandler.postDelayed(restartListenRunnable, delayMs)
    }

    private fun stopRecognizerOnMain() {
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    private fun enqueueUtterance(text: String, flush: Boolean) {
        val engine = tts ?: return
        if (!_state.value.isTtsReady || text.isBlank()) return
        val id = "envo_tts_${UUID.randomUUID().toString().take(8)}"
        if (flush) {
            pendingUtterances.set(0)
            utteranceTextMap.clear()
        }
        utteranceTextMap[id] = text
        pendingUtterances.incrementAndGet()
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        engine.setSpeechRate(_state.value.speechRate)
        engine.speak(text, mode, null, id)
    }

    private fun stopTtsInternal() {
        pendingUtterances.set(0)
        utteranceTextMap.clear()
        runCatching { tts?.stop() }
    }

    fun release() {
        released = true
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post {
            stopRecognizerOnMain()
            stopTtsInternal()
            runCatching { tts?.shutdown() }
            tts = null
        }
    }
}
