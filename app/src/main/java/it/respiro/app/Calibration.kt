package it.respiro.app

import it.respiro.app.core.BreathAnalyzer

/**
 * Fase iniziale comune ad analisi e biofeedback (14 s):
 *  0–4 s  fermo, respiro normale (riferimento a riposo)
 *  4–10 s un respiro profondo: indica in quale verso si muove il telefono quando si inspira
 * 10–14 s ritorno al respiro spontaneo
 */
class Calibration(private val speaker: Speaker, private val sound: SoundEngine) {
    enum class Stage { REST, DEEP, SETTLE, DONE }

    var stage = Stage.REST
        private set
    var inspDir: DoubleArray? = null
        private set

    fun message(): String = when (stage) {
        Stage.REST -> "Calibrazione: resta fermo e respira normalmente…"
        Stage.DEEP -> "Fai un respiro profondo, poi espira lentamente."
        Stage.SETTLE -> "Bene. Ora torna a respirare in modo naturale…"
        Stage.DONE -> ""
    }

    fun begin() {
        stage = Stage.REST
        inspDir = null
        speaker.say("Resta fermo e respira normalmente.")
    }

    /** Da chiamare circa ogni secondo. Restituisce true quando la calibrazione è appena terminata. */
    fun update(t: Double, rec: Recorder): Boolean {
        when (stage) {
            Stage.REST -> if (t >= REST_END) {
                stage = Stage.DEEP
                sound.bell()
                speaker.say("Inspira profondamente.")
            }
            Stage.DEEP -> if (t >= DEEP_END) {
                stage = Stage.SETTLE
                val s = rec.snapshot(0.0, DEEP_END + 0.5)
                inspDir = BreathAnalyzer.deepBreathDirection(
                    s.t, s.ax, s.ay, s.az, 0.8, REST_END, REST_END + 0.3, DEEP_END
                )
                speaker.say("Bene. Ora respira in modo naturale.")
            }
            Stage.SETTLE -> if (t >= END) {
                stage = Stage.DONE
                return true
            }
            Stage.DONE -> {}
        }
        return false
    }

    companion object {
        const val REST_END = 4.0
        const val DEEP_END = 10.0
        const val END = 14.0
    }
}
