package com.mtgpackodds.glasses

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Spoken confirmations for hands-free glasses use.
 *
 * The DAT SDK has no text-to-speech API — its speech module is speech
 * *input*. Output uses the platform [TextToSpeech] engine, whose audio
 * follows the normal Android audio route: when the glasses are connected
 * as the phone's Bluetooth audio device, confirmations play through the
 * glasses' speakers.
 *
 * Utterances requested before the engine finishes initializing are queued
 * and spoken once it is ready, so an early "Found …" is never dropped.
 */
class GlassesTts(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayDeque<String>()
    private var utteranceSeq = 0

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ready = true
                while (pending.isNotEmpty()) speakNow(pending.removeFirst())
            } else {
                Log.w(TAG, "TextToSpeech init failed with status $status")
            }
        }
    }

    fun speak(text: String) {
        if (ready) speakNow(text) else pending.addLast(text)
    }

    private fun speakNow(text: String) {
        utteranceSeq += 1
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "glasses-tts-$utteranceSeq")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        pending.clear()
    }

    private companion object {
        const val TAG = "GlassesTts"
    }
}
