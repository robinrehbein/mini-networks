package com.mininetworks.game.audio

import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The WAV files in `res/raw` are exactly what [SoundSynth] generates, and stay small.
 * Regenerate them after changing the synth with `REGENERATE_SOUNDS=1 ./gradlew :app:testDebugUnitTest --tests '*SoundAssetsTest*'`.
 */
class SoundAssetsTest {

    private val dir = File(System.getProperty("sounds.dir") ?: "src/main/res/raw")
    private val regenerate = System.getProperty("sounds.regenerate") == "1"

    @Test
    fun committedFilesMatchTheSynth() {
        if (regenerate) dir.mkdirs()
        for ((name, samples) in SoundSynth.assets) {
            val bytes = SoundSynth.wav(samples)
            val file = File(dir, "$name.wav")
            if (regenerate) file.writeBytes(bytes)
            assertTrue("$file is missing; run with REGENERATE_SOUNDS=1", file.exists())
            assertArrayEquals("$file differs from the synth; run with REGENERATE_SOUNDS=1", bytes, file.readBytes())
        }
    }

    @Test
    fun allSoundsTogetherStayUnderBudget() {
        if (regenerate) committedFilesMatchTheSynth()
        val files = dir.listFiles().orEmpty()
        assertEquals("only the synth's files live in res/raw", SoundSynth.assets.keys.map { "$it.wav" }.sorted(), files.map { it.name }.sorted())
        val sfxTotal = files.filter { !it.name.startsWith("music_") }.sumOf { it.length() }
        assertTrue("sfx assets take $sfxTotal bytes", sfxTotal in 1 until 300 * 1024)
        val musicFiles = files.filter { it.name.startsWith("music_") }
        assertEquals("two music loops", listOf("music_calm.wav", "music_tension.wav"), musicFiles.map { it.name }.sorted())
        val musicTotal = musicFiles.sumOf { it.length() }
        assertTrue("music assets take $musicTotal bytes", musicTotal in 1 until 3 * 1024 * 1024)
    }

    @Test
    fun soundsAreAudibleAndNeverClip() {
        for ((name, samples) in SoundSynth.assets) {
            val peak = samples.maxOf { abs(it) }
            if (name.startsWith("music_")) {
                // Below -6 dBFS (0.501) so calm + tension never clip and leave headroom for effects.
                assertTrue("$name peak $peak", peak in 0.1f..0.5f)
            } else {
                assertTrue("$name peak $peak", peak in 0.3f..0.8f)
                assertTrue("$name starts silent", abs(samples.first()) < 0.01f)
                assertTrue("$name ends silent", abs(samples.last()) < 0.01f)
            }
        }
    }

    @Test
    fun musicLoopsAreSeamlessBalancedAndSameLength() {
        val calm = SoundSynth.assets["music_calm"]
        val tension = SoundSynth.assets["music_tension"]
        assertNotNull("music_calm missing", calm)
        assertNotNull("music_tension missing", tension)
        calm!!; tension!!

        assertEquals("same sample count", calm.size, tension.size)
        val seconds = calm.size.toDouble() / SoundSynth.RATE
        assertTrue("duration $seconds s not in 24..32 s", seconds in 24.0..32.0)

        for ((name, samples) in listOf("music_calm" to calm, "music_tension" to tension)) {
            // Peak strictly below -6 dBFS.
            val peak = samples.maxOf { abs(it) }
            assertTrue("$name peak $peak must be < 0.501 (-6 dBFS)", peak < 0.501f)

            // No DC offset.
            val mean = samples.sumOf { it.toDouble() } / samples.size
            assertTrue("$name DC offset $mean", abs(mean) < 0.001)

            // No jump at the loop point larger than the usual sample-to-sample step, and continuous slope across the seam.
            val steps = DoubleArray(samples.size - 1) { abs((samples[it + 1] - samples[it]).toDouble()) }
            val avgStep = steps.average()
            steps.sort()
            val p99Step = steps[(steps.size * 0.99).toInt()]
            val loopStep = (samples.first() - samples.last()).toDouble()
            val prevStep = (samples.last() - samples[samples.size - 2]).toDouble()
            val nextStep = (samples[1] - samples.first()).toDouble()
            val loopJump = abs(loopStep)
            assertTrue("$name loop jump $loopJump > p99 step $p99Step (avg $avgStep)", loopJump <= p99Step)
            assertTrue(
                "$name slope break at seam: prev=$prevStep loop=$loopStep next=$nextStep (p99=$p99Step)",
                abs(loopStep - prevStep) <= p99Step && abs(nextStep - loopStep) <= p99Step,
            )

            // Energy present in every quarter of the loop.
            val quarter = samples.size / 4
            for (q in 0 until 4) {
                var sumSq = 0.0
                for (i in q * quarter until (q + 1) * quarter) {
                    val v = samples[i].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / quarter)
                assertTrue("$name quarter $q RMS $rms too quiet", rms > 0.02)
            }
        }
    }

