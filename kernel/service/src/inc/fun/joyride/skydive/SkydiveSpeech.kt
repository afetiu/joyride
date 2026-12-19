package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Speaks Joy's labels with the on-device Android text-to-speech engine.
 * Nothing leaves the phone. While speaking, [speaking] reports true so the
 * caller can mute the microphone and Joy doesn't hear her own reply.
 */
internal class SkydiveSpeech(context: Context, private val speaking: (Boolean) -> Unit) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var closed = false
    private var pending: String? = null
    private var last: String? = null
    private var serial = 0L
    private var current: String? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        main.post {
            if (closed) return@post
            ready = status == TextToSpeech.SUCCESS
            if (!ready) return@post
            tts.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            val locale = Locale.getDefault()
            if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) tts.language = locale
            pending?.let { pending = null; speak(it) }
        }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                main.post { if (!closed && id == current) speaking(true) }
            }
            override fun onDone(id: String) = finished(id)
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) = finished(id)
            override fun onError(id: String, errorCode: Int) = finished(id)
            override fun onStop(id: String, interrupted: Boolean) = finished(id)
        })
    }

    private fun finished(id: String) {
        main.post {
            if (closed || id != current) return@post
            current = null
            speaking(false)
        }
    }

    /** Speak the newest label, replacing anything still being read. Main thread only. */
    fun speak(text: String) {
        if (closed) return
        val words = text.trim().take(TextToSpeech.getMaxSpeechInputLength())
        // Labels are often re-sent unchanged. Read each distinct one once.
        if (words.isEmpty() || words == last) return
        if (!ready) { pending = words; return }
        last = words
        val id = "joy-${++serial}"
        current = id
        if (tts.speak(words, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) finished(id)
    }

    /** Stop reading now, for example when the user taps Stop. */
    fun stop() {
        if (closed) return
        pending = null
        if (current != null) {
            current = null
            tts.stop()
            speaking(false)
        }
    }

    override fun close() {
        if (closed) return
        val wasSpeaking = current != null
        closed = true
        current = null
        pending = null
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
        if (wasSpeaking) speaking(false)
    }

    companion object {
        private const val PREFS = "speech"
        private const val KEY = "spoken_replies"
        fun enabled(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
        fun setEnabled(context: Context, on: Boolean) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
