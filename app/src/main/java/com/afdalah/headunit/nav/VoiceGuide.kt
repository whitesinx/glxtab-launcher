package com.afdalah.headunit.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.afdalah.headunit.Log
import java.util.Locale

/** Speaks navigation prompts with the platform text-to-speech, lowering music (Spotify etc.) while it talks. */
class VoiceGuide(context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()
    private var ready = false
    private var pending: String? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) { Log.w("Text-to-speech unavailable ($status)"); return@TextToSpeech }
        // Valhalla's prompts are English.
        tts.language = Locale.US
        tts.setAudioAttributes(attributes)
        pending?.let { pending = null; speak(it) }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { if (!isSpeaking) audio.abandonAudioFocusRequest(focus) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
        })
    }

    fun speak(text: String) {
        if (!ready) { pending = text; return }
        audio.requestAudioFocus(focus)
        // A newer prompt replaces one still being read out.
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav-${System.nanoTime()}")
    }

    fun stop() {
        pending = null
        if (ready) tts.stop()
        audio.abandonAudioFocusRequest(focus)
    }
}