    @Test
    fun musicIsAudibleOnPhoneSpeakersAndNotHarsh() {
        val calm = SoundSynth.assets.getValue("music_calm")
        val tension = SoundSynth.assets.getValue("music_tension")
        val pluck = SoundSynth.assets.getValue("sfx_pluck")

        val calmAbove500 = rmsDb(highPass(calm, 500.0, passes = 2, circular = true))
        val tensionAbove500 = rmsDb(highPass(tension, 500.0, passes = 2, circular = true))
        assertTrue("music_calm >500 Hz RMS $calmAbove500 dB not in -27..-24", calmAbove500 in -27.0..-24.0)
        assertTrue("music_tension >500 Hz RMS $tensionAbove500 dB not in -28..-24", tensionAbove500 in -28.0..-24.0)

        for ((name, samples) in listOf("music_calm" to calm, "music_tension" to tension)) {
            val above1k = rmsDb(highPass(samples, 1_000.0, passes = 2, circular = true))
            assertTrue("$name >1 kHz RMS $above1k dB must be >= -36", above1k >= -36.0)

            val bandMid = rmsDb(lowPass(highPass(samples, 500.0, passes = 2, circular = true), 2_000.0, passes = 2, circular = true))
            val above4k = rmsDb(highPass(samples, 4_000.0, passes = 2, circular = true))
            assertTrue(
                "$name >4 kHz ($above4k dB) must be >= 20 dB below 500-2000 Hz ($bandMid dB)",
                above4k <= bandMid - 20.0,
            )
        }

        // Playback levels raised above the previous 0.22 / 0.20 while staying 8-12 dB below a pluck above 500 Hz.
        assertTrue("CALM_VOLUME ${MusicMix.CALM_VOLUME} should be raised above 0.22", MusicMix.CALM_VOLUME > 0.22f)
        assertTrue("TENSION_VOLUME ${MusicMix.TENSION_VOLUME} should be raised above 0.20", MusicMix.TENSION_VOLUME > 0.20f)
        val pluckAbove500Play = rmsDb(highPass(pluck, 500.0, passes = 2, circular = false)) + 20.0 * log10(Sound.PLUCK.volume.toDouble())
        val calmAbove500Play = calmAbove500 + 20.0 * log10(MusicMix.CALM_VOLUME.toDouble())
        val gapBelowPluck = pluckAbove500Play - calmAbove500Play
        assertTrue(
            "calm playback >500 Hz ($calmAbove500Play dBFS) must be 8..12 dB below pluck ($pluckAbove500Play dBFS); got $gapBelowPluck dB",
            gapBelowPluck in 8.0..12.0,
        )

        // Worst-case peak of both music loops together with game effects must stay below clipping.
        val calmPlayPeak = calm.maxOf { abs(it) } * MusicMix.CALM_VOLUME
        val tensionPlayPeak = tension.maxOf { abs(it) } * MusicMix.TENSION_VOLUME
        val sfxPeaks = mapOf(
            Sound.PLUCK to SoundSynth.assets.getValue("sfx_pluck").maxOf { abs(it) } * Sound.PLUCK.volume,
            Sound.CABLE to SoundSynth.assets.getValue("sfx_cable").maxOf { abs(it) } * Sound.CABLE.volume,
            Sound.WARNING to SoundSynth.assets.getValue("sfx_warning").maxOf { abs(it) } * Sound.WARNING.volume,
            Sound.CHIME to SoundSynth.assets.getValue("sfx_week").maxOf { abs(it) } * Sound.CHIME.volume,
        )
        val worstSingleSfx = sfxPeaks.values.maxOrNull() ?: 0f
        assertTrue("music + loudest SFX peak ${calmPlayPeak + tensionPlayPeak + worstSingleSfx}", calmPlayPeak + tensionPlayPeak + worstSingleSfx < 1.0f)
        val warningPlusPluck = sfxPeaks.getValue(Sound.WARNING) + sfxPeaks.getValue(Sound.PLUCK)
        assertTrue("music + warning + pluck peak ${calmPlayPeak + tensionPlayPeak + warningPlusPluck}", calmPlayPeak + tensionPlayPeak + warningPlusPluck < 1.0f)
    }

