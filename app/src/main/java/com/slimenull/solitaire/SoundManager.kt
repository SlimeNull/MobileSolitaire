package com.slimenull.solitaire

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

enum class Sfx { PLACE, FLIP, DEAL, SHUFFLE, INVALID, HINT, RUN, WIN, UNDO, CLICK, PICKUP, CHIME }

/**
 * All effects are synthesized at first launch into small WAV files in the cache dir and then played
 * through a SoundPool, so there are no bundled audio assets.
 */
class SoundManager(context: Context) {
    var enabled = true
    private val pool = SoundPool.Builder()
        .setMaxStreams(10)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
    private val ids = java.util.concurrent.ConcurrentHashMap<Sfx, Int>()
    private val lastPlayed = HashMap<Sfx, Long>()

    init {
        val dir = File(context.cacheDir, "sfx-v4").apply { mkdirs() }
        Thread {
            for (s in Sfx.entries) {
                val f = File(dir, s.name.lowercase() + ".wav")
                if (!f.exists() || f.length() < 100) writeWav(f, synth(s))
                ids[s] = pool.load(f.path, 1)
            }
        }.start()
    }

    fun play(s: Sfx, volume: Float = 1f, rate: Float = 1f) {
        if (!enabled) return
        val id = ids[s] ?: return
        // Avoid stacking identical sounds within a few ms (e.g. a flurry of deal clicks).
        val now = System.nanoTime()
        val last = lastPlayed[s] ?: 0L
        if (now - last < 25_000_000L && s != Sfx.DEAL) return
        lastPlayed[s] = now
        pool.play(id, volume, volume, 1, 0, rate)
    }

    fun release() = pool.release()

    // ---- synthesis ---------------------------------------------------------------------------

    private val rate = 44100

    private fun buffer(seconds: Double) = DoubleArray((seconds * rate).toInt())

    private fun synth(s: Sfx): DoubleArray = when (s) {
        Sfx.PLACE -> thock(0.075, 170.0, 0.9)
        Sfx.PICKUP -> swish(0.07, 3500.0, 0.35, rising = true)
        Sfx.FLIP -> flick()
        Sfx.DEAL -> swish(0.09, 2600.0, 0.55, rising = false)
        Sfx.UNDO -> swish(0.12, 1800.0, 0.5, rising = true)
        Sfx.SHUFFLE -> riffle()
        Sfx.INVALID -> buzz()
        Sfx.CLICK -> click()
        Sfx.HINT -> bells(listOf(1318.5 to 0.0, 1760.0 to 0.09), 0.55, 0.35)
        Sfx.RUN -> bells(listOf(523.25 to 0.0, 659.25 to 0.07, 783.99 to 0.14, 1046.5 to 0.21, 1318.5 to 0.28), 1.1, 0.32)
        Sfx.WIN -> fanfare()
        Sfx.CHIME -> bells(listOf(1567.98 to 0.0, 2093.0 to 0.05), 0.45, 0.25)
    }

    /** Soft card-on-felt landing: low thump plus a short paper tick. */
    private fun thock(len: Double, freq: Double, gain: Double): DoubleArray {
        val b = buffer(len)
        val r = Random(1)
        var lp = 0.0
        for (i in b.indices) {
            val t = i.toDouble() / rate
            val n = r.nextDouble(-1.0, 1.0)
            lp += 0.35 * (n - lp)
            val body = sin(2 * PI * freq * t * (1 - t * 3)) * exp(-t * 55)
            val tick = lp * exp(-t * 140)
            b[i] = (body * 0.6 + tick * 0.9) * gain
        }
        return b
    }

    private fun swish(len: Double, cutoff: Double, gain: Double, rising: Boolean): DoubleArray {
        val b = buffer(len)
        val r = Random(2)
        var lp = 0.0; var hp = 0.0; var prev = 0.0
        for (i in b.indices) {
            val p = i.toDouble() / b.size
            val env = sin(PI * (if (rising) p.pow(0.7) else p.pow(0.45))).pow(1.5)
            val fc = cutoff * (if (rising) 0.5 + p else 1.4 - p * 0.8)
            val a = min(1.0, 2 * PI * fc / rate)
            val n = r.nextDouble(-1.0, 1.0)
            lp += a * (n - lp)
            hp = 0.95 * (hp + lp - prev); prev = lp
            b[i] = hp * env * gain * 2.2
        }
        return b
    }

