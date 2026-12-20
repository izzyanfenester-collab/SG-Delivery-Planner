package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A session-scoped, offline name renderer. It never calls speak(), takes
 * audio focus, or queues a maneuver. Only the Panda player can start sound. */
internal class RoadSpeech907(private val app:Context) : AutoCloseable {
    private val thread=HandlerThread("SG-RoadNames").apply { start() }
    private val worker=Handler(thread.looper)
    private val pcm=ConcurrentHashMap<String,ByteArray>()
    private var engine:TextToSpeech?=null
    private var installed=false
    private var closed=false
    private var serial=0L
    private data class Request(val id:String,val key:String,val file:File)
    private var pending:Request?=null
    private var wanted=emptyList<String>()
    private val failed=mutableSetOf<String>()
    private var last=emptyList<String>()

    fun read(key:String):ByteArray? = pcm[key]
    fun start() {
        worker.post {
            if (closed || engine!=null) return@post
            runCatching {
                engine=TextToSpeech(app) { result -> worker.post { configure(result) } }
            }.onFailure { unavailable() }
        }
    }
    private fun unavailable() {
        installed=false
        Log.w("SGVoice907","Offline English voice unavailable, retaining recorded guidance")
    }
    private fun configure(result:Int) {
        if (closed) return
        val tts=engine ?: return
        if(result!=TextToSpeech.SUCCESS) return unavailable()
        runCatching {
            val voice=tts.voices.orEmpty().filter {
                it.locale.language=="en" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.sortedWith(compareByDescending<android.speech.tts.Voice> {
                when(it.locale.country) { "SG" -> 3; "GB" -> 2; "US" -> 1; else -> 0 }
            }.thenByDescending { it.quality }.thenBy { it.latency }.thenBy { it.name })
                .firstOrNull { tts.setVoice(it)==TextToSpeech.SUCCESS } ?: return unavailable()
            check(tts.voice?.isNetworkConnectionRequired==false && tts.voice?.locale?.language=="en")
            check(tts.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(id:String) = Unit
                override fun onDone(id:String) { worker.post { finish(id,true) } }
                @kotlin.Deprecated("Legacy TTS error callback")
                override fun onError(id:String) { worker.post { finish(id,false) } }
                override fun onError(id:String,errorCode:Int) { worker.post { finish(id,false) } }
            })==TextToSpeech.SUCCESS)
            installed=true
            Log.i("SGVoice907","Offline English road synthesis ready, locale="+voice.locale)
            pump()
        }.onFailure { unavailable() }
    }

    /** Called on route adoption and progress, well before a speech threshold. */
    fun prepare(roads: Array<out RoadTarget907?>) {
        val keys=roads.filterNotNull().filter { PandaVoiceMapper.recordedName(it)==null }
            .map { it.speech }.distinct().take(3)
        if (keys==last) return
        last=keys
        worker.post {
            if (!closed) {
                wanted=keys
                pcm.keys.toList().filterNot(keys::contains).forEach { pcm.remove(it) }
                failed.retainAll(keys.toSet())
                if(pending?.key !in keys) cancelPending()
                pump()
            }
        }
    }
    private fun pump() {
        if (!installed || closed || pending!=null) return
        val key=wanted.firstOrNull { !pcm.containsKey(it) && it !in failed } ?: return
        val file=runCatching { File.createTempFile("sgroad_",".wav",app.cacheDir) }.getOrNull() ?: return
        val id="road-"+(++serial)
        pending=Request(id,key,file)
        val result=runCatching {
            val tts=checkNotNull(engine)
            check(tts.voice?.isNetworkConnectionRequired==false && tts.voice?.locale?.language=="en")
            tts.synthesizeToFile(key,Bundle(),file,id)
        }.getOrNull()
        if (result!=TextToSpeech.SUCCESS) finish(id,false)
        else worker.postDelayed({
            if (pending?.id==id) {
                runCatching { engine?.stop() }
                finish(id,false)
            }
        },5000L)
    }
    private fun finish(id:String,ok:Boolean) {
        val job=pending?.takeIf { it.id==id } ?: return
        pending=null
        val bytes=if(ok && job.key in wanted && job.file.length() in 44L..5_000_000L)
            runCatching { RoadPcm907.decode(job.file.readBytes()) }.getOrNull() else null
        job.file.delete()
        if(bytes!=null) pcm[job.key]=bytes else failed+=job.key
        pump()
    }
    private fun cancelPending() {
        val old=pending ?: return
        pending=null
        runCatching { engine?.stop() }
        old.file.delete()
    }
    fun clear() {
        last=emptyList()
        worker.post {
            wanted=emptyList()
            cancelPending()
            pcm.clear()
            failed.clear()
        }
    }
    override fun close() {
        worker.post {
            closed=true
            cancelPending()
            pcm.clear()
            runCatching { engine?.shutdown() }
            thread.quitSafely()
        }
    }
}