    @Test
    fun musicHasDynamicArcAndNonRepeatingSevenSecondBars() {
        val calm = SoundSynth.assets.getValue("music_calm")
        val tension = SoundSynth.assets.getValue("music_tension")
        val windowSamples = SoundSynth.RATE * 2
        val barSamples = SoundSynth.RATE * 7

        for ((name, samples) in listOf("music_calm" to calm, "music_tension" to tension)) {
            val windows = (0 until samples.size / windowSamples).map { w ->
                rmsDb(samples, w * windowSamples, (w + 1) * windowSamples)
            }
            val minDb = windows.minOrNull()!!
            val maxDb = windows.maxOrNull()!!
            val avgDb = windows.average()
            val arcDb = maxDb - minDb
            assertTrue("$name 2 s window arc $arcDb dB not in 4.0..6.5 (windows=$windows)", arcDb in 4.0..6.5)
            assertTrue("$name quiet moment $minDb dB not at least 2.0 dB below mean $avgDb dB", minDb <= avgDb - 2.0)
            for (i in windows.indices) {
                val next = windows[(i + 1) % windows.size]
                assertTrue("$name abrupt step between window $i ($next vs ${windows[i]} dB)", abs(next - windows[i]) <= 2.5)
            }
        }

        // No 7 s quarter of the calm loop repeats another (waveform and >500 Hz note envelope).
        val calmHigh = highPass(calm, 500.0, passes = 2, circular = true)
        val step = SoundSynth.RATE / 4
        val quarterEnvs = (0 until 4).map { q ->
            val start = q * barSamples
            DoubleArray(barSamples / step) { k -> rmsDb(calmHigh, start + k * step, start + (k + 1) * step) }
        }
        for (a in 0 until 4) {
            for (b in a + 1 until 4) {
                val waveCorr = abs(cosineSimilarity(calm, a * barSamples, b * barSamples, barSamples))
                assertTrue("calm 7 s bars $a and $b too similar (wave corr=$waveCorr)", waveCorr < 0.5)
                val envCorr = pearson(quarterEnvs[a], quarterEnvs[b])
                assertTrue("calm 7 s bars $a and $b repeat envelope (env corr=$envCorr)", envCorr < 0.85)
            }
        }
    }

    @Test
    fun musicSynthIsDeterministic() {
        val calm = SoundSynth.assets.getValue("music_calm")
        val tension = SoundSynth.assets.getValue("music_tension")
        assertArrayEquals(calm, SoundSynth.musicCalm(), 0f)
        assertArrayEquals(tension, SoundSynth.musicTension(), 0f)
    }

