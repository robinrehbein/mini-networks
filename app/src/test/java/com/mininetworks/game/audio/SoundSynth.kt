package com.mininetworks.game.audio

import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * Builds the game's sound effects from scratch as 16-bit mono WAV files, so no recorded or licensed audio is needed.
 * Deterministic: [StrictMath] and a seeded noise source give the same bytes on every JVM, which lets
 * [SoundAssetsTest] compare the generated files with the committed ones in `res/raw`.
 */
object SoundSynth {
    const val RATE = 22_050

    /** File name (without extension) in `res/raw` to its samples in -1..1. */
    val assets: Map<String, FloatArray> by lazy {
        mapOf(
            "sfx_pluck" to pluck(),
            "sfx_cable" to cableClick(),
            "sfx_warning" to warning(),
            "sfx_week" to weekChime(),
            "sfx_gameover" to gameOver(),
            "music_calm" to musicCalm(),
            "music_tension" to musicTension(),
        )
    }

    /** Length of both background music loops: 8 bars × 3.5 s = 28.0 s (68.57 BPM), seamless on a circular buffer. */
    const val MUSIC_BARS = 8
    const val MUSIC_BAR_SECONDS = 3.5
    const val MUSIC_SECONDS = MUSIC_BARS * MUSIC_BAR_SECONDS
    const val MUSIC_SAMPLES = (MUSIC_SECONDS * RATE).toInt()
    private const val BEAT_SECONDS = MUSIC_BAR_SECONDS / 4.0

    /** One chord in the shared ambient progression (C major pentatonic / A minor). */
    private data class Chord(val bassHz: Double, val padHz: DoubleArray, val tensionHz: DoubleArray, val pluckHz: DoubleArray)

    /**
     * Eight-bar progression with six distinct chords, voiced to stay consonant under every C major pentatonic delivery
     * pluck ([ServicePitch]: C, D, E, G, A).
     */
    private val chords = listOf(
        // Am7
        Chord(110.00, doubleArrayOf(220.00, 261.63, 329.63, 392.00), doubleArrayOf(329.63, 392.00, 440.00, 523.25), doubleArrayOf(261.63, 329.63, 392.00, 440.00, 523.25)),
        // Fadd9
        Chord(87.31, doubleArrayOf(174.61, 196.00, 261.63, 329.63), doubleArrayOf(261.63, 349.23, 392.00, 440.00), doubleArrayOf(261.63, 293.66, 392.00, 440.00, 523.25)),
        // Cadd9
        Chord(65.41, doubleArrayOf(130.81, 196.00, 293.66, 329.63), doubleArrayOf(261.63, 329.63, 392.00, 587.33), doubleArrayOf(261.63, 293.66, 329.63, 392.00, 523.25)),
        // Gsus2
        Chord(98.00, doubleArrayOf(146.83, 196.00, 220.00, 293.66), doubleArrayOf(293.66, 392.00, 440.00, 587.33), doubleArrayOf(293.66, 329.63, 392.00, 440.00, 587.33)),
        // Dm9 (pentatonic-friendly voicing without harsh clashes)
        Chord(73.42, doubleArrayOf(146.83, 220.00, 261.63, 329.63), doubleArrayOf(293.66, 349.23, 440.00, 523.25), doubleArrayOf(261.63, 293.66, 329.63, 440.00, 587.33)),
        // Em7 (pentatonic Em11 voicing)
        Chord(82.41, doubleArrayOf(164.81, 196.00, 293.66, 329.63), doubleArrayOf(329.63, 392.00, 493.88, 587.33), doubleArrayOf(293.66, 329.63, 392.00, 440.00, 659.25)),
        // Fadd9
        Chord(87.31, doubleArrayOf(174.61, 261.63, 392.00, 440.00), doubleArrayOf(349.23, 392.00, 440.00, 523.25), doubleArrayOf(261.63, 329.63, 392.00, 440.00, 523.25)),
        // G6sus (resolves gently back to Am7)
        Chord(98.00, doubleArrayOf(196.00, 220.00, 261.63, 293.66), doubleArrayOf(293.66, 392.00, 440.00, 493.88), doubleArrayOf(261.63, 293.66, 392.00, 440.00, 587.33)),
    )

