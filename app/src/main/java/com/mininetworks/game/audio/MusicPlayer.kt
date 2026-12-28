package com.mininetworks.game.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import com.mininetworks.game.R
import com.mininetworks.game.data.GameIo
import kotlin.math.abs

/**
 * Pure volume and fade logic for the adaptive background music, kept free of Android types so it can be unit-tested
 * directly. Effective playback volumes stay well below the sound effects in [Sound] (0.45..0.80).
 */
object MusicMix {
    /** Gain for the calm bed during normal play (~8–12 dB below [Sound.PLUCK] at 0.45f above 500 Hz). */
    const val CALM_VOLUME = 0.23f

    /** Maximum gain for the tension layer at full device overload. */
    const val TENSION_VOLUME = 0.22f

    /** Multiplier applied to the calm bed during pause menu, game over and main menu. */
    const val QUIET_FACTOR = 0.45f

    /** Seconds for the tension layer to fade from 0 to 1 or back. */
    const val TENSION_FADE_SECONDS = 2.0f

    /** Seconds to duck or restore volume when entering or leaving a menu screen. */
    const val DUCK_FADE_SECONDS = 0.75f

    /** Gain pair for the calm and tension loops. */
    data class Levels(val calm: Float, val tension: Float)

    /** Target tension intensity from the highest client overload (0..1); always 0 while [quiet]. */
    fun targetTension(overload: Float, quiet: Boolean): Float =
        if (quiet) 0f else overload.coerceIn(0f, 1f)

    /** Moves [current] toward [target] by at most `dt / fadeSeconds`, clamped to 0..1. */
    fun stepFade(current: Float, target: Float, dt: Float, fadeSeconds: Float): Float {
        if (fadeSeconds <= 0f) return target.coerceIn(0f, 1f)
        val step = dt.coerceAtLeast(0f) / fadeSeconds
        val diff = target.coerceIn(0f, 1f) - current
        return when {
            diff > step -> current + step
            diff < -step -> current - step
            else -> target.coerceIn(0f, 1f)
        }.coerceIn(0f, 1f)
    }

    /** Computes calm and tension track gains from the toggle, faded [tension] (0..1) and menu [duck] (0..1). */
    fun levels(enabled: Boolean, tension: Float, duck: Float): Levels {
        if (!enabled) return Levels(0f, 0f)
        val quietScale = 1f - duck.coerceIn(0f, 1f) * (1f - QUIET_FACTOR)
        return Levels(
            calm = CALM_VOLUME * quietScale,
            tension = TENSION_VOLUME * tension.coerceIn(0f, 1f) * quietScale,
        )
    }
}

/**
 * Plays two synchronized, seamless ambient loops (`music_calm` and `music_tension`) via static [AudioTrack]s with
 * `setLoopPoints`. Loading and track creation happen on the [GameIo] thread inside [open] so the UI thread never
 * blocks on disk or audio setup. Smooth fades run on the game thread via [update] (no extra threads).
 *
 * If another app is already playing audio (`AudioManager.isMusicActive`), playback does not start. Playback also stops
 * if headphones are unplugged (`ACTION_AUDIO_BECOMING_NOISY`). Any [AudioTrack] failure is caught and logged so the
 * game continues silently.
 */
