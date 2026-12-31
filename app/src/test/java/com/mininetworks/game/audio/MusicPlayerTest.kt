package com.mininetworks.game.audio

import com.mininetworks.game.data.GameIo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Unit tests for the pure [MusicMix] volume logic and [MusicPlayer]'s lifecycle/robustness. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicPlayerTest {

    private class FakeTrack : MusicPlayer.LoopTrack {
        var playing = false
        var released = false
        var lastVolume = -1f
        var playCalls = 0
        var pauseCalls = 0
        var volumeCalls = 0

        override fun play() {
            playing = true
            playCalls++
        }

        override fun pause() {
            playing = false
            pauseCalls++
        }

        override fun setVolume(volume: Float) {
            lastVolume = volume
            volumeCalls++
        }

        override fun release() {
            playing = false
            released = true
        }
    }

    private val app get() = RuntimeEnvironment.getApplication()

    /** A static AudioTrack reports STATE_NO_STATIC_DATA until its data is written; that is no reason to drop it. */
    @Test
    fun theRealStaticTrackIsCreatedAndPlays() {
        val track = MusicPlayer.createStaticTrack(ByteArray(4_410))
        assertTrue("the static track was thrown away", track != null)
        track!!.play()
        track.setVolume(0.2f)
        track.release()
    }

    @Test
    fun pureVolumeLogicStartsQuietAndFadesTensionWithOverload() {
        // Music stays well below the sound effects (PLUCK is 0.45f, CABLE 0.7f, WARNING 0.8f, CHIME 0.6f).
        assertTrue(MusicMix.CALM_VOLUME < 0.3f)
        assertTrue(MusicMix.TENSION_VOLUME < 0.3f)

        val disabled = MusicMix.levels(enabled = false, tension = 1f, duck = 0f)
        assertEquals(0f, disabled.calm, 0f)
        assertEquals(0f, disabled.tension, 0f)

        val calmPlaying = MusicMix.levels(enabled = true, tension = 0f, duck = 0f)
        assertEquals(MusicMix.CALM_VOLUME, calmPlaying.calm, 1e-6f)
        assertEquals(0f, calmPlaying.tension, 1e-6f)

        val fullTension = MusicMix.levels(enabled = true, tension = 1f, duck = 0f)
        assertEquals(MusicMix.CALM_VOLUME, fullTension.calm, 1e-6f)
        assertEquals(MusicMix.TENSION_VOLUME, fullTension.tension, 1e-6f)

        val ducked = MusicMix.levels(enabled = true, tension = 0f, duck = 1f)
        assertEquals(MusicMix.CALM_VOLUME * MusicMix.QUIET_FACTOR, ducked.calm, 1e-6f)
        assertTrue(ducked.calm < calmPlaying.calm)
        assertEquals(0f, ducked.tension, 1e-6f)
    }

    @Test
    fun targetTensionAndFadeTimingMatchSpec() {
        assertEquals(0f, MusicMix.targetTension(overload = 0f, quiet = false), 0f)
        assertEquals(0.6f, MusicMix.targetTension(overload = 0.6f, quiet = false), 1e-6f)
        assertEquals(1f, MusicMix.targetTension(overload = 1.5f, quiet = false), 0f)
        assertEquals(0f, MusicMix.targetTension(overload = 1f, quiet = true), 0f)
        assertEquals(0f, MusicMix.targetTension(overload = -0.2f, quiet = false), 0f)

        // About 2 s to fade tension all the way in and all the way out.
        assertEquals(2f, MusicMix.TENSION_FADE_SECONDS, 0.25f)
        var t = 0f
        repeat(60) { t = MusicMix.stepFade(t, 1f, 1f / 60f, MusicMix.TENSION_FADE_SECONDS) }
        assertEquals(0.5f, t, 0.01f)
        repeat(60) { t = MusicMix.stepFade(t, 1f, 1f / 60f, MusicMix.TENSION_FADE_SECONDS) }
        assertEquals(1f, t, 1e-5f)
        repeat(120) { t = MusicMix.stepFade(t, 0f, 1f / 60f, MusicMix.TENSION_FADE_SECONDS) }
        assertEquals(0f, t, 1e-5f)
    }

    @Test
    fun playerStartsBothTracksTogetherAndFadesOnTick() {
        val created = mutableListOf<FakeTrack>()
        val player = MusicPlayer(
            context = app,
            isOtherAudioActive = { false },
            trackFactory = { FakeTrack().also(created::add) },
        )
        player.open()
        GameIo.awaitIdle()
        assertTrue(player.ready)
        assertEquals(2, created.size)
        val (calm, tension) = created
        assertTrue(calm.playing)
        assertTrue(tension.playing)

        // Initially quiet (e.g. main menu).
        player.update(dt = 0f, overload = 0f, quiet = true)
        assertEquals(MusicMix.CALM_VOLUME * MusicMix.QUIET_FACTOR, calm.lastVolume, 1e-4f)
        assertEquals(0f, tension.lastVolume, 1e-4f)

        // Transition into active play with max overload.
        repeat(60) { player.update(dt = 1f / 60f, overload = 1f, quiet = false) }
        assertEquals(MusicMix.CALM_VOLUME, calm.lastVolume, 1e-3f)
        assertEquals(0.5f, player.tensionLevel, 0.02f)
        assertEquals(MusicMix.TENSION_VOLUME * 0.5f, tension.lastVolume, 0.01f)

        repeat(60) { player.update(dt = 1f / 60f, overload = 1f, quiet = false) }
        assertEquals(1f, player.tensionLevel, 1e-4f)
        assertEquals(MusicMix.TENSION_VOLUME, tension.lastVolume, 1e-3f)

        // Pause menu quiets calm and fades tension out (121 frames absorbs float32 rounding over 120 steps).
        repeat(121) { player.update(dt = 1f / 60f, overload = 1f, quiet = true) }
        assertEquals(MusicMix.CALM_VOLUME * MusicMix.QUIET_FACTOR, calm.lastVolume, 1e-3f)
        assertEquals(0f, player.tensionLevel, 1e-4f)
        assertEquals(0f, tension.lastVolume, 1e-4f)

        player.close()
        assertFalse(player.ready)
        assertTrue(calm.released)
        assertTrue(tension.released)
    }

    @Test
    fun respectsOtherAppsAudio() {
        val otherPlaying = AtomicBoolean(true)
        val created = mutableListOf<FakeTrack>()
        val player = MusicPlayer(
            context = app,
            isOtherAudioActive = { otherPlaying.get() },
            trackFactory = { FakeTrack().also(created::add) },
        )
        player.open()
        GameIo.awaitIdle()
        assertTrue("tracks are loaded but not started", created.isEmpty() || created.none { it.playing })
        assertFalse("must not start while another app plays music", player.isPlaying)
        player.close()
    }

    @Test
    fun survivesAudioTrackCreationFailure() {
        val player = MusicPlayer(
            context = app,
            isOtherAudioActive = { false },
            trackFactory = { throw RuntimeException("AudioTrack unavailable") },
        )
        player.open()
        GameIo.awaitIdle()
        assertFalse(player.ready)
        // Updating and closing silently must never throw.
        player.update(dt = 1f / 60f, overload = 1f, quiet = false)
        player.enabled = false
        player.enabled = true
        player.close()
    }

    @Test
    fun togglingEnabledStopsAndResumesWithoutAffectingSound() {
        val created = mutableListOf<FakeTrack>()
        val player = MusicPlayer(
            context = app,
            isOtherAudioActive = { false },
            trackFactory = { FakeTrack().also(created::add) },
        )
        player.open()
        GameIo.awaitIdle()
        val (calm, tension) = created
        assertTrue(calm.playing && tension.playing)

        player.enabled = false
        player.update(dt = 1f / 60f, overload = 0.8f, quiet = false)
        assertFalse(calm.playing)
        assertFalse(tension.playing)
        assertEquals(0f, calm.lastVolume, 0f)
        assertEquals(0f, tension.lastVolume, 0f)

        player.enabled = true
        repeat(60) { player.update(dt = 1f / 60f, overload = 0f, quiet = false) }
        assertTrue(calm.playing && tension.playing)
        assertEquals(MusicMix.CALM_VOLUME, calm.lastVolume, 1e-4f)
        player.close()
    }

    @Test
    fun closeRacingWithOpenStartNeverPlaysReleasedTracks() {
        var playAfterRelease = 0
        var releaseCount = 0
        lateinit var player: MusicPlayer
        val created = mutableListOf<MusicPlayer.LoopTrack>()
        var closedOnce = false
        player = MusicPlayer(
            context = app,
            isOtherAudioActive = { false },
            trackFactory = {
                val track = object : MusicPlayer.LoopTrack {
                    var released = false
                    override fun play() {
                        if (released) playAfterRelease++
                    }
                    override fun pause() {}
                    override fun setVolume(volume: Float) {
                        // Simulate Activity.onPause() closing the player right after tracks become published.
                        if (!closedOnce) {
                            closedOnce = true
                            player.close()
                        }
                    }
                    override fun release() {
                        released = true
                        releaseCount++
                    }
                }
                created += track
                track
            },
        )
        player.open()
        GameIo.awaitIdle()
        assertFalse("closed player must not end up playing", player.isPlaying)
        assertFalse("closed player must not remain ready", player.ready)
        assertEquals("released track must never be played", 0, playAfterRelease)
        // Closing a second time must be a safe no-op and never double-release.
        val beforeSecondClose = releaseCount
        player.close()
        assertEquals("second close does not release again", beforeSecondClose, releaseCount)
    }

    @Test
    fun staleOpenFromQuickPauseResumeDoesNotSuppressNextSession() {
        val firstEntered = CountDownLatch(1)
        val allowFirstFinish = CountDownLatch(1)
        val callCount = AtomicInteger(0)
        val created = mutableListOf<FakeTrack>()
        val player = MusicPlayer(
            context = app,
            isOtherAudioActive = {
                val n = callCount.incrementAndGet()
                if (n == 1) {
                    firstEntered.countDown()
                    allowFirstFinish.await(5, TimeUnit.SECONDS)
                    true // Other app was active during session 1.
                } else {
                    false // Other app stopped by session 2.
                }
            },
            trackFactory = { FakeTrack().also(created::add) },
        )

        player.open()
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS))
        // Quick pause and resume before session 1's background check completes.
        player.close()
        player.open()
        allowFirstFinish.countDown()
        GameIo.awaitIdle()

        assertTrue("session 2 must load tracks", player.ready)
        assertTrue("session 2 must play when other audio stopped", player.isPlaying)
        player.close()
    }
}