    /** Calm ambient loop: slow warm pads, soft low bass, sparse felt plucks and a faint breath of warm air. */
    fun musicCalm(): FloatArray {
        val n = MUSIC_SAMPLES
        val pad = DoubleArray(n)
        val bass = DoubleArray(n)
        val plucks = DoubleArray(n)
        val air = DoubleArray(n)

        // 1. Slow warm pads with generous overlap wrapped around the loop.
        val padSpan = 5.8
        val padSamples = (padSpan * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            val barPhase = bar * 0.73
            for (v in chord.padHz.indices) {
                val hz = chord.padHz[v]
                val detune = if (v % 2 == 0) 0.9985 else 1.0015
                val amp = 0.30 / chord.padHz.size
                for (i in 0 until padSamples) {
                    val t = i.toDouble() / RATE
                    val env = swellEnvelope(t, padSpan, 1.7, 2.3)
                    val swell = 0.88 + 0.12 * StrictMath.sin(2 * Math.PI * (t / padSpan) + barPhase + v * 0.9)
                    val a = warmTone(hz, t)
                    val b = warmTone(hz * detune, t + 0.13 * v)
                    wrapAdd(pad, start + i, (a + b) * 0.5 * amp * env * swell)
                }
            }
        }
        circularLowPass(pad, 920.0, passes = 2)
        circularLowPass(pad, 1_300.0, passes = 1)

        // 2. Soft low bass: fundamental + gentle octave/harmonic so small phone speakers still feel the warmth.
        val bassSpan = 4.8
        val bassSamples = (bassSpan * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            val hz = chord.bassHz
            for (i in 0 until bassSamples) {
                val t = i.toDouble() / RATE
                val env = swellEnvelope(t, bassSpan, 0.75, 1.75)
                val tone = StrictMath.sin(2 * Math.PI * hz * t) * 0.65 +
                    StrictMath.sin(2 * Math.PI * hz * 2.0 * t) * 0.35 +
                    StrictMath.sin(2 * Math.PI * hz * 3.0 * t) * 0.08
                wrapAdd(bass, start + i, tone * 0.18 * env)
            }
        }
        circularLowPass(bass, 310.0, passes = 2)

        // 3. Sparse felt-piano / harp-like plucks at irregular intervals (no catchy repeating melody).
        val pluckTimes = doubleArrayOf(
            0.65, 2.45, 4.90, 6.20, 8.15, 10.10, 12.10, 14.80,
            16.55, 18.70, 20.15, 22.10, 24.15, 26.25,
        )
        val rng = Random(101)
        val pluckSpan = 2.6
        val pluckSamples = (pluckSpan * RATE).toInt()
        for ((idx, startSec) in pluckTimes.withIndex()) {
            val bar = ((startSec / MUSIC_BAR_SECONDS).toInt()).coerceIn(0, MUSIC_BARS - 1)
            val pool = chords[bar].pluckHz
            val hz = pool[(idx * 3 + rng.nextInt(pool.size)) % pool.size]
            val start = (startSec * RATE).toInt()
            val vel = 0.085 + rng.nextDouble() * 0.045
            for (i in 0 until pluckSamples) {
                val t = i.toDouble() / RATE
                val env = attack(t, 0.022) * StrictMath.exp(-t * 1.65)
                val tone = StrictMath.sin(2 * Math.PI * hz * t) +
                    0.30 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) * StrictMath.exp(-t * 2.2) +
                    0.10 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t) * StrictMath.exp(-t * 4.5)
                wrapAdd(plucks, start + i, tone * env * vel)
            }
        }
        circularLowPass(plucks, 1_650.0, passes = 2)

        // 4. Faint warm air bed (low-passed seeded noise modulated slowly over exact loop cycles).
        val airRng = Random(202)
        for (i in 0 until n) {
            val phase = 2 * Math.PI * i / n
            val mod = 0.55 + 0.45 * StrictMath.sin(phase * 2.0)
            air[i] = (airRng.nextDouble() * 2.0 - 1.0) * 0.028 * mod
        }
        circularLowPass(air, 460.0, passes = 2)
        circularHighPass(air, 110.0, passes = 2)

        // 5. Lush circular ambient tail so every note wraps without a seam.
        val mix = DoubleArray(n) { pad[it] + bass[it] + plucks[it] + air[it] }
        val wet = circularReverb(mix, floatArrayOf(0.137f, 0.233f, 0.379f, 0.563f, 0.829f), decay = 0.42, cutoffHz = 1_200.0)
        for (i in 0 until n) mix[i] = mix[i] * 0.72 + wet[i] * 0.40

        circularLowPass(mix, 2_200.0, passes = 2)
        removeDc(mix)
        return normalizePeak(mix, 0.38f)
    }

    /**
     * Tension overlay loop: same key, tempo and chords as [musicCalm], adding a gentle muted pulse and a slightly
     * darker textured upper pad layer. Designed to fade in smoothly on top of [musicCalm].
     */
    fun musicTension(): FloatArray {
        val n = MUSIC_SAMPLES
        val upper = DoubleArray(n)
        val pulse = DoubleArray(n)
        val shaker = DoubleArray(n)

        // 1. Slightly darker upper harmonic pad with slow breathing motion.
        val span = 5.4
        val spanSamples = (span * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            for (v in chord.tensionHz.indices) {
                val hz = chord.tensionHz[v]
                val detuneA = 0.9968
                val detuneB = 1.0032
                val amp = 0.30 / chord.tensionHz.size
                for (i in 0 until spanSamples) {
                    val t = i.toDouble() / RATE
                    val env = swellEnvelope(t, span, 1.35, 2.0)
                    val lfo = 0.80 + 0.20 * StrictMath.sin(2 * Math.PI * (t / BEAT_SECONDS) * 0.5 + v * 0.7)
                    val a = darkerTone(hz * detuneA, t)
                    val b = darkerTone(hz * detuneB, t + 0.19 * v)
                    wrapAdd(upper, start + i, (a + b) * 0.5 * amp * env * lfo)
                }
            }
        }
        circularLowPass(upper, 1_320.0, passes = 2)
        circularHighPass(upper, 190.0, passes = 2)

        // 2. Gentle muted rhythmic pulse following each bar's bass root (every beat).
        val pulseSpan = 0.54
        val pulseSamples = (pulseSpan * RATE).toInt()
        val beatsTotal = MUSIC_BARS * 4
        for (beat in 0 until beatsTotal) {
            val bar = beat / 4
            val beatInBar = beat % 4
            val start = (beat * BEAT_SECONDS * RATE).toInt()
            val baseHz = chords[bar].bassHz * 1.0
            val strength = when (beatInBar) {
                0 -> 0.23
                2 -> 0.18
                else -> 0.13
            }
            var phase = 0.0
            for (i in 0 until pulseSamples) {
                val t = i.toDouble() / RATE
                val freq = baseHz * (1.0 + 0.16 * StrictMath.exp(-t * 20.0))
                phase += 2 * Math.PI * freq / RATE
                val env = attack(t, 0.022) * StrictMath.exp(-t * 5.8)
                val tone = StrictMath.sin(phase) + 0.28 * StrictMath.sin(phase * 2.0)
                wrapAdd(pulse, start + i, tone * env * strength)
            }
        }
        circularLowPass(pulse, 360.0, passes = 2)

        // 3. Soft brushed filtered-noise tick on off-beats for subtle urgency without harsh highs.
        val shakeRng = Random(303)
        val shakeSpan = 0.12
        val shakeSamples = (shakeSpan * RATE).toInt()
        for (beat in 0 until beatsTotal) {
            val start = ((beat + 0.5) * BEAT_SECONDS * RATE).toInt()
            val amp = if (beat % 2 == 0) 0.065 else 0.048
            for (i in 0 until shakeSamples) {
                val t = i.toDouble() / RATE
                val env = attack(t, 0.014) * StrictMath.exp(-t * 32.0)
                wrapAdd(shaker, start + i, (shakeRng.nextDouble() * 2.0 - 1.0) * env * amp)
            }
        }
        circularLowPass(shaker, 1_900.0, passes = 2)
        circularHighPass(shaker, 650.0, passes = 2)

        val mix = DoubleArray(n) { upper[it] + pulse[it] + shaker[it] }
        val wet = circularReverb(mix, floatArrayOf(0.109f, 0.193f, 0.317f, 0.487f, 0.701f), decay = 0.36, cutoffHz = 1_550.0)
        for (i in 0 until n) mix[i] = StrictMath.tanh((mix[i] * 0.76 + wet[i] * 0.34) * 1.45)

        circularLowPass(mix, 2_400.0, passes = 2)
        removeDc(mix)
        return normalizePeak(mix, 0.36f)
    }

    /** Soft organ/pad harmonic mix (no harsh odd-harmonic buzz). */
    private fun warmTone(hz: Double, t: Double): Double =
        StrictMath.sin(2 * Math.PI * hz * t) +
            0.22 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) +
            0.05 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t)

    /** Slightly richer dark string/brass-like timbre for the tension upper layer. */
    private fun darkerTone(hz: Double, t: Double): Double =
        StrictMath.sin(2 * Math.PI * hz * t) +
            0.34 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) +
            0.14 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t) +
            0.05 * StrictMath.sin(2 * Math.PI * hz * 4.0 * t)

    /** Smooth raised-cosine fade in and fade out over [duration] seconds. */
    private fun swellEnvelope(t: Double, duration: Double, attackSec: Double, releaseSec: Double): Double = when {
        t < 0.0 || t >= duration -> 0.0
        t < attackSec -> 0.5 - 0.5 * StrictMath.cos(Math.PI * t / attackSec)
        t > duration - releaseSec -> 0.5 - 0.5 * StrictMath.cos(Math.PI * (duration - t) / releaseSec)
        else -> 1.0
    }

    private fun wrapAdd(buf: DoubleArray, index: Int, value: Double) {
        buf[Math.floorMod(index, buf.size)] += value
    }

    /** Runs a one-pole low-pass filter around a circular buffer with tail warm-up so start and end match seamlessly. */
    private fun circularLowPass(buf: DoubleArray, cutoffHz: Double, passes: Int) {
        val alpha = (1.0 - StrictMath.exp(-2.0 * Math.PI * cutoffHz / RATE)).coerceIn(0.0, 1.0)
        val warm = minOf(buf.size, RATE * 2)
        val src = DoubleArray(buf.size)
        repeat(passes) {
            System.arraycopy(buf, 0, src, 0, buf.size)
            var y = 0.0
            for (k in buf.size - warm until buf.size) y += alpha * (src[k] - y)
            for (i in buf.indices) {
                y += alpha * (src[i] - y)
                buf[i] = y
            }
        }
    }

    /** Runs a one-pole high-pass filter around a circular buffer with tail warm-up so start and end match seamlessly. */
    private fun circularHighPass(buf: DoubleArray, cutoffHz: Double, passes: Int) {
        val alpha = (1.0 - StrictMath.exp(-2.0 * Math.PI * cutoffHz / RATE)).coerceIn(0.0, 1.0)
        val warm = minOf(buf.size, RATE * 2)
        val src = DoubleArray(buf.size)
        repeat(passes) {
            System.arraycopy(buf, 0, src, 0, buf.size)
            var low = 0.0
            for (k in buf.size - warm until buf.size) low += alpha * (src[k] - low)
            for (i in buf.indices) {
                low += alpha * (src[i] - low)
                buf[i] = src[i] - low
            }
        }
    }

    /** Multi-tap damped circular ambient echo/reverb with zero boundary discontinuity. */
    private fun circularReverb(src: DoubleArray, tapSeconds: FloatArray, decay: Double, cutoffHz: Double): DoubleArray {
        val n = src.size
        val wet = DoubleArray(n)
        for ((k, sec) in tapSeconds.withIndex()) {
            val delay = (sec * RATE).toInt()
            val gain = StrictMath.pow(decay, k.toDouble() + 1.0) * 0.55
            for (i in 0 until n) {
                wet[(i + delay) % n] += src[i] * gain
            }
        }
        circularLowPass(wet, cutoffHz, passes = 2)
        // Second gentle diffusion pass to smooth the tail.
        val tail = DoubleArray(n)
        val d2 = (0.419 * RATE).toInt()
        for (i in 0 until n) tail[(i + d2) % n] = wet[i] * 0.45
        for (i in 0 until n) wet[i] += tail[i]
        circularLowPass(wet, cutoffHz * 0.85, passes = 2)
        return wet
    }

    private fun removeDc(buf: DoubleArray) {
        var sum = 0.0
        for (v in buf) sum += v
        val mean = sum / buf.size
        for (i in buf.indices) buf[i] -= mean
    }

    private fun normalizePeak(src: DoubleArray, peak: Float): FloatArray {
        var max = 0.0
        for (v in src) {
            val a = kotlin.math.abs(v)
            if (a > max) max = a
        }
        val scale = if (max > 0.0) peak.toDouble() / max else 0.0
        return FloatArray(src.size) { (src[it] * scale).toFloat() }
    }

    /** Frequency the pluck is recorded at: C5. [SoundPlayer] pitches it per service from here. */
    const val PLUCK_HZ = 523.25

    /** A soft plucked string: a few harmonics that fade faster the higher they are, with a tiny breath of noise. */
    fun pluck(): FloatArray {
        val out = buffer(0.42)
        val noise = Random(1)
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for (k in 1..6) v += StrictMath.sin(2 * Math.PI * PLUCK_HZ * k * t) * StrictMath.pow(k.toDouble(), -1.6) * StrictMath.exp(-t * (5.0 + 5.0 * k))
            v += (noise.nextDouble() * 2 - 1) * 0.15 * StrictMath.exp(-t * 400)
            out[i] = (v * attack(t, 0.004)).toFloat()
        }
        return normalize(fadeOut(out, 0.05), 0.55f)
    }

    /** A short wooden click with a low knock under it, for a cable snapping into place. */
    fun cableClick(): FloatArray {
        val out = buffer(0.07)
        val noise = Random(2)
        var low = 0.0
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            low += ((noise.nextDouble() * 2 - 1) - low) * 0.35
            val tick = StrictMath.sin(2 * Math.PI * 1_650 * t) * StrictMath.exp(-t * 160)
            val knock = StrictMath.sin(2 * Math.PI * 190 * t) * StrictMath.exp(-t * 55) * 0.8
            out[i] = ((tick * 0.6 + knock + low * StrictMath.exp(-t * 320) * 0.7) * attack(t, 0.0015)).toFloat()
        }
        return normalize(fadeOut(out, 0.02), 0.6f)
    }

    /** Two falling soft tones (E5, B4) with a slow wobble: something needs attention, without alarm. */
    fun warning(): FloatArray {
        val out = buffer(0.62)
        val notes = listOf(0.0 to 659.25, 0.2 to 493.88)
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for ((start, hz) in notes) {
                val u = t - start
                if (u < 0) continue
                val env = attack(u, 0.012) * StrictMath.exp(-u * 5.5)
                val tone = StrictMath.sin(2 * Math.PI * hz * u) + 0.25 * StrictMath.sin(2 * Math.PI * hz * 3 * u) + 0.12 * StrictMath.sin(2 * Math.PI * hz * 2 * u)
                v += tone * env * (1 + 0.15 * StrictMath.sin(2 * Math.PI * 7 * u))
            }
            out[i] = v.toFloat()
        }
        return normalize(fadeOut(out, 0.08), 0.5f)
    }

    /** A rising bell arpeggio (C6, E6, G6) for a new week. */
    fun weekChime(): FloatArray {
        val out = buffer(1.35)
        val notes = listOf(0.0 to 1_046.5, 0.13 to 1_318.51, 0.26 to 1_567.98)
        val partials = listOf(Triple(1.0, 1.0, 3.2), Triple(2.76, 0.35, 7.0), Triple(5.4, 0.12, 12.0))
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for ((start, hz) in notes) {
                val u = t - start
                if (u < 0) continue
                for ((ratio, amp, decay) in partials) v += StrictMath.sin(2 * Math.PI * hz * ratio * u) * amp * StrictMath.exp(-u * decay)
            }
            out[i] = (v * attack(t, 0.002)).toFloat()
        }
        return normalize(fadeOut(out, 0.2), 0.45f)
    }

    /**
     * A slow falling minor line (G4, E♭4, C4) on a soft square-ish tone with a low hum under it, the last note held:
     * the network went down.
     */
    fun gameOver(): FloatArray {
        val out = buffer(1.6)
        val notes = listOf(0.0 to 392.0, 0.28 to 311.13, 0.56 to 261.63)
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for ((k, note) in notes.withIndex()) {
                val (start, hz) = note
                val u = t - start
                if (u < 0) continue
                val decay = if (k == notes.lastIndex) 2.2 else 6.0
                val env = attack(u, 0.015) * StrictMath.exp(-u * decay)
                val tone = StrictMath.sin(2 * Math.PI * hz * u) + 0.3 * StrictMath.sin(2 * Math.PI * hz * 3 * u) + 0.15 * StrictMath.sin(2 * Math.PI * hz * 5 * u)
                v += tone * env * (1 + 0.1 * StrictMath.sin(2 * Math.PI * 5 * u))
            }
            v += StrictMath.sin(2 * Math.PI * 65.41 * t) * 0.35 * attack(t, 0.05) * StrictMath.exp(-t * 1.8)
            out[i] = v.toFloat()
        }
        return normalize(fadeOut(out, 0.25), 0.55f)
    }

    /** Samples as a 16-bit PCM mono WAV file. */
    fun wav(samples: FloatArray): ByteArray {
        val data = samples.size * 2
        val out = ByteArrayOutputStream(44 + data)
        fun str(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun int(v: Int) = repeat(4) { out.write(v ushr (8 * it) and 0xFF) }
        fun short(v: Int) = repeat(2) { out.write(v ushr (8 * it) and 0xFF) }
        str("RIFF"); int(36 + data); str("WAVE")
        str("fmt "); int(16); short(1); short(1); int(RATE); int(RATE * 2); short(2); short(16)
        str("data"); int(data)
        for (s in samples) short(Math.round(s.coerceIn(-1f, 1f) * Short.MAX_VALUE))
        return out.toByteArray()
    }

    private fun buffer(seconds: Double) = FloatArray((seconds * RATE).toInt())

    private fun attack(t: Double, seconds: Double) = if (t >= seconds) 1.0 else t / seconds

    private fun fadeOut(s: FloatArray, seconds: Double): FloatArray {
        val n = (seconds * RATE).toInt().coerceAtMost(s.size)
        for (i in 0 until n) s[s.size - 1 - i] *= i.toFloat() / n
        return s
    }

    private fun normalize(s: FloatArray, peak: Float): FloatArray {
        val max = s.maxOf { kotlin.math.abs(it) }
        if (max > 0f) for (i in s.indices) s[i] = s[i] / max * peak
        return s
    }
}
