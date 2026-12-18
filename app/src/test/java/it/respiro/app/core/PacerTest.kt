package it.respiro.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacerTest {

    private val base = BreathPattern(1.6, 0.4, 2.4, 0.6) // 5 s → 12 atti/min

    @Test fun slowingKeepsTotalAndFavoursExhale() {
        val p = base.slowedTo(6.0)
        assertEquals(10.0, p.ttot, 1e-9)
        assertTrue(p.te - base.te > p.ti - base.ti)
        assertTrue(p.te / p.ti > base.te / base.ti)
    }

    @Test fun pacerAppliesNewRateAtNextBreath() {
        val pacer = Pacer(base, 12.0)
        pacer.start(0.0)
        assertEquals(Phase.INHALE, pacer.state(0.5).phase)
        pacer.setRate(10.0)
        assertEquals(12.0, pacer.state(4.0).rr, 1e-9) // stesso respiro
        assertEquals(10.0, pacer.state(5.1).rr, 1e-9) // respiro successivo
        assertEquals(Phase.EXHALE, pacer.state(5.0 + 2.4 + 1.5).phase)
    }

    @Test fun coachRewardsAndSlowsDown() {
        val coach = Coach(CoachConfig(baselineRr = 12.0, startRr = 12.0, finalRr = 10.0, minSecondsPerLevel = 0.0))
        coach.start(0.0)
        var t = 0.0
        val types = ArrayList<CoachEventType>()
        repeat(4) { t += 5.0; types += coach.onBreath(5.0, t).map { it.type } }
        assertTrue(CoachEventType.LEVEL_UP in types)
        assertEquals(11.5, coach.level, 1e-9)
        types.clear()
        // l'utente segue la guida più lenta: la frequenza misurata scende → premio
        repeat(4) { t += 60.0 / 11.5; types += coach.onBreath(60.0 / 11.5, t).map { it.type } }
        assertTrue(CoachEventType.REDUCTION in types)
    }

    /** Strategia prudente: se la persona respira più veloce, la guida non accelera mai. */
    @Test fun coachNeverSpeedsUp() {
        val coach = Coach(CoachConfig(baselineRr = 12.0, startRr = 12.0, finalRr = 6.0, minSecondsPerLevel = 0.0))
        coach.start(0.0)
        var t = 0.0
        repeat(4) { t += 5.0; coach.onBreath(5.0, t) }
        assertEquals(11.5, coach.level, 1e-9)
        repeat(20) { t += 3.0; coach.onBreath(3.0, t) } // 20 atti/min, molto più veloce
        assertEquals(11.5, coach.level, 1e-9)
    }

    /** Se la persona è già più lenta della guida, la guida la segue (al massimo 1 atto/min per volta). */
    @Test fun coachFollowsSlowerBreathing() {
        val coach = Coach(CoachConfig(baselineRr = 12.0, startRr = 12.0, finalRr = 6.0))
        coach.start(0.0)
        var t = 0.0
        val types = ArrayList<CoachEventType>()
        repeat(3) { t += 6.0; types += coach.onBreath(6.0, t).map { it.type } } // 10 atti/min
        assertTrue(CoachEventType.FOLLOW in types)
        assertEquals(11.0, coach.level, 1e-9) // scende di 1, non direttamente a 10
        repeat(3) { t += 6.0; coach.onBreath(6.0, t) }
        assertEquals(10.0, coach.level, 1e-9) // ora ha raggiunto il ritmo della persona
        repeat(3) { t += 6.0; coach.onBreath(6.0, t) }
        assertEquals(10.0, coach.level, 1e-9) // non scende oltre il ritmo misurato
    }

    @Test fun coachFollowNeverBelowFinal() {
        val coach = Coach(CoachConfig(baselineRr = 7.0, startRr = 7.0, finalRr = 6.5))
        coach.start(0.0)
        var t = 0.0
        val types = ArrayList<CoachEventType>()
        repeat(3) { t += 12.0; types += coach.onBreath(12.0, t).map { it.type } } // 5 atti/min
        assertEquals(6.5, coach.level, 1e-9)
        assertTrue(CoachEventType.FINAL_REACHED in types)
    }

    /** La guida deve partire esattamente alla frequenza misurata nella prova (es. 9 atti/min). */
    @Test fun guideStartsAtMeasuredRate() {
        // le mediane delle fasi non sommano esattamente alla mediana del ciclo: la guida deve comunque durare 60/9 s
        for (b in listOf(BreathPattern(2.4, 0.5, 3.1, 1.2), BreathPattern(2.0, 0.3, 2.6, 0.6), BreathPattern(3.0, 0.8, 3.5, 1.5))) {
            val pacer = Pacer(b, 9.0)
            pacer.start(0.0)
            assertEquals(60.0 / 9.0, pacer.state(0.1).pattern.ttot, 1e-9)
            assertEquals(9.0, pacer.state(30.0).rr, 1e-9)
        }
    }
}
