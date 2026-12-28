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
     * Eight-bar progression with six distinct chords, voiced one octave higher so phone speakers reproduce the pads
     * cleanly, with sparse bell/pluck notes strictly in C5–C6 consonant under every [ServicePitch] pluck.
     */
    private val chords = listOf(
        // Am7
        Chord(110.00, doubleArrayOf(329.63, 440.00, 523.25, 783.99), doubleArrayOf(440.00, 523.25, 659.25, 783.99), doubleArrayOf(523.25, 659.25, 783.99, 880.00, 1046.50)),
        // Fadd9
        Chord(87.31, doubleArrayOf(349.23, 392.00, 523.25, 659.25), doubleArrayOf(392.00, 523.25, 659.25, 880.00), doubleArrayOf(523.25, 587.33, 783.99, 880.00, 1046.50)),
        // Cadd9
        Chord(65.41, doubleArrayOf(261.63, 392.00, 587.33, 659.25), doubleArrayOf(392.00, 523.25, 659.25, 783.99), doubleArrayOf(523.25, 587.33, 659.25, 783.99, 1046.50)),
        // Gsus2
        Chord(98.00, doubleArrayOf(293.66, 392.00, 440.00, 587.33), doubleArrayOf(440.00, 587.33, 659.25, 783.99), doubleArrayOf(587.33, 659.25, 783.99, 880.00)),
        // Dm9 (pentatonic-friendly voicing without harsh clashes)
        Chord(73.42, doubleArrayOf(293.66, 440.00, 523.25, 659.25), doubleArrayOf(440.00, 523.25, 659.25, 880.00), doubleArrayOf(523.25, 587.33, 659.25, 880.00)),
        // Em7 (pentatonic Em11 voicing)
        Chord(82.41, doubleArrayOf(329.63, 392.00, 587.33, 659.25), doubleArrayOf(493.88, 587.33, 659.25, 783.99), doubleArrayOf(587.33, 659.25, 783.99, 880.00)),
        // Fadd9
        Chord(87.31, doubleArrayOf(349.23, 440.00, 523.25, 659.25), doubleArrayOf(440.00, 523.25, 698.46, 783.99), doubleArrayOf(523.25, 659.25, 783.99, 880.00, 1046.50)),
        // G6sus (resolves gently back to Am7)
        Chord(98.00, doubleArrayOf(392.00, 440.00, 523.25, 587.33), doubleArrayOf(440.00, 493.88, 587.33, 783.99), doubleArrayOf(523.25, 587.33, 783.99, 880.00)),
    )

    /** Calm ambient loop: warm phone-audible pads with slow filter movement, sparse C5–C6 bells, subtle headphone bass. */
    fun musicCalm(): FloatArray {
        val n = MUSIC_SAMPLES
        val pad = DoubleArray(n)
        val bass = DoubleArray(n)
        val plucks = DoubleArray(n)
        val air = DoubleArray(n)

        // 1. Slow warm pads one octave higher with gentle three-voice chorus and periodic filter sweep.
        val padSpan = 6.0
        val padSamples = (padSpan * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            val barPhase = bar * 0.73
            for (v in chord.padHz.indices) {
                val hz = chord.padHz[v]
                val detuneA = if (v % 2 == 0) 0.9978 else 1.0022
                val detuneB = if (v % 2 == 0) 1.0014 else 0.9986
                val amp = 0.28 / chord.padHz.size
                val phaseOff = 0.17 * v
                for (i in 0 until padSamples) {
                    val t = i.toDouble() / RATE
                    val env = swellEnvelope(t, padSpan, 1.5, 2.5)
                    val swell = 0.88 + 0.12 * StrictMath.sin(2 * Math.PI * (t / padSpan) + barPhase + v * 0.9)
                    val center = warmPadTone(hz, t)
                    val left = warmPadTone(hz * detuneA, t + phaseOff)
                    val right = warmPadTone(hz * detuneB, t - phaseOff)
                    wrapAdd(pad, start + i, (center * 0.44 + left * 0.28 + right * 0.28) * amp * env * swell)
                }
            }
        }
        slowCircularLowPass(pad, minCutoffHz = 1_200.0, maxCutoffHz = 2_200.0, phaseOffset = -0.65)
        circularLowPass(pad, 2_350.0, passes = 1)
        circularHighPass(pad, 280.0, passes = 1)

        // 2. Subtle low bass as headphone support only.
        val bassSpan = 4.6
        val bassSamples = (bassSpan * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            val hz = chord.bassHz
            for (i in 0 until bassSamples) {
                val t = i.toDouble() / RATE
                val env = swellEnvelope(t, bassSpan, 0.8, 1.7)
                val tone = StrictMath.sin(2 * Math.PI * hz * t) * 0.72 +
                    StrictMath.sin(2 * Math.PI * hz * 2.0 * t) * 0.28
                wrapAdd(bass, start + i, tone * 0.032 * env)
            }
        }
        circularLowPass(bass, 260.0, passes = 2)

        // 3. Sparse bell/pluck notes strictly in C5–C6; each 7 s quarter has its own rhythm and density.
        val pluckSchedule = arrayOf(
            // Q1 (0–7 s): gentle opening (3 notes)
            0.75 to 0, 2.95 to 2, 5.35 to 3,
            // Q2 (7–14 s): warmer swell (5 notes)
            7.85 to 1, 9.20 to 3, 10.65 to 4, 12.10 to 2, 13.35 to 0,
            // Q3 (14–21 s): drifting release (4 notes)
            14.55 to 2, 16.45 to 0, 18.10 to 3, 20.15 to 1,
            // Q4 (21–28 s): sparse quiet moment before seamless wrap (2 notes)
            22.90 to 1, 25.85 to 0,
        )
        val pluckSpan = 2.5
        val pluckSamples = (pluckSpan * RATE).toInt()
        for ((startSec, pick) in pluckSchedule) {
            val bar = ((startSec / MUSIC_BAR_SECONDS).toInt()).coerceIn(0, MUSIC_BARS - 1)
            val pool = chords[bar].pluckHz
            val hz = pool[pick % pool.size]
            val start = (startSec * RATE).toInt()
            val vel = 0.145 * macroArc(start, n, depth = 0.14, phaseOffset = -0.65)
            for (i in 0 until pluckSamples) {
                val t = i.toDouble() / RATE
                val env = attack(t, 0.016) * StrictMath.exp(-t * 1.45)
                val tone = StrictMath.sin(2 * Math.PI * hz * t) +
                    0.28 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) * StrictMath.exp(-t * 2.2) +
                    0.08 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t) * StrictMath.exp(-t * 4.5)
                wrapAdd(plucks, start + i, tone * env * vel)
            }
        }
        circularLowPass(plucks, 2_550.0, passes = 2)

        // 4. Faint warm breath of air in the midrange (exact loop cycle modulation).
        val airRng = Random(202)
        for (i in 0 until n) {
            val phase = 2 * Math.PI * i / n
            val mod = 0.55 + 0.45 * StrictMath.sin(phase - 0.65)
            air[i] = (airRng.nextDouble() * 2.0 - 1.0) * 0.012 * mod
        }
        circularLowPass(air, 1_300.0, passes = 2)
        circularHighPass(air, 460.0, passes = 2)

        // 5. Slow dynamic arc (swell ~9–12 s, real quiet moment ~22–25 s) + circular ambient tail.
        val mix = DoubleArray(n) { i ->
            val arc = macroArc(i, n, depth = 0.14, phaseOffset = -0.65)
            (pad[i] + bass[i] + plucks[i] + air[i]) * arc
        }
        val wet = circularReverb(mix, floatArrayOf(0.137f, 0.233f, 0.379f, 0.563f, 0.829f), decay = 0.42, cutoffHz = 2_050.0)
        for (i in 0 until n) mix[i] = mix[i] * 0.74 + wet[i] * 0.38
        softLimit(mix, drive = 1.65)

        circularLowPass(mix, 2_450.0, passes = 2)
        removeDc(mix)
        return normalizePeak(mix, 0.33f)
    }

    /**
     * Tension overlay loop: same key, tempo and chords as [musicCalm], adding a phone-audible muted pulse and a
     * breathing upper pad layer with slow filter movement. Designed to fade in smoothly on top of [musicCalm].
     */
    fun musicTension(): FloatArray {
        val n = MUSIC_SAMPLES
        val upper = DoubleArray(n)
        val pulse = DoubleArray(n)
        val shaker = DoubleArray(n)

        // 1. Rich upper harmonic pad with slow breathing filter movement.
        val span = 5.4
        val spanSamples = (span * RATE).toInt()
        for ((bar, chord) in chords.withIndex()) {
            val start = (bar * MUSIC_BAR_SECONDS * RATE).toInt()
            for (v in chord.tensionHz.indices) {
                val hz = chord.tensionHz[v]
                val detuneA = 0.9968
                val detuneB = 1.0032
                val amp = 0.34 / chord.tensionHz.size
                for (i in 0 until spanSamples) {
                    val t = i.toDouble() / RATE
                    val env = swellEnvelope(t, span, 1.3, 1.9)
                    val lfo = 0.82 + 0.18 * StrictMath.sin(2 * Math.PI * (t / BEAT_SECONDS) * 0.5 + v * 0.7)
                    val a = darkerTone(hz * detuneA, t + 0.35)
                    val b = darkerTone(hz * detuneB, t + 0.35 + 0.19 * v)
                    wrapAdd(upper, start + i, (a + b) * 0.5 * amp * env * lfo)
                }
            }
        }
        slowCircularLowPass(upper, minCutoffHz = 1_200.0, maxCutoffHz = 2_250.0, phaseOffset = -0.65)
        circularHighPass(upper, 320.0, passes = 2)

        // 2. Gentle muted pulse one octave above the bass root so small phone speakers still carry the beat.
        val pulseSpan = 0.50
        val pulseSamples = (pulseSpan * RATE).toInt()
        val beatsTotal = MUSIC_BARS * 4
        for (beat in 0 until beatsTotal) {
            val bar = beat / 4
            val beatInBar = beat % 4
            val start = (beat * BEAT_SECONDS * RATE).toInt()
            val baseHz = chords[bar].bassHz * 2.0
            val strength = when (beatInBar) {
                0 -> 0.13
                2 -> 0.10
                else -> 0.075
            }
            var phase = 0.0
            for (i in 0 until pulseSamples) {
                val t = i.toDouble() / RATE
                val freq = baseHz * (1.0 + 0.14 * StrictMath.exp(-t * 22.0))
                phase += 2 * Math.PI * freq / RATE
                val env = attack(t, 0.020) * StrictMath.exp(-t * 5.6)
                val tone = 0.52 * StrictMath.sin(phase) + 0.36 * StrictMath.sin(phase * 2.0) + 0.14 * StrictMath.sin(phase * 3.0)
                wrapAdd(pulse, start + i, tone * env * strength)
            }
        }
        circularLowPass(pulse, 950.0, passes = 2)

        // 3. Soft brushed filtered-noise tick on off-beats for subtle urgency without harsh highs.
        val shakeRng = Random(303)
        val shakeSpan = 0.11
        val shakeSamples = (shakeSpan * RATE).toInt()
        for (beat in 0 until beatsTotal) {
            val start = ((beat + 0.5) * BEAT_SECONDS * RATE).toInt()
            val amp = if (beat % 2 == 0) 0.042 else 0.030
            for (i in 0 until shakeSamples) {
                val t = i.toDouble() / RATE
                val env = attack(t, 0.012) * StrictMath.exp(-t * 34.0)
                wrapAdd(shaker, start + i, (shakeRng.nextDouble() * 2.0 - 1.0) * env * amp)
            }
        }
        circularLowPass(shaker, 1_950.0, passes = 2)
        circularHighPass(shaker, 750.0, passes = 2)

        val mix = DoubleArray(n) { i ->
            val arc = macroArc(i, n, depth = 0.22, phaseOffset = -0.65)
            (upper[i] + pulse[i] + shaker[i]) * arc
        }
        val wet = circularReverb(mix, floatArrayOf(0.109f, 0.193f, 0.317f, 0.487f, 0.701f), decay = 0.36, cutoffHz = 2_050.0)
        for (i in 0 until n) mix[i] = mix[i] * 0.78 + wet[i] * 0.34
        softLimit(mix, drive = 1.65)

        circularLowPass(mix, 2_500.0, passes = 2)
        removeDc(mix)
        return normalizePeak(mix, 0.38f)
    }

    /** Warm pad timbre with gentle upper harmonics that survive a small phone speaker's roll-off. */
    private fun warmPadTone(hz: Double, t: Double): Double =
        StrictMath.sin(2 * Math.PI * hz * t) +
            0.48 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) +
            0.22 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t)

    /** Slightly richer dark string/brass-like timbre for the tension upper layer. */
    private fun darkerTone(hz: Double, t: Double): Double =
        StrictMath.sin(2 * Math.PI * hz * t) +
            0.40 * StrictMath.sin(2 * Math.PI * hz * 2.0 * t) +
            0.18 * StrictMath.sin(2 * Math.PI * hz * 3.0 * t) +
            0.06 * StrictMath.sin(2 * Math.PI * hz * 4.0 * t)

    /** Smooth periodic amplitude arc over the full loop (peaks early-middle, quiet valley before wrapping). */
    private fun macroArc(i: Int, n: Int, depth: Double, phaseOffset: Double): Double {
        val p = 2.0 * Math.PI * i / n + phaseOffset
        return 1.0 + depth * StrictMath.sin(p)
    }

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

    /** Periodic time-varying one-pole low-pass with tail warm-up so slow filter movement loops without a seam. */
    private fun slowCircularLowPass(buf: DoubleArray, minCutoffHz: Double, maxCutoffHz: Double, phaseOffset: Double) {
        val n = buf.size
        val warm = minOf(n, RATE * 2)
        val src = buf.copyOf()
        fun alphaAt(idx: Int): Double {
            val phase = 2.0 * Math.PI * (idx % n) / n + phaseOffset
            val cutoff = minCutoffHz + (maxCutoffHz - minCutoffHz) * (0.5 + 0.5 * StrictMath.sin(phase))
            return (1.0 - StrictMath.exp(-2.0 * Math.PI * cutoff / RATE)).coerceIn(0.0, 1.0)
        }
        var y = 0.0
        for (k in n - warm until n) y += alphaAt(k) * (src[k] - y)
        for (i in 0 until n) {
            y += alphaAt(i) * (src[i] - y)
            buf[i] = y
        }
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

    private fun softLimit(buf: DoubleArray, drive: Double) {
        var max = 0.0
        for (v in buf) {
            val a = kotlin.math.abs(v)
            if (a > max) max = a
        }
        if (max <= 0.0) return
        val inv = drive / max
        for (i in buf.indices) buf[i] = StrictMath.tanh(buf[i] * inv)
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
