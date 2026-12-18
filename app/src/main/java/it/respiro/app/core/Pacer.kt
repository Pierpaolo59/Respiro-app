package it.respiro.app.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Durate (s) delle quattro fasi di un respiro. */
data class BreathPattern(val ti: Double, val tp1: Double, val te: Double, val tp2: Double) {
    val ttot get() = ti + tp1 + te + tp2
    val rr get() = 60.0 / ttot

    /**
     * Schema rallentato alla frequenza [rr] partendo da questo. Il tempo aggiunto va soprattutto
     * all'espirazione e alla pausa dopo l'espirazione, in parte all'inspirazione, poco alla pausa
     * dopo l'inspirazione: così il respiro si allunga senza trattenere l'aria a polmoni pieni.
     * Se [rr] è più alta della frequenza attuale le fasi vengono accorciate in proporzione.
     */
    fun slowedTo(rr: Double): BreathPattern {
        val target = 60.0 / rr
        val extra = target - ttot
        if (extra <= 0) {
            val f = target / ttot
            return BreathPattern(ti * f, tp1 * f, te * f, tp2 * f)
        }
        return BreathPattern(
            ti + SHARE_TI * extra,
            tp1 + SHARE_TP1 * extra,
            te + SHARE_TE * extra,
            tp2 + SHARE_TP2 * extra
        )
    }

    companion object {
        const val SHARE_TI = 0.30
        const val SHARE_TP1 = 0.05
        const val SHARE_TE = 0.50
        const val SHARE_TP2 = 0.15
    }
}

enum class Phase(val label: String) {
    INHALE("Inspira"), HOLD_IN("Pausa"), EXHALE("Espira"), HOLD_OUT("Pausa")
}

/** level: 0 = polmoni "vuoti" (fine espirazione), 1 = "pieni" (fine inspirazione). */
data class PacerState(
    val phase: Phase,
    val progress: Double,
    val level: Double,
    val cycleIndex: Int,
    val rr: Double,
    val pattern: BreathPattern
)

/**
 * Guida respiratoria: scandisce le quattro fasi. Un cambio di frequenza viene applicato
 * all'inizio del respiro successivo, così la guida non salta mai a metà di una fase.
 */
class Pacer(private val base: BreathPattern, startRr: Double) {
    var pattern: BreathPattern = base.slowedTo(startRr)
        private set
    private var pendingRr: Double? = null
    private var cycleStart = 0.0
    private var cycleIndex = 0

    fun start(t: Double) {
        cycleStart = t
        cycleIndex = 0
    }

    fun setRate(rr: Double) {
        pendingRr = rr
    }

    fun state(t: Double): PacerState {
        while (t - cycleStart >= pattern.ttot) {
            cycleStart += pattern.ttot
            cycleIndex++
            pendingRr?.let { pattern = base.slowedTo(it) }
            pendingRr = null
        }
        val p = pattern
        var x = max(0.0, t - cycleStart)
        val phase: Phase
        val dur: Double
        when {
            x < p.ti -> { phase = Phase.INHALE; dur = p.ti }
            x < p.ti + p.tp1 -> { phase = Phase.HOLD_IN; x -= p.ti; dur = p.tp1 }
            x < p.ti + p.tp1 + p.te -> { phase = Phase.EXHALE; x -= p.ti + p.tp1; dur = p.te }
            else -> { phase = Phase.HOLD_OUT; x -= p.ti + p.tp1 + p.te; dur = p.tp2 }
        }
        val prog = if (dur > 0) min(1.0, x / dur) else 1.0
        val level = when (phase) {
            Phase.INHALE -> (1 - cos(PI * prog)) / 2
            Phase.HOLD_IN -> 1.0
            Phase.EXHALE -> (1 + cos(PI * prog)) / 2
            Phase.HOLD_OUT -> 0.0
        }
        return PacerState(phase, prog, level, cycleIndex, p.rr, p)
    }
}

