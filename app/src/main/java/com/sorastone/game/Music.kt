package com.sorastone.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread

/**
 * Plays one theme at a time as two layers in step: "music" (backing) and "song" (tune), each with
 * its own volume. Themes are synthesized on a worker thread the first time they are needed. It
 * stays silent if the player already has their own music playing.
 */
class Music(ctx: Context) {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val worker = HandlerThread("music").apply { start() }
    private val bg = Handler(worker.looper)

    // only touched on the caller's (UI) thread
    private var asked = ""
    private var askedMusic = -1f
    private var askedSong = -1f
    private var paused = false

    // only touched on the worker thread
    // the last few themes, so going back and forth does not render again
    private val cache = object : LinkedHashMap<String, MusicScore.Layers>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicScore.Layers>) = size > 3
    }
    private var tracks: List<AudioTrack> = emptyList()
    private var playing = ""
    private var level = -1f
    private var started = false
    private var stopped = false

    /** Which theme should be heard and how loud each layer is (0 = off). Cheap every frame. */
    fun want(name: String, music: Float, song: Float) {
        val m = music.coerceIn(0f, 1f)
        val v = song.coerceIn(0f, 1f)
        if (paused || (name == asked && m == askedMusic && v == askedSong)) return
        asked = name
        askedMusic = m
        askedSong = v
        bg.post { apply(name, m, v) }
    }

    fun pause() {
        paused = true
        bg.post { runCatching { tracks.forEach { it.pause() } } }
    }

    fun resume() {
        paused = false
        askedMusic = -1f
        bg.post {
            if (!stopped) runCatching { if (level > 0f) tracks.forEach { it.play() } }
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
        tracks.forEach { t ->
            runCatching { t.stop() }
            runCatching { t.release() }
        }
        tracks = emptyList()
        playing = ""
    }

    private fun build(data: ShortArray): AudioTrack {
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
        return next
    }

    private fun apply(name: String, music: Float, song: Float) {
        if (stopped) return
        // switching sound on in the settings is a clear wish to hear it
        val turnedOn = level == 0f
        level = maxOf(music, song)
        try {
            if (level <= 0.01f) {
                drop()
                return
            }
            if (name != playing) {
                // somebody's own music or video is playing: leave it alone
                if (!started && !turnedOn && audio?.isMusicActive == true) return
                val layers = cache[name] ?: MusicScore.render(name).also { cache[name] = it }
                drop()
                // a muted layer still runs, so the two never drift apart
                val next = listOf(build(layers.music), build(layers.song))
                tracks = next
                next[0].setVolume(music)
                next[1].setVolume(song)
                next.forEach { it.play() }
                started = true
                playing = name
            } else if (tracks.size == 2) {
                tracks[0].setVolume(music)
                tracks[1].setVolume(song)
            }
        } catch (e: Exception) {
            // Music is optional – never crash the app because of it.
            drop()
        }
    }
}
