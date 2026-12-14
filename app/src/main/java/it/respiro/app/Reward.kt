package it.respiro.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.min

/** Premio sonoro del biofeedback. */
interface Reward {
    fun onTarget(streak: Int)
    fun reduction()
    fun levelUp()
    fun release()
}

/** Archi sintetizzati (predefinito). */
class StringsReward(private val sound: SoundEngine) : Reward {
    override fun onTarget(streak: Int) = sound.breathNote(streak)
    override fun reduction() = sound.reduction()
    override fun levelUp() = sound.levelUp()
    override fun release() {}
}

/**
 * Un brano scelto dall'utente. Non parte e si ferma di colpo: il volume sale lentamente
 * quando arriva un premio, resta per qualche secondo e poi sfuma. Il brano riprende ogni
 * volta da dove si era fermato, così chi respira bene "fa andare avanti" la musica.
 */
class FileReward(ctx: Context, uri: Uri) : Reward {
    private val player: MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setDataSource(ctx.applicationContext, uri)
            isLooping = true
            prepare()
            setVolume(0f, 0f)
        }
    }.getOrNull()

    val ok get() = player != null

    private val handler = Handler(Looper.getMainLooper())
    private var level = 0.0       // volume attuale 0..1
    private var target = 0.0      // volume da raggiungere
    private var holdUntil = 0L    // fino a quando mantenere il volume (ms, orologio di sistema)
    private var lastTick = 0L
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastTick) / 1000.0
            lastTick = now
            val goal = if (now < holdUntil) target else 0.0
            // sale in ~2 s, scende in ~4 s
            level = if (goal > level) min(goal, level + dt / 2.0) else max(goal, level - dt / 4.0)
            val v = (level * level).toFloat() // curva più naturale per l'orecchio
            player?.setVolume(v, v)
            if (level <= 0.0 && now >= holdUntil) {
                player?.pause()
                ticking = false
            } else {
                handler.postDelayed(this, 50)
            }
        }
    }

    private fun swell(seconds: Double, intensity: Double) {
        val p = player ?: return
        val now = SystemClock.elapsedRealtime()
        target = if (now < holdUntil) max(target, intensity) else intensity
        holdUntil = max(holdUntil, now + (seconds * 1000).toLong())
        if (!p.isPlaying) p.start()
        if (!ticking) {
            ticking = true
            lastTick = now
            handler.post(tick)
        }
    }

    override fun onTarget(streak: Int) = swell(5.0, 0.6)
    override fun reduction() = swell(9.0, 0.85)
    override fun levelUp() = swell(12.0, 1.0)

    override fun release() {
        handler.removeCallbacksAndMessages(null)
        runCatching { player?.stop() }
        player?.release()
    }
}
