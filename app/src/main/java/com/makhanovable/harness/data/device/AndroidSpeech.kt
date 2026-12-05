package com.makhanovable.harness.data.device

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.makhanovable.harness.domain.device.Speaker
import com.makhanovable.harness.domain.device.SpeechListener
import com.makhanovable.harness.domain.device.UserConfirmer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

private const val LANGUAGE_TAG = "ru-RU"

/** One-shot recognition on top of the system [SpeechRecognizer] (must live on the main thread). */
@Singleton
class AndroidSpeechListener @Inject constructor(
    @ApplicationContext private val context: Context,
) : SpeechListener {

    override suspend fun listenOnce(): String? = withContext(Dispatchers.Main) {
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!micGranted || !SpeechRecognizer.isRecognitionAvailable(context)) return@withContext null

        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (cont.isActive) cont.resume(text?.takeIf { it.isNotBlank() })
                    }

                    override fun onError(error: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                recognizer.startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE_TAG)
                        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                )
            }
        } finally {
            recognizer.destroy()
        }
    }
}

@Singleton
class TtsSpeaker @Inject constructor(
    @ApplicationContext private val context: Context,
) : Speaker {

    private val ready = CompletableDeferred<Boolean>()
    private val tts: TextToSpeech by lazy {
        TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    }

    override suspend fun speak(text: String) {
        if (text.isBlank()) return
        withContext(Dispatchers.Main) {
            val engine = tts
            if (!ready.await()) return@withContext
            engine.language = Locale.forLanguageTag(LANGUAGE_TAG)

            val done = CompletableDeferred<Unit>()
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    done.complete(Unit)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    done.complete(Unit)
                }
            })
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            withTimeoutOrNull(SPEAK_TIMEOUT_MS) { done.await() }
        }
    }

    private companion object {
        const val SPEAK_TIMEOUT_MS = 20_000L
    }
}

/** Reads the question aloud and accepts only an explicit spoken "yes". Anything else is a no. */
@Singleton
class VoiceUserConfirmer @Inject constructor(
    private val speaker: Speaker,
    private val listener: SpeechListener,
) : UserConfirmer {

    override suspend fun confirm(question: String): Boolean {
        speaker.speak("$question Скажите да или нет.")
        val answer = listener.listenOnce()?.lowercase() ?: return false
        val words = answer.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        if (words.any { it in NO }) return false
        return words.any { it in YES }
    }

    private companion object {
        val YES = setOf("да", "подтверждаю", "подтверди", "давай", "иә", "yes", "ок", "окей")
        val NO = setOf("нет", "не", "отмена", "отмени", "стоп", "жоқ", "no")
    }
}
