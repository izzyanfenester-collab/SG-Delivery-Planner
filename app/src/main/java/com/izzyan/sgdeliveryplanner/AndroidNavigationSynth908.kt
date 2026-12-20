package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

internal interface NavigationSynth908 : AutoCloseable {
    val ready: Boolean
    fun start()
    fun prepare(sentences: List<String>)
    /** On the main thread. Caller owns the created playback file. */
    fun render(sentence: String, callback: (File?) -> Unit)
    fun cancelRender()
}

/** Pre-synthesize likely turns without taking audio focus. Every clip uses one
 * selected local English voice, with no recorded or online fallback. */
internal class AndroidNavigationSynth908(private val app: Context) : NavigationSynth908 {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var chosen: Voice? = null
    private var serial = 0L
    private var closed = false
    private var starting = false
    private var wanted = emptyList<String>()
    private var pending: Job? = null
    private val prepared = LinkedHashMap<String, File>(32, 0.75f, true)
    private val failures = mutableSetOf<String>()
    override var ready by mutableStateOf(false)
        private set

    private data class Job(val id: String, val text: String, val file: File, var play: ((File?) -> Unit)?)

    override fun start() {
        if (closed || starting || engine != null) return
        starting = true
        runCatching {
            engine = TextToSpeech(app) { status -> main.post { initialize(status) } }
        }.onFailure { starting = false }
    }

    private fun initialize(status: Int) {
        starting = false
        if (closed) return
        val tts = engine ?: return
        if (status != TextToSpeech.SUCCESS) return
        runCatching {
            val voice = tts.voices.orEmpty().filter {
                it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.sortedWith(compareByDescending<Voice> {
                when (it.locale.country) { "SG" -> 3; "GB" -> 2; "US" -> 1; else -> 0 }
            }.thenByDescending { it.quality }.thenBy { it.latency }.thenBy { it.name })
                .firstOrNull { tts.setVoice(it) == TextToSpeech.SUCCESS && tts.voice?.name == it.name }
                ?: return
            check(tts.setSpeechRate(1f) == TextToSpeech.SUCCESS)
            check(tts.setPitch(1f) == TextToSpeech.SUCCESS)
            check(tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit
                override fun onDone(utteranceId: String) { main.post { finish(utteranceId, true) } }
                @Deprecated("Legacy Android callback")
                override fun onError(utteranceId: String) { main.post { finish(utteranceId, false) } }
                override fun onError(utteranceId: String, errorCode: Int) {
                    main.post { finish(utteranceId, false) }
                }
            }) == TextToSpeech.SUCCESS)
            chosen = voice
            ready = true
            pump()
        }
    }

    override fun prepare(sentences: List<String>) {
        val latest = sentences.distinct().take(8)
        if (wanted == latest) return
        wanted = latest
        failures.retainAll(latest.toSet())
        if (pending?.let { it.play == null && it.text !in latest } == true) cancelPending()
        pump()
    }

    override fun render(sentence: String, callback: (File?) -> Unit) {
        if (closed || !ready) { callback(null); return }
        prepared[sentence]?.let { cached ->
            val copy = playbackCopy(cached)
            if (copy != null) { callback(copy); return }
            prepared.remove(sentence)?.delete()
        }
        pending?.let {
            if (it.text == sentence) { it.play = callback; return }
            cancelPending()
        }
        begin(sentence, callback)
    }

    private fun playbackCopy(file: File): File? {
        val dest = runCatching { File.createTempFile("sgspeech-play-", ".wav", app.cacheDir) }.getOrNull() ?: return null
        return runCatching { file.copyTo(dest, overwrite = true); dest }
            .getOrElse { dest.delete(); null }
    }

    private fun pump() {
        if (!ready || closed || pending != null) return
        wanted.firstOrNull { it !in prepared && it !in failures }?.let { begin(it, null) }
    }

    private fun begin(text: String, play: ((File?) -> Unit)?) {
        val tts = engine
        val voice = chosen
        if (tts == null || voice == null || tts.voice?.name != voice.name) {
            ready = false
            play?.invoke(null)
            return
        }
        val file = runCatching { File.createTempFile("sgspeech-cache-", ".wav", app.cacheDir) }.getOrNull()
        if (file == null) { failures += text; play?.invoke(null); return }
        val id = "sgvoice-" + (++serial)
        pending = Job(id, text, file, play)
        val accepted = runCatching { tts.synthesizeToFile(text, Bundle(), file, id) }.getOrNull()
        if (accepted != TextToSpeech.SUCCESS) finish(id, false)
        else main.postDelayed({
            if (pending?.id == id) {
                runCatching { tts.stop() }
                finish(id, false)
            }
        }, 4_500L)
    }

    private fun finish(id: String, succeeded: Boolean) {
        val job = pending?.takeIf { it.id == id } ?: return
        pending = null
        val valid = succeeded && job.file.length() in 45L..2_000_000L
        if (valid) {
            prepared.put(job.text, job.file)?.delete()
            while (prepared.size > 24) {
                val first = prepared.entries.first()
                prepared.remove(first.key)?.delete()
            }
        } else {
            job.file.delete()
            failures += job.text
        }
        job.play?.invoke(if (valid) playbackCopy(job.file) else null)
        pump()
    }

    private fun cancelPending() {
        val old = pending ?: return
        pending = null
        runCatching { engine?.stop() }
        old.file.delete()
    }

    override fun cancelRender() {
        if (pending?.play != null) cancelPending()
    }

    override fun close() {
        closed = true
        ready = false
        cancelPending()
        prepared.values.forEach { it.delete() }
        prepared.clear()
        runCatching { engine?.shutdown() }
    }
}