    @Test
    fun printMusicStats() {
        val calm = SoundSynth.assets["music_calm"] ?: return
        val tension = SoundSynth.assets["music_tension"] ?: return
        for ((name, s) in listOf("music_calm" to calm, "music_tension" to tension)) {
            val peak = s.maxOf { abs(it) }
            val peakDb = 20.0 * kotlin.math.log10(peak.toDouble())
            val mean = s.sumOf { it.toDouble() } / s.size
            val rms = sqrt(s.sumOf { it.toDouble() * it } / s.size)
            val rmsDb = 20.0 * kotlin.math.log10(rms)
            val steps = DoubleArray(s.size - 1) { abs((s[it + 1] - s[it]).toDouble()) }
            val avgStep = steps.average()
            steps.sort()
            val p95Step = steps[(steps.size * 0.95).toInt()]
            val p99Step = steps[(steps.size * 0.99).toInt()]
            val maxStep = steps.last()
            val loopJump = abs((s.first() - s.last()).toDouble())
            val quarter = s.size / 4
            val qRms = (0 until 4).map { q ->
                var sumSq = 0.0
                for (i in q * quarter until (q + 1) * quarter) sumSq += s[i].toDouble() * s[i]
                sqrt(sumSq / quarter)
            }
            val centroid = spectralCentroidHz(s, SoundSynth.RATE)
            val bytes = SoundSynth.wav(s).size
            val above500 = rmsDb(highPass(s, 500.0, passes = 2, circular = true))
            val above1k = rmsDb(highPass(s, 1_000.0, passes = 2, circular = true))
            val bandMid = rmsDb(lowPass(highPass(s, 500.0, passes = 2, circular = true), 2_000.0, passes = 2, circular = true))
            val above4k = rmsDb(highPass(s, 4_000.0, passes = 2, circular = true))
            val winSize = SoundSynth.RATE * 2
            val wins = (0 until s.size / winSize).map { w -> rmsDb(s, w * winSize, (w + 1) * winSize) }
            val arc = (wins.maxOrNull() ?: 0.0) - (wins.minOrNull() ?: 0.0)
            println(
                (
                    "$name: samples=${s.size} (${s.size.toDouble() / SoundSynth.RATE}s) bytes=$bytes " +
                        "peak=%.4f (%.2f dBFS) rms=%.4f (%.2f dBFS) >500=%.2f dB >1k=%.2f dB " +
                        "500-2k=%.2f dB >4k=%.2f dB (diff=%.2f dB) arc=%.2f dB dc=%.6f centroid=%.1f Hz " +
                        "loopJump=%.6f avgStep=%.6f p95=%.6f p99=%.6f max=%.6f quarters=%s 2s=%s"
                    ).format(
                        java.util.Locale.ROOT,
                        peak, peakDb, rms, rmsDb, above500, above1k,
                        bandMid, above4k, above4k - bandMid, arc, mean, centroid,
                        loopJump, avgStep, p95Step, p99Step, maxStep,
                        qRms.joinToString(",") { String.format(java.util.Locale.ROOT, "%.4f", it) },
                        wins.joinToString(",") { String.format(java.util.Locale.ROOT, "%.1f", it) },
                    ),
            )
        }
    }

    /** Two-pass (by default) one-pole high-pass matching [SoundSynth]'s filter and the speaker-rolloff measurement. */
    private fun highPass(samples: FloatArray, cutoffHz: Double, passes: Int, circular: Boolean): DoubleArray {
        val alpha = (1.0 - exp(-2.0 * Math.PI * cutoffHz / SoundSynth.RATE)).coerceIn(0.0, 1.0)
        val out = DoubleArray(samples.size) { samples[it].toDouble() }
        val src = DoubleArray(samples.size)
        val warm = if (circular) minOf(out.size, SoundSynth.RATE * 2) else 0
        repeat(passes) {
            System.arraycopy(out, 0, src, 0, out.size)
            var low = 0.0
            for (k in out.size - warm until out.size) low += alpha * (src[k] - low)
            for (i in out.indices) {
                low += alpha * (src[i] - low)
                out[i] = src[i] - low
            }
        }
        return out
    }

