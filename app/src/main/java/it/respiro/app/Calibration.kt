package it.respiro.app

import it.respiro.app.core.BreathAnalyzer

/**
 * Controllo finale, usato solo se dal respiro spontaneo non si capisce con sicurezza
 * quando si inspira. Chiede un solo respiro profondo, a misura già conclusa, così il
 * respiro abituale registrato prima non viene influenzato.
 *
 * Tempi relativi all'inizio del controllo:
 * da −3 a 0 s riferimento a riposo (ultimi secondi della misura), 0 s richiesta vocale,
 * da 0,5 a 8 s finestra in cui cercare il respiro profondo.
 */
class DeepBreathCheck(private val speaker: Speaker, private val sound: SoundEngine) {
    private var start = 0.0
    var inspDir: DoubleArray? = null
        private set

    val message = "Ultima cosa: fai un respiro profondo."

    fun reset() {
        inspDir = null
    }

    fun begin(t: Double) {
        start = t
        inspDir = null
        sound.bell()
        speaker.say(message)
    }

    /** Restituisce true quando il controllo è finito. */
    fun update(t: Double, rec: Recorder): Boolean {
        if (t - start < WINDOW) return false
        val s = rec.snapshot(start - 6.0)
        inspDir = BreathAnalyzer.deepBreathDirection(
            s.t, s.ax, s.ay, s.az, start - 3.0, start, start + 0.5, start + WINDOW
        )
        return true
    }

    companion object {
        const val WINDOW = 8.0
    }
}