class MusicPlayer internal constructor(
    private val context: Context,
    private val isOtherAudioActive: () -> Boolean,
    private val trackFactory: (ByteArray) -> LoopTrack?,
) {
    constructor(context: Context) : this(
        context = context,
        isOtherAudioActive = { isSystemMusicActive(context) },
        trackFactory = ::createStaticTrack,
    )

    /** Minimal playback wrapper around [AudioTrack] so tests can substitute fakes. */
    internal interface LoopTrack {
        fun play()
        fun pause()
        fun setVolume(volume: Float)
        fun release()
    }

    private class Loaded(val calm: LoopTrack, val tension: LoopTrack)

    @Volatile var enabled = true

    private val lock = Any()
    /** True between [open] and [close]; tracks that finish loading after [close] are released at once. */
    private var wanted = false // guarded by lock
    /** Incremented on every [open] and [close] so an older background task never affects a newer session. */
    private var session = 0 // guarded by lock
    private var receiverRegistered = false // guarded by lock
    @Volatile private var loaded: Loaded? = null
    @Volatile private var suppressed = false
    @Volatile private var playing = false

    // Fade state (game thread only).
    private var duck = 1f
    private var tension = 0f
    private var lastCalmVol = -1f
    private var lastTensionVol = -1f

    /** True once both static tracks are loaded and ready; for tests. */
    internal val ready: Boolean get() = loaded != null

    /** True while the tracks are actively playing; for tests. */
    internal val isPlaying: Boolean get() = playing

    /** Current faded tension level in 0..1; for tests. */
    internal val tensionLevel: Float get() = tension

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                synchronized(lock) {
                    suppressed = true
                    loaded?.let(::pauseTracks) ?: run { playing = false }
                }
            }
        }
    }

    fun open() {
        val mySession = synchronized(lock) {
            if (wanted) return
            wanted = true
            suppressed = false
            ++session
        }
        registerNoisyReceiver()
        GameIo.execute {
            val otherActive = try {
                isOtherAudioActive()
            } catch (_: Exception) {
                false
            }
            if (otherActive) {
                synchronized(lock) {
                    if (wanted && session == mySession) suppressed = true
                }
                return@execute
            }
            if (!synchronized(lock) { wanted && session == mySession }) return@execute
            val tracks = loadTracks() ?: return@execute
            val releaseNow = synchronized(lock) {
                if (wanted && session == mySession && loaded == null) {
                    loaded = tracks
                    val levels = MusicMix.levels(enabled, tension, duck)
                    applyVolumes(tracks, levels, force = true)
                    if (wanted && session == mySession && loaded === tracks && enabled && !suppressed) startTracks(tracks)
                    false
                } else {
                    true
                }
            }
            if (releaseNow) releaseQuietly(tracks)
        }
    }

    fun close() {
        val old = synchronized(lock) {
            wanted = false
            session++
            playing = false
            lastCalmVol = -1f
            lastTensionVol = -1f
            loaded.also { loaded = null }
        }
        unregisterNoisyReceiver()
        old?.let(::releaseQuietly)
    }

    /**
     * Advances tension and menu-duck fades on the game thread tick.
     *
     * @param dt frame duration in seconds (clamped by the caller).
     * @param overload highest client overload in 0..1.
     * @param quiet true on pause menu, game over, main menu and other non-playing screens.
     */
    fun update(dt: Float, overload: Float, quiet: Boolean) {
        val targetDuck = if (quiet) 1f else 0f
        val targetTension = MusicMix.targetTension(overload, quiet)
        duck = MusicMix.stepFade(duck, targetDuck, dt, MusicMix.DUCK_FADE_SECONDS)
        tension = MusicMix.stepFade(tension, targetTension, dt, MusicMix.TENSION_FADE_SECONDS)

        synchronized(lock) {
            val tracks = loaded ?: return
            val levels = MusicMix.levels(enabled, tension, duck)
            if (!enabled || suppressed) {
                if (playing) pauseTracks(tracks)
                applyVolumes(tracks, MusicMix.Levels(0f, 0f), force = false)
                return
            }
            if (!playing) startTracks(tracks)
            applyVolumes(tracks, levels, force = false)
        }
    }

    private fun loadTracks(): Loaded? {
        var calm: LoopTrack? = null
        var tensionTrack: LoopTrack? = null
        return try {
            val calmPcm = loadWavPcm(context, R.raw.music_calm) ?: return null
            val tensionPcm = loadWavPcm(context, R.raw.music_tension) ?: return null
            calm = trackFactory(calmPcm) ?: return null
            tensionTrack = trackFactory(tensionPcm) ?: run {
                calm.release()
                return null
            }
            Loaded(calm, tensionTrack)
        } catch (e: Exception) {
            Log.w(TAG, "music disabled: failed to load tracks", e)
            try { calm?.release() } catch (_: Exception) {}
            try { tensionTrack?.release() } catch (_: Exception) {}
            null
        }
    }

    private fun startTracks(tracks: Loaded) {
        try {
            tracks.calm.play()
            tracks.tension.play()
            playing = true
        } catch (e: Exception) {
            Log.w(TAG, "music disabled: failed to start tracks", e)
            playing = false
        }
    }

    private fun pauseTracks(tracks: Loaded) {
        try {
            tracks.calm.pause()
            tracks.tension.pause()
        } catch (e: Exception) {
            Log.w(TAG, "failed to pause music", e)
        } finally {
            playing = false
        }
    }

    private fun applyVolumes(tracks: Loaded, levels: MusicMix.Levels, force: Boolean) {
        try {
            if (force || (levels.calm == 0f && lastCalmVol != 0f) || abs(levels.calm - lastCalmVol) > VOLUME_EPSILON) {
                tracks.calm.setVolume(levels.calm)
                lastCalmVol = levels.calm
            }
            if (loaded !== tracks) return
            if (force || (levels.tension == 0f && lastTensionVol != 0f) || abs(levels.tension - lastTensionVol) > VOLUME_EPSILON) {
                tracks.tension.setVolume(levels.tension)
                lastTensionVol = levels.tension
            }
        } catch (e: Exception) {
            Log.w(TAG, "failed to update music volume", e)
        }
    }

    private fun releaseQuietly(tracks: Loaded) {
        try { tracks.calm.release() } catch (_: Exception) {}
        try { tracks.tension.release() } catch (_: Exception) {}
    }

    private fun registerNoisyReceiver() {
        synchronized(lock) {
            if (receiverRegistered) return
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    context.registerReceiver(noisyReceiver, filter)
                }
                receiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "could not register noisy receiver", e)
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        synchronized(lock) {
            if (!receiverRegistered) return
            receiverRegistered = false
            try {
                context.unregisterReceiver(noisyReceiver)
            } catch (_: Exception) {
            }
        }
    }

    internal companion object {
        private const val TAG = "MusicPlayer"
        private const val SAMPLE_RATE = 22_050
        private const val VOLUME_EPSILON = 0.001f

        private fun isSystemMusicActive(context: Context): Boolean {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            return am.isMusicActive
        }

        /** Creates a looping static mono 16-bit [AudioTrack] for the given PCM bytes, or null on failure. */
        fun createStaticTrack(pcm: ByteArray): LoopTrack? {
            if (pcm.size < 2 || pcm.size % 2 != 0) return null
            var track: AudioTrack? = null
            return try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                // Before its data is written a static track is in STATE_NO_STATIC_DATA, only then STATE_INITIALIZED.
                val written = if (track.state == AudioTrack.STATE_UNINITIALIZED) 0 else track.write(pcm, 0, pcm.size)
                if (written <= 0 || track.state != AudioTrack.STATE_INITIALIZED) {
                    Log.w(TAG, "music disabled: static track not ready (written $written, state ${track.state})")
                    track.release()
                    return null
                }
                val loopEnd = written / 2
                if (loopEnd <= 0 || track.setLoopPoints(0, loopEnd, -1) != AudioTrack.SUCCESS) {
                    track.release()
                    return null
                }
                val ready = track
                object : LoopTrack {
                    override fun play() = ready.play()
                    override fun pause() = ready.pause()
                    override fun setVolume(volume: Float) {
                        ready.setVolume(volume)
                    }
                    override fun release() = ready.release()
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack creation failed", e)
                try { track?.release() } catch (_: Exception) {}
                null
            }
        }

        /** Extracts the raw PCM `data` chunk payload from a WAV file in `res/raw`. */
        private fun loadWavPcm(context: Context, resId: Int): ByteArray? {
            val bytes = context.resources.openRawResource(resId).use { it.readBytes() }
            if (bytes.size < 44) return null
            if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
            if (String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = (bytes[pos + 4].toInt() and 0xFF) or
                    ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 7].toInt() and 0xFF) shl 24)
                val dataStart = pos + 8
                if (size < 0 || dataStart + size > bytes.size) return null
                if (id == "data") return bytes.copyOfRange(dataStart, dataStart + size)
                pos = dataStart + size + (size and 1)
            }
            return null
        }
    }
}
