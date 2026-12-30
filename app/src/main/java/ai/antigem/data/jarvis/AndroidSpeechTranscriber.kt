package ai.antigem.data.jarvis

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import ai.antigem.data.audio.SpeechTranscriber
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dictation with the device's own speech recognizer. It needs no agent sign-in, so it also serves the wake phrase.
 * The recognizer normally ends after each sentence, and every restart plays the recognition
 * service's start sound. On API 33+ a segmented session keeps one session open across
 * sentences and pauses (results arrive via onSegmentResults), so there is no per-sentence
 * restart and no beep loop. Services that ignore segmented sessions fall back to the old
 * restart loop, with the system stream muted briefly around each start so the service's
 * start sound stays silent.
 */
class AndroidSpeechTranscriber(
    context: Context,
    private val language: () -> String
) : SpeechTranscriber {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val _amp = MutableStateFlow(0.08f)
    override val latestAmplitude: StateFlow<Float> = _amp.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    @Volatile private var active = false
    @Volatile private var paused = false
    @Volatile private var lastPartial = ""
    private var onPartial: (String) -> Unit = {}
    private var onFinal: (String) -> Unit = {}
    private var onError: (String) -> Unit = {}
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    // Segmented-session state for the current startListening() call. Reset per session in listen().
    @Volatile private var segmentedRequested = false
    @Volatile private var segmentedSeen = false
    @Volatile private var segmentedLastAt = 0L
    // Set once a service ends a requested segmented session per sentence (it ignored the
    // extra); from then on this instance uses the muted restart fallback for the session.
    @Volatile private var segmentedUnsupported = false

    override fun startTranscriptionSession(
        scope: CoroutineScope,
        cascadeId: String,
        preCursorText: String,
        postCursorText: String,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        this.onPartial = onPartialText
        this.onFinal = onFinalText
        this.onError = onError
        active = true
        paused = false
        lastPartial = ""
        segmentedSeen = false
        segmentedUnsupported = false
        main.post { begin() }
    }

    private fun begin() {
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            active = false
            onError("This device has no speech recognizer. Install or enable Google speech services.")
            return
        }
        destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(app).also { it.setRecognitionListener(listener) }
        listen()
    }

    private fun listen() {
        if (!active || paused) return
        segmentedSeen = false
        segmentedRequested = Build.VERSION.SDK_INT >= 33 && !segmentedUnsupported
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language().ifBlank { "en" })
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (segmentedRequested) {
                // One session spans pauses and sentences; utterances arrive via
                // onSegmentResults. The length extra must be an Int: a Long makes the
                // service reject it and fall back to ~5 s one-shot sessions (beep loop).
                putExtra(
                    RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                    RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                    SEGMENTED_MIN_LENGTH_MS
                )
            }
        }
        if (segmentedRequested) {
            runCatching { recognizer?.startListening(intent) }
        } else {
            startWithMutedStartSound(intent)
        }
    }

    /**
     * Fallback for pre-33 devices and services without segmented sessions: the recognizer
     * still ends per sentence, but mute STREAM_SYSTEM briefly around startListening()
     * (the service's start sound plays on that stream) so restarts stay silent. The
     * 300 ms lead lets the audio subsystem apply the mute before the sound fires.
     */
    private fun startWithMutedStartSound(intent: Intent) {
        val am = audioManager
        val previous = am?.let { runCatching { it.getStreamVolume(AudioManager.STREAM_SYSTEM) }.getOrNull() }
        if (am == null || previous == null || previous == 0) {
            runCatching { recognizer?.startListening(intent) }
            return
        }
        runCatching { am.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0) }
        main.postDelayed({
            if (!active || paused) {
                runCatching { am.setStreamVolume(AudioManager.STREAM_SYSTEM, previous, 0) }
                return@postDelayed
            }
            runCatching { recognizer?.startListening(intent) }
            main.postDelayed({
                // Restore only if nobody raised the volume meanwhile.
                runCatching {
                    if (am.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0) {
                        am.setStreamVolume(AudioManager.STREAM_SYSTEM, previous, 0)
                    }
                }
            }, 350)
        }, 300)
    }

    private fun destroy() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            _amp.value = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            segmentedLastAt = SystemClock.elapsedRealtime()
            val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (t.isNotBlank()) {
                lastPartial = t
                onPartial(t)
            }
        }

        // Segmented session (API 33+): one utterance inside the still-open session.
        // Deliver it and stay listening — restarting here would replay the start sound.
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        override fun onSegmentResults(results: Bundle?) {
            segmentedSeen = true
            segmentedLastAt = SystemClock.elapsedRealtime()
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().ifBlank { lastPartial }
            lastPartial = ""
            if (t.isNotBlank()) onFinal(t)
        }

        // The segmented session reached its minimum length (or the service ended it):
        // reopen once, instead of once per sentence.
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        override fun onEndOfSegmentedSession() {
            segmentedSeen = false
            if (active && !paused) main.postDelayed({ listen() }, 150)
        }

        override fun onResults(results: Bundle?) {
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().ifBlank { lastPartial }
            lastPartial = ""
            if (t.isNotBlank()) onFinal(t)
            if (segmentedRequested && segmentedSeen) {
                // Segmented session is still open; onEndOfSegmentedSession reopens it if it
                // ends. Watchdog: if a service ends it via onResults alone and then goes
                // quiet, reopen after 3 s instead of stalling with a dead microphone.
                main.postDelayed({
                    if (active && !paused && segmentedRequested && segmentedSeen &&
                        SystemClock.elapsedRealtime() - segmentedLastAt >= 3_000
                    ) listen()
                }, 3_000)
                return
            }
            // A requested segmented session that ends per sentence was ignored by the
            // service: don't probe it again this session, use the muted fallback.
            if (segmentedRequested) segmentedUnsupported = true
            // the recognizer stops after each sentence: go on
            main.postDelayed({ listen() }, 150)
        }

        override fun onError(error: Int) {
            if (!active) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    val t = lastPartial
                    lastPartial = ""
                    if (t.isNotBlank()) onFinal(t)
                    // Silence ending a fresh segmented request within its minimum length
                    // means the service ignored it: switch to the muted fallback.
                    if (segmentedRequested && !segmentedSeen) segmentedUnsupported = true
                    main.postDelayed({ listen() }, 250)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> main.postDelayed({ begin() }, 600)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    active = false
                    this@AndroidSpeechTranscriber.onError("Microphone permission is missing.")
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                    this@AndroidSpeechTranscriber.onError("Speech recognition needs a connection right now.")
                    main.postDelayed({ if (active) begin() }, 2000)
                }
                else -> main.postDelayed({ if (active) begin() }, 500)
            }
        }
    }

    override fun stopTranscriptionSession(onDone: ((String) -> Unit)?) {
        val rest = lastPartial
        lastPartial = ""
        active = false
        main.post { destroy() }
        onDone?.invoke(rest)
    }

    override fun cancelTranscriptionSession() {
        active = false
        lastPartial = ""
        main.post { destroy() }
    }

    override fun pauseTranscriptionSession() {
        paused = true
        main.post { runCatching { recognizer?.cancel() } }
    }

    override fun resumeTranscriptionSession() {
        paused = false
        main.post { listen() }
    }

    private companion object {
        // 5 minutes as an Int extra — see the segmented-session note in listen().
        const val SEGMENTED_MIN_LENGTH_MS = 300_000
    }
}
