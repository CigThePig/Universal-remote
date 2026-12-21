package dev.ross.remote

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import java.util.Locale
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object OfflineCatalog {
    private val lock = Mutex()
    private var loaded: ShowIndex? = null
    suspend fun load(context: Context): ShowIndex = withContext(Dispatchers.IO) {
        lock.withLock {
            loaded ?: context.assets.open("netflix.tsv").bufferedReader().useLines {
                ShowIndex.read(it)
            }.also { loaded = it }
        }
    }
}

internal sealed interface Hearing {
    data object Idle : Hearing
    data object Starting : Hearing
    data class Listening(val words: String = "", val volume: Float = 0f) : Hearing
    data class Final(val words: List<String>, val confidence: Float?) : Hearing
    data class Problem(val message: Int) : Hearing
}

// One short, user-initiated utterance. No audio buffers, cloud fallback or persistent transcript.
internal interface ShowMic {
    val supported: Boolean
    fun listen(emit: (Hearing) -> Unit)
    fun cancel()
}

internal val LocalShowMic = staticCompositionLocalOf<ShowMic?> { null }

internal class AndroidShowMic(private val context: Context) : ShowMic {
    override val supported = Build.VERSION.SDK_INT >= 31 && runCatching {
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }.getOrDefault(false)
    private var current: SpeechRecognizer? = null

    override fun cancel() {
        val old = current ?: return
        current = null
        runCatching { old.cancel() }
        runCatching { old.destroy() }
    }

    private fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        val language = Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
    }

    fun requestEnglish(): Boolean {
        if (!supported || Build.VERSION.SDK_INT < 33) return false
        cancel()
        return runCatching {
            val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            current = engine
            engine.triggerModelDownload(speechIntent())
        }.isSuccess
    }

    override fun listen(emit: (Hearing) -> Unit) {
        cancel()
        if (!supported || Build.VERSION.SDK_INT < 31) {
            emit(Hearing.Problem(R.string.shows_no_engine))
            return
        }
        emit(Hearing.Starting)
        try {
            val session = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            current = session
            session.setRecognitionListener(object : RecognitionListener {
                var partial = ""
                private fun post(state: Hearing) {
                    if (current === session) emit(state)
                }
                private fun finish(state: Hearing) {
                    if (current !== session) return
                    current = null
                    runCatching { session.destroy() }
                    emit(state)
                }
                override fun onReadyForSpeech(params: Bundle?) = post(Hearing.Listening())
                override fun onBeginningOfSpeech() = post(Hearing.Listening(partial))
                override fun onRmsChanged(rmsdB: Float) =
                    post(Hearing.Listening(partial, (rmsdB / 10f).coerceIn(0f, 1f)))
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {
                    partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.take(180).orEmpty()
                    post(Hearing.Listening(partial))
                }
                override fun onResults(results: Bundle?) {
                    val values = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty().take(3)
                    val score = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
                    finish(if (values.firstOrNull().isNullOrBlank()) Hearing.Problem(R.string.shows_no_match)
                        else Hearing.Final(values, score))
                }
                override fun onError(error: Int) = finish(Hearing.Problem(when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.shows_denied
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        R.string.shows_language
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> R.string.shows_no_match
                    else -> R.string.shows_mic_error
                }))
            })
            session.startListening(speechIntent())
        } catch (_: RuntimeException) {
            cancel()
            emit(Hearing.Problem(R.string.shows_mic_error))
        }
    }
}