    private fun flick(): DoubleArray {
        val b = buffer(0.09)
        val r = Random(3)
        var lp = 0.0; var prev = 0.0; var hp = 0.0
        for (i in b.indices) {
            val t = i.toDouble() / rate
            val n = r.nextDouble(-1.0, 1.0)
            lp += 0.5 * (n - lp)
            hp = 0.9 * (hp + lp - prev); prev = lp
            val env = min(1.0, t / 0.004) * exp(-t * 60)
            val snap = sin(2 * PI * 2400 * t) * exp(-t * 300) * 0.35
            b[i] = (hp * env + snap) * 0.8
        }
        return b
    }

    private fun riffle(): DoubleArray {
        val b = buffer(0.75)
        val r = Random(4)
        var t0 = 0.02
        while (t0 < 0.68) {
            val start = (t0 * rate).toInt()
            val gain = 0.35 + 0.3 * sin(PI * t0 / 0.7)
            var lp = 0.0
            for (k in 0 until (0.018 * rate).toInt()) {
                val i = start + k
                if (i >= b.size) break
                val t = k.toDouble() / rate
                lp += 0.6 * (r.nextDouble(-1.0, 1.0) - lp)
                b[i] += lp * exp(-t * 260) * gain
            }
            t0 += 0.011 + r.nextDouble() * 0.012
        }
        return b
    }

    private fun buzz(): DoubleArray {
        val b = buffer(0.22)
        for (i in b.indices) {
            val t = i.toDouble() / rate
            val f = if (t < 0.1) 196.0 else 155.0
            val local = if (t < 0.1) t else t - 0.11
            val env = if (t in 0.1..0.11) 0.0 else min(1.0, local / 0.006) * exp(-local * 22)
            val tone = sin(2 * PI * f * t) + 0.3 * sin(2 * PI * f * 2 * t) + 0.15 * sin(2 * PI * f * 3 * t)
            b[i] = tone * env * 0.38
        }
        return b
    }

    private fun click(): DoubleArray {
        val b = buffer(0.03)
        for (i in b.indices) {
            val t = i.toDouble() / rate
            b[i] = sin(2 * PI * 1900 * t) * exp(-t * 220) * 0.45
        }
        return b
    }

    private fun bells(notes: List<Pair<Double, Double>>, len: Double, gain: Double): DoubleArray {
        val b = buffer(len)
        for ((f, start) in notes) {
            val s0 = (start * rate).toInt()
            for (i in s0 until b.size) {
                val t = (i - s0).toDouble() / rate
                val env = min(1.0, t / 0.003) * exp(-t * 6.5)
                b[i] += (sin(2 * PI * f * t) + 0.35 * sin(2 * PI * f * 2.01 * t) * exp(-t * 9) + 0.12 * sin(2 * PI * f * 3.02 * t) * exp(-t * 14)) * env * gain
            }
        }
        return b
    }

    private fun fanfare(): DoubleArray {
        val seq = listOf(
            523.25 to 0.0, 659.25 to 0.0, 783.99 to 0.0,
            587.33 to 0.32, 698.46 to 0.32, 880.0 to 0.32,
            659.25 to 0.64, 783.99 to 0.64, 987.77 to 0.64,
            1046.5 to 0.96, 1318.5 to 0.96, 1567.98 to 0.96, 2093.0 to 1.06,
        )
        val b = bells(seq, 2.4, 0.16)
        // sparkle on top
        val r = Random(5)
        repeat(26) {
            val start = 0.96 + r.nextDouble() * 1.1
            val f = 2000.0 + r.nextDouble() * 2500
            val s0 = (start * rate).toInt()
            for (i in s0 until min(b.size, s0 + (0.25 * rate).toInt())) {
                val t = (i - s0).toDouble() / rate
                b[i] += sin(2 * PI * f * t) * exp(-t * 25) * 0.05
            }
        }
        return b
    }

    private fun writeWav(f: File, data: DoubleArray) {
        var peak = 0.0
        for (v in data) peak = max(peak, kotlin.math.abs(v))
        val norm = if (peak > 0.98) 0.98 / peak else 1.0
        val pcm = ByteBuffer.allocate(data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        // tiny fade-out to avoid clicks
        val fade = min(data.size, 200)
        for (i in data.indices) {
            var v = data[i] * norm
            if (i >= data.size - fade) v *= (data.size - i).toDouble() / fade
            pcm.putShort((v * 32767).toInt().coerceIn(-32768, 32767).toShort())
        }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data.size * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(data.size * 2)
        }
        FileOutputStream(f).use { it.write(header.array()); it.write(pcm.array()) }
    }
}
