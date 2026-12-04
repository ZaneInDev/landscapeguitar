package com.example.landscapeguitar

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.pow

object RustAudioEngine {
    private val running = AtomicBoolean(false)
    private var audioThread: Thread? = null
    private var track: AudioTrack? = null

    val openStringFreqs = floatArrayOf(
        329.63f, // High E4 (top in landscape)
        246.94f, // B3
        196.00f, // G3
        146.83f, // D3
        110.00f, // A2
        82.41f   // Low E2 (bottom in landscape)
    )

    init {
        System.loadLibrary("guitar_engine")
    }

    fun frequencyAtPosition(stringIdx: Int, normalizedX: Float, numFrets: Int = 15): Float {
        val clampedString = stringIdx.coerceIn(0, openStringFreqs.lastIndex)
        val clampedX = normalizedX.coerceIn(0f, 1f)
        val continuousFret = clampedX * numFrets
        val baseFreq = openStringFreqs[clampedString]
        return baseFreq * 2.0f.pow(continuousFret / 12.0f)
    }

    fun start(sampleRate: Int = 44100) {
        if (running.getAndSet(true)) return
        nativeInit(sampleRate)

        val bufferFrames = 512
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        val bufferBytes = maxOf(minBytes, bufferFrames * 4 * 2)

        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track = audioTrack
        audioTrack.play()

        audioThread = thread(isDaemon = true, name = "RustGuitarAudio") {
            val pcm = FloatArray(bufferFrames)
            while (running.get()) {
                nativeRender(pcm)
                audioTrack.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            }
        }
    }

    fun stop() {
        running.set(false)
        audioThread?.join(500)
        audioThread = null
        track?.let {
            try {
                it.stop()
                it.release()
            } catch (_: IllegalStateException) {
            }
        }
        track = null
    }

    external fun nativeInit(sampleRate: Int)
    external fun nativePluck(stringIdx: Int, freq: Float, velocity: Float)
    external fun nativeSlideTo(stringIdx: Int, freq: Float, glideSpeed: Float)
    external fun nativeReleaseString(stringIdx: Int)
    external fun nativeRender(buffer: FloatArray)
}