data class CoachConfig(
    val baselineRr: Double,
    val startRr: Double,
    val finalRr: Double = 6.0,
    val step: Double = 0.5,             // riduzione per livello (atti/min)
    val breathsPerLevel: Int = 4,       // respiri consecutivi "a ritmo" per scendere di livello
    val minSecondsPerLevel: Double = 45.0,
    val tolerance: Double = 0.10,       // un respiro è "a ritmo" se dura almeno il 90% del previsto
    val followAfter: Int = 3,           // respiri di fila più lenti della guida prima che la guida si adegui
    val followTolerance: Double = 0.10, // "più lento" = almeno il 10% più lungo del respiro della guida
    val followMaxStep: Double = 1.0,    // di quanto può scendere la guida in un solo adeguamento (atti/min)
    val reductionStep: Double = 0.25    // calo minimo della frequenza misurata per il suono di premio
)

enum class CoachEventType { ON_TARGET, REDUCTION, LEVEL_UP, FOLLOW, FINAL_REACHED }

data class CoachEvent(val type: CoachEventType, val value: Double)

/**
 * Decide quando premiare e quando rallentare la guida, in base ai respiri misurati.
 * - ON_TARGET: respiro alla frequenza della guida (o più lento)
 * - REDUCTION: la frequenza misurata (mediana degli ultimi 3 respiri) scende sotto il miglior valore raggiunto
 * - LEVEL_UP: dopo [CoachConfig.breathsPerLevel] respiri a ritmo la guida rallenta di [CoachConfig.step]
 * - FOLLOW: se la persona respira già più lentamente della guida per qualche respiro, la guida
 *   la segue e rallenta fino al suo ritmo (al massimo di [CoachConfig.followMaxStep] per volta)
 *
 * Strategia prudente: la guida si adatta solo rallentando. Se la persona respira più veloce
 * della guida, la guida non accelera: resta al suo ritmo e aspetta.
 */
class Coach(val cfg: CoachConfig) {
    var level = cfg.startRr
        private set
    var best = cfg.baselineRr
        private set
    var breaths = 0
        private set
    var onTargetCount = 0
        private set
    var streak = 0
        private set
    var lowestLevel = cfg.startRr
        private set
    private var levelSince = Double.NaN
    private var slowStreak = 0
    private val recent = ArrayList<Double>()

    val rollingRr: Double
        get() = if (recent.isEmpty()) Double.NaN else 60.0 / median(recent.takeLast(3))

    fun start(t: Double) {
        levelSince = t
    }

    fun onBreath(ttot: Double, now: Double): List<CoachEvent> {
        if (levelSince.isNaN()) levelSince = now
        val ev = ArrayList<CoachEvent>()
        breaths++
        recent.add(ttot)
        val target = 60.0 / level
        if (ttot >= target * (1 - cfg.tolerance)) {
            streak++
            onTargetCount++
            ev.add(CoachEvent(CoachEventType.ON_TARGET, streak.toDouble()))
        } else {
            streak = 0
        }
        slowStreak = if (ttot >= target * (1 + cfg.followTolerance)) slowStreak + 1 else 0
        if (recent.size >= 3) {
            val r = rollingRr
            if (r <= best - cfg.reductionStep) {
                best = r
                ev.add(CoachEvent(CoachEventType.REDUCTION, r))
            }
        }
        val wasAboveFinal = level > cfg.finalRr + 1e-9
        if (slowStreak >= cfg.followAfter && wasAboveFinal) {
            // la persona è già più lenta della guida: la guida la segue
            val measured = 60.0 / median(recent.takeLast(cfg.followAfter))
            level = max(cfg.finalRr, max(level - cfg.followMaxStep, measured))
            lowestLevel = min(lowestLevel, level)
            levelSince = now
            streak = 0
            slowStreak = 0
            ev.add(CoachEvent(CoachEventType.FOLLOW, level))
        } else if (streak >= cfg.breathsPerLevel && now - levelSince >= cfg.minSecondsPerLevel && wasAboveFinal) {
            level = max(cfg.finalRr, level - cfg.step)
            lowestLevel = min(lowestLevel, level)
            levelSince = now
            streak = 0
            ev.add(CoachEvent(CoachEventType.LEVEL_UP, level))
        }
        if (wasAboveFinal && level <= cfg.finalRr + 1e-9) ev.add(CoachEvent(CoachEventType.FINAL_REACHED, level))
        return ev
    }
}
