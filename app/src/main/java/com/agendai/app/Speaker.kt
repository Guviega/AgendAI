package com.agendai.app

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.UUID

/** Fala em pt-BR usando o TextToSpeech do sistema. Se não houver voz, segue em silêncio. */
class Speaker(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var pending: Pair<String, () -> Unit>? = null
    private val callbacks = mutableMapOf<String, () -> Unit>()

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS &&
            tts.setLanguage(Locale.forLanguageTag("pt-BR")) >= TextToSpeech.LANG_AVAILABLE
        pending?.let { (text, done) -> pending = null; say(text, done) }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}
            override fun onDone(utteranceId: String) = finish(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = finish(utteranceId)
        })
    }

    private var initialized = false

    private fun finish(id: String) {
        val cb = synchronized(callbacks) { callbacks.remove(id) } ?: return
        main.post(cb)
    }

    /** Fala [text] e chama [done] ao terminar (ou imediatamente se não houver voz). */
    fun say(text: String, done: () -> Unit = {}) {
        if (!ready) {
            // Ainda inicializando: guarda o pedido; se falhar, segue sem voz depois de 1,5 s.
            if (pending == null && !initialized) {
                pending = text to done
                initialized = true
                main.postDelayed({ pending?.let { pending = null; it.second() } }, 1500)
            } else done()
            return
        }
        val id = UUID.randomUUID().toString()
        synchronized(callbacks) { callbacks[id] = done }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
