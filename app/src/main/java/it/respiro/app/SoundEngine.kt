package it.respiro.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Sintesi audio in tempo reale, senza file audio:
 * - tono guida: un suono morbido che sale durante l'inspirazione, resta fermo nelle pause,
 *   scende durante l'espirazione;
 * - archi: accordi lenti con attacco e rilascio lunghi (nessun colpo, nessun campanello),
 *   usati come premio e come segnale di inizio/fine.
 */
class SoundEngine {
    private val rate = 22050

    @Volatile var guideEnabled = true
    @Volatile private var guideLevel = 0.0
    @Volatile private var guideMoving = false
    @Volatile private var guideOn = false
    @Volatile var volume = 0.8

    /** Una nota d'archi: tre oscillatori leggermente scordati tra loro, con vibrato lento. */
    private class StringNote(
        val f: Double, var delay: Int, val gain: Double,
        val attack: Double, val hold: Double, val release: Double
    ) {
        val phases = DoubleArray(3) { it * 0.31 }
        var n = 0
        val length get() = attack + hold + release
    }

    private val incoming = ConcurrentLinkedQueue<StringNote>()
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

    private fun chord(
        freqs: DoubleArray, gain: Double, hold: Double,
        attack: Double = 1.2, release: Double = 3.5, stagger: Double = 0.0
    ) {
        val g = gain / freqs.size.coerceAtLeast(1)
        freqs.forEachIndexed { i, f ->
            incoming.add(StringNote(f, (i * stagger * rate).toInt(), g, attack, hold, release))
        }
    }

    // progressione lenta I – vi – IV – V in Do maggiore (voicing largo, registro medio-grave)
    private val progression = arrayOf(
        doubleArrayOf(130.81, 196.00, 261.63, 329.63),  // Do
        doubleArrayOf(110.00, 164.81, 261.63, 329.63),  // La minore
        doubleArrayOf(87.31, 174.61, 220.00, 261.63),   // Fa
        doubleArrayOf(98.00, 146.83, 246.94, 293.66)    // Sol
    )
    private var chordIndex = 0

    /** Respiro a ritmo: un accordo d'archi tenue; accordi successivi formano una progressione. */
    fun breathNote(@Suppress("UNUSED_PARAMETER") streak: Int) {
        chord(progression[chordIndex % progression.size], gain = 0.20, hold = 2.0)
        chordIndex++
    }

    /** La frequenza misurata è scesa: accordo più pieno con una nota acuta che entra dopo. */
    fun reduction() {
        val c = progression[chordIndex % progression.size]
        chord(c, gain = 0.26, hold = 4.0)
        chord(doubleArrayOf(c[2] * 2), gain = 0.10, hold = 3.0, attack = 1.8, stagger = 0.0)
        chordIndex++
    }

    /** La guida rallenta di un livello: accordo di Do lungo, con l'ottava che si apre lentamente. */
    fun levelUp() {
        chordIndex = 0
        chord(progression[0], gain = 0.28, hold = 5.0)
        chord(doubleArrayOf(523.25, 659.25), gain = 0.12, hold = 4.0, attack = 2.5, stagger = 0.8)
    }

    /** Segnale morbido di inizio/fine. */
    fun bell() {
        chord(doubleArrayOf(130.81, 196.00, 329.63), gain = 0.22, hold = 1.5, attack = 0.8, release = 3.0)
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

        // tabella d'onda tipo "archi": armoniche con ampiezza 1/n e attenuazione delle acute
        val tableSize = 4096
        val table = DoubleArray(tableSize)
        for (k in 1..12) {
            val a = (1.0 / k) * exp(-0.18 * k)
            for (i in 0 until tableSize) table[i] += a * sin(2 * PI * k * i / tableSize)
        }
        val peak = table.maxOf { kotlin.math.abs(it) }
        for (i in 0 until tableSize) table[i] /= peak

        val block = 512
        val out = ShortArray(block)
        val active = ArrayList<StringNote>()
        var phase = 0.0
        var freq = 196.0
        var amp = 0.0
        val smooth = 1 - exp(-1.0 / (0.06 * rate)) // costante di tempo 60 ms
        val dt = 1.0 / rate
        val detune = doubleArrayOf(1.0, 2.0.pow(6.0 / 1200), 2.0.pow(-7.0 / 1200))
        var lp = 0.0 // filtro passa-basso sugli archi: suono più caldo
        val lpA = 1 - exp(-2 * PI * 1800.0 / rate)
        var vib = 0.0

        while (running) {
            while (true) active.add(incoming.poll() ?: break)
            val targetF = 196.0 * 2.0.pow(guideLevel * 7.0 / 12.0) // da Sol3 a Re4
            val targetA = if (guideEnabled && guideOn) (if (guideMoving) 0.12 else 0.09) else 0.0
            val vol = volume
            for (i in 0 until block) {
                freq += (targetF - freq) * smooth
                amp += (targetA - amp) * smooth
                phase += 2 * PI * freq * dt
                if (phase > 2 * PI) phase -= 2 * PI
                val guide = amp * (sin(phase) + 0.15 * sin(2 * phase))

                vib += 2 * PI * 5.0 * dt
                if (vib > 2 * PI) vib -= 2 * PI
                val vibrato = 1 + 0.003 * sin(vib)
                var str = 0.0
                for (nt in active) {
                    if (nt.delay > 0) { nt.delay--; continue }
                    val t = nt.n * dt
                    val env = when {
                        t < nt.attack -> (1 - kotlin.math.cos(PI * t / nt.attack)) / 2
                        t < nt.attack + nt.hold -> 1.0
                        t < nt.length -> {
                            val r = (t - nt.attack - nt.hold) / nt.release
                            (1 + kotlin.math.cos(PI * min(1.0, r))) / 2
                        }
                        else -> 0.0
                    }
                    var v = 0.0
                    for (k in 0 until 3) {
                        nt.phases[k] += nt.f * detune[k] * vibrato * dt
                        if (nt.phases[k] >= 1) nt.phases[k] -= 1.0
                        v += table[(nt.phases[k] * tableSize).toInt() and (tableSize - 1)]
                    }
                    str += nt.gain * env * v / 3
                    nt.n++
                }
                lp += (str - lp) * lpA
                out[i] = (tanh((guide + lp) * vol) * 30000).toInt().toShort()
            }
            active.removeAll { it.delay <= 0 && it.n * dt > it.length }
            track.write(out, 0, block)
        }
        track.stop()
        track.release()
    }
}
