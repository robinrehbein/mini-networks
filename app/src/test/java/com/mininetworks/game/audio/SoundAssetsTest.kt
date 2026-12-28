package com.mininetworks.game.audio

import java.io.File
import kotlin.math.abs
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
            println(
                (
                    "$name: samples=${s.size} (${s.size.toDouble() / SoundSynth.RATE}s) bytes=$bytes " +
                        "peak=%.4f (%.2f dBFS) rms=%.4f (%.2f dBFS) dc=%.6f centroid=%.1f Hz " +
                        "loopJump=%.6f avgStep=%.6f p95=%.6f p99=%.6f max=%.6f quarters=%s"
                    ).format(
                        java.util.Locale.ROOT,
                        peak, peakDb, rms, rmsDb, mean, centroid,
                        loopJump, avgStep, p95Step, p99Step, maxStep,
                        qRms.joinToString(",") { String.format(java.util.Locale.ROOT, "%.4f", it) },
                    ),
            )
        }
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