    /** Two-pass (by default) one-pole low-pass matching [SoundSynth]'s filter. */
    private fun lowPass(samples: DoubleArray, cutoffHz: Double, passes: Int, circular: Boolean): DoubleArray {
        val alpha = (1.0 - exp(-2.0 * Math.PI * cutoffHz / SoundSynth.RATE)).coerceIn(0.0, 1.0)
        val out = samples.copyOf()
        val src = DoubleArray(samples.size)
        val warm = if (circular) minOf(out.size, SoundSynth.RATE * 2) else 0
        repeat(passes) {
            System.arraycopy(out, 0, src, 0, out.size)
            var y = 0.0
            for (k in out.size - warm until out.size) y += alpha * (src[k] - y)
            for (i in out.indices) {
                y += alpha * (src[i] - y)
                out[i] = y
            }
        }
        return out
    }

    private fun rmsDb(samples: DoubleArray): Double {
        var sumSq = 0.0
        for (v in samples) sumSq += v * v
        return 20.0 * log10(sqrt(sumSq / samples.size).coerceAtLeast(1e-12))
    }

    private fun rmsDb(samples: FloatArray, from: Int, to: Int): Double {
        var sumSq = 0.0
        for (i in from until to) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return 20.0 * log10(sqrt(sumSq / (to - from)).coerceAtLeast(1e-12))
    }

    private fun rmsDb(samples: DoubleArray, from: Int, to: Int): Double {
        var sumSq = 0.0
        for (i in from until to) {
            val v = samples[i]
            sumSq += v * v
        }
        return 20.0 * log10(sqrt(sumSq / (to - from)).coerceAtLeast(1e-12))
    }

    private fun cosineSimilarity(samples: FloatArray, startA: Int, startB: Int, len: Int): Double {
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until len) {
            val a = samples[startA + i].toDouble()
            val b = samples[startB + i].toDouble()
            dot += a * b
            normA += a * a
            normB += b * b
        }
        val denom = sqrt(normA * normB)
        return if (denom > 0.0) dot / denom else 0.0
    }

    private fun pearson(a: DoubleArray, b: DoubleArray): Double {
        val meanA = a.average()
        val meanB = b.average()
        var num = 0.0
        var denA = 0.0
        var denB = 0.0
        for (i in a.indices) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            num += da * db
            denA += da * da
            denB += db * db
        }
        val denom = sqrt(denA * denB)
        return if (denom > 0.0) num / denom else 0.0
    }

    /** Hann-windowed magnitude-weighted average frequency across the whole loop, in Hz. */
    private fun spectralCentroidHz(samples: FloatArray, rate: Int): Double {
        val n = 4096
        val hop = 2048
        val window = DoubleArray(n) { 0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / n) }
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        var num = 0.0
        var den = 0.0
        var start = 0
        while (start + n <= samples.size) {
            for (i in 0 until n) {
                re[i] = samples[start + i] * window[i]
                im[i] = 0.0
            }
            fft(re, im)
            for (k in 1 until n / 2) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                val hz = k.toDouble() * rate / n
                num += hz * mag
                den += mag
            }
            start += hop
        }
        return if (den > 0.0) num / den else 0.0
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * Math.PI / len
            val wRe = kotlin.math.cos(ang)
            val wIm = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cRe = 1.0
                var cIm = 0.0
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * cRe - im[i + k + len / 2] * cIm
                    val vIm = re[i + k + len / 2] * cIm + im[i + k + len / 2] * cRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nextRe = cRe * wRe - cIm * wIm
                    cIm = cRe * wIm + cIm * wRe
                    cRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
