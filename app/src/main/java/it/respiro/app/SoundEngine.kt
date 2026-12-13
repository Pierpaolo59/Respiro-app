package it.respiro.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Sintesi audio in tempo reale, senza file audio:
 * - tono guida: un suono morbido che sale di altezza durante l'inspirazione, resta fermo e si
 *   abbassa di volume nelle pause, scende durante l'espirazione;
 * - suoni di premio: rintocchi tipo campana/kalimba su scala pentatonica (sempre consonanti).
 */
class SoundEngine {
    private val rate = 22050

    @Volatile var guideEnabled = true
    @Volatile private var guideLevel = 0.0
    @Volatile private var guideMoving = false
    @Volatile private var guideOn = false
    @Volatile var volume = 0.8

    private class Note(val f: Double, var delay: Int, val gain: Double, var n: Int = 0)

    private val incoming = ConcurrentLinkedQueue<Note>()
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "respiro-audio").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    /** level 0..1 (0 = fine espirazione, 1 = fine inspirazione); moving = false durante le pause. */
    fun setGuide(on: Boolean, level: Double, moving: Boolean) {
        guideOn = on
        guideLevel = level
        guideMoving = moving
    }

    private fun play(vararg notes: Pair<Double, Double>, gain: Double) {
        for ((f, d) in notes) incoming.add(Note(f, (d * rate).toInt(), gain))
    }

    // scala pentatonica di Do maggiore, ottava 5
    private val penta = doubleArrayOf(523.25, 587.33, 659.25, 783.99, 880.0, 1046.5)

    /** Respiro a ritmo: una nota leggera, che sale con la serie di respiri riusciti. */
    fun breathNote(streak: Int) {
        val i = ((streak - 1).coerceAtLeast(0)) % 5
        play(penta[i] to 0.0, gain = 0.18)
    }

    /** La frequenza misurata è scesa: accordo dolce di tre note. */
    fun reduction() {
        play(523.25 to 0.0, 659.25 to 0.09, 783.99 to 0.18, gain = 0.22)
    }

    /** La guida rallenta di un livello: arpeggio ascendente. */
    fun levelUp() {
        play(392.0 to 0.0, 523.25 to 0.14, 659.25 to 0.28, 783.99 to 0.42, 1046.5 to 0.56, gain = 0.22)
    }

    /** Segnale di inizio/fine. */
    fun bell() {
        play(261.63 to 0.0, 392.0 to 0.0, 523.25 to 0.0, gain = 0.2)
    }

    private fun loop() {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, 4096))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()

        val block = 512
        val out = ShortArray(block)
        val active = ArrayList<Note>()
        var phase = 0.0
        var freq = 196.0
        var amp = 0.0
        val smooth = 1 - exp(-1.0 / (0.06 * rate)) // costante di tempo 60 ms
        val dt = 1.0 / rate

        while (running) {
            while (true) active.add(incoming.poll() ?: break)
            val targetF = 196.0 * 2.0.pow(guideLevel * 7.0 / 12.0) // da Sol3 a Re4
            val targetA = if (guideEnabled && guideOn) (if (guideMoving) 0.16 else 0.07) else 0.0
            val vol = volume
            for (i in 0 until block) {
                freq += (targetF - freq) * smooth
                amp += (targetA - amp) * smooth
                phase += 2 * PI * freq * dt
                if (phase > 2 * PI) phase -= 2 * PI
                var v = amp * (sin(phase) + 0.25 * sin(2 * phase) + 0.08 * sin(3 * phase))

                for (nt in active) {
                    if (nt.delay > 0) { nt.delay--; continue }
                    val t = nt.n * dt
                    val att = if (t < 0.008) t / 0.008 else 1.0
                    val w = 2 * PI * nt.f * t
                    v += nt.gain * att * (
                        exp(-t / 1.6) * sin(w) +
                            0.35 * exp(-t / 0.7) * sin(2 * w) +
                            0.12 * exp(-t / 0.35) * sin(3 * w)
                        )
                    nt.n++
                }
                out[i] = (tanh(v * vol) * 30000).toInt().toShort()
            }
            active.removeAll { it.delay <= 0 && it.n * dt > 6.0 }
            track.write(out, 0, block)
        }
        track.stop()
        track.release()
    }
}
