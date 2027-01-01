package com.sorastone.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread

/**
 * Plays one background loop at a time. Tracks are synthesized on a worker thread the first time
 * they are needed. It stays silent if the player already has their own music playing.
 */
class Music(ctx: Context) {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val worker = HandlerThread("music").apply { start() }
    private val bg = Handler(worker.looper)

    // only touched on the caller's (UI) thread
    private var asked = ""
    private var askedVolume = -1f
    private var paused = false

    // only touched on the worker thread
    private val cache = HashMap<String, ShortArray>()
    private var track: AudioTrack? = null
    private var playing = ""
    private var level = -1f
    private var started = false
    private var stopped = false

    /** Which loop should be heard and how loud (0 = off). Cheap to call on every frame. */
    fun want(name: String, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        if (paused || (name == asked && v == askedVolume)) return
        asked = name
        askedVolume = v
        bg.post { apply(name, v) }
    }

    fun pause() {
        paused = true
        bg.post { runCatching { track?.pause() } }
    }

    fun resume() {
        paused = false
        askedVolume = -1f
        bg.post {
            if (!stopped) runCatching { if (level > 0f) track?.play() }
        }
    }

    fun release() {
        bg.post {
            stopped = true
            drop()
            worker.quitSafely()
        }
    }

    private fun drop() {
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        playing = ""
    }

    private fun apply(name: String, volume: Float) {
        if (stopped) return
        // switching music on in the settings is a clear wish to hear it
        val turnedOn = level == 0f
        level = volume
        try {
            if (volume <= 0.01f) {
                drop()
                return
            }
            if (name == playing) {
                track?.setVolume(volume)
                return
            }
            // somebody's own music or video is playing: leave it alone
            if (!started && !turnedOn && audio?.isMusicActive == true) return
            val data = cache.getOrPut(name) { MusicScore.render(name) }
            drop()
            val next = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(MusicScore.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(data.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            next.write(data, 0, data.size)
            next.setLoopPoints(0, data.size, -1)
            next.setVolume(volume)
            next.play()
            track = next
            started = true
            playing = name
        } catch (e: Exception) {
            // Music is optional – never crash the app because of it.
            drop()
        }
    }
}
