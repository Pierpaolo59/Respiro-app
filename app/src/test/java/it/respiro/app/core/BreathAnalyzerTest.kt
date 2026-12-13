package it.respiro.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class BreathAnalyzerTest {

    class Synth(
        val t: DoubleArray, val ax: DoubleArray, val ay: DoubleArray, val az: DoubleArray,
        val inspDir: DoubleArray, val vol: DoubleArray
    )

    /**
     * Respiro simulato: il volume (0..1) sale con un semicoseno per Ti, resta fermo per Tp1,
     * scende per Te, resta fermo per Tp2. Il volume inclina il telefono di [tiltDeg] gradi
     * attorno a un asse qualsiasi; si aggiungono rumore, deriva lenta e campionamento irregolare.
     */
    fun synth(
        p: BreathPattern, seconds: Double, seed: Int = 1, tiltDeg: Double = 0.6,
        noise: Double = 0.004, jitter: Double = 0.08, passiveExhale: Boolean = false
    ): Synth {
        val rnd = Random(seed)
        val segs = ArrayList<DoubleArray>()
        var t0 = 0.0
        while (t0 < seconds + 30) {
            fun v(x: Double) = x * (1 + jitter * (rnd.nextDouble() * 2 - 1))
            val d = doubleArrayOf(v(p.ti), v(p.tp1), v(p.te), v(p.tp2))
            segs.add(doubleArrayOf(t0, t0 + d[0], 0.0, 1.0)); t0 += d[0]
            segs.add(doubleArrayOf(t0, t0 + d[1], 1.0, 1.0)); t0 += d[1]
            segs.add(doubleArrayOf(t0, t0 + d[2], 1.0, 0.0)); t0 += d[2]
            segs.add(doubleArrayOf(t0, t0 + d[3], 0.0, 0.0)); t0 += d[3]
        }
        // orientamento arbitrario del telefono
        val yaw = rnd.nextDouble() * 2 * PI
        val g = 9.81
        val vl = ArrayList<Double>()
        val tl = ArrayList<Double>(); val xl = ArrayList<Double>(); val yl = ArrayList<Double>(); val zl = ArrayList<Double>()
        var t = 0.0
        var k = 0
        while (t < seconds) {
            while (k < segs.size - 1 && t >= segs[k][1]) k++
            val s = segs[k]
            val u = if (s[1] > s[0]) ((t - s[0]) / (s[1] - s[0])).coerceIn(0.0, 1.0) else 1.0
            val vol = if (passiveExhale && s[2] > s[3]) {
                // espirazione passiva: flusso massimo all'inizio, poi decadimento esponenziale
                1 - (1 - kotlin.math.exp(-3 * u)) / (1 - kotlin.math.exp(-3.0))
            } else {
                s[2] + (s[3] - s[2]) * (1 - cos(PI * u)) / 2
            }
            vl.add(vol)
            val th = tiltDeg * PI / 180 * vol + 0.002 * sin(2 * PI * 0.01 * t) // + deriva lenta
            // gravità nel riferimento del telefono, inclinazione th nel piano orientato da yaw
            val gx = g * sin(th) * cos(yaw)
            val gy = g * sin(th) * sin(yaw)
            val gz = g * cos(th)
            tl.add(t)
            xl.add(gx + noise * rnd.nextGaussian()); yl.add(gy + noise * rnd.nextGaussian()); zl.add(gz + noise * rnd.nextGaussian())
            t += 0.02 + 0.004 * (rnd.nextDouble() - 0.5) // ~50 Hz irregolare
        }
        return Synth(
            tl.toDoubleArray(), xl.toDoubleArray(), yl.toDoubleArray(), zl.toDoubleArray(),
            doubleArrayOf(cos(yaw), sin(yaw), 0.0), vl.toDoubleArray()
        )
    }

    private fun Random.nextGaussian(): Double {
        var u: Double
        do { u = nextDouble() } while (u == 0.0)
        return kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * cos(2 * PI * nextDouble())
    }

    private fun check(
        p: BreathPattern, tol: Double, seed: Int, useCal: Boolean = true,
        passive: Boolean = false, expect: OrientationSource? = null
    ): Analysis {
        val s = synth(p, 120.0, seed, passiveExhale = passive)
        val a = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, if (useCal) s.inspDir else null)
        assertNotNull(a)
        val sum = a!!.summary
        assertNotNull(sum)
        println("atteso $p → Ti=%.2f Tp1=%.2f Te=%.2f Tp2=%.2f RR=%.2f validi=%d/%d".format(
            sum!!.ti.median, sum.tp1.median, sum.te.median, sum.tp2.median, sum.rr, sum.validCycles, sum.totalCycles))
        assertEquals(p.rr, sum.rr, 0.05 * p.rr)
        assertEquals(p.ti, sum.ti.median, tol)
        assertEquals(p.tp1, sum.tp1.median, tol)
        assertEquals(p.te, sum.te.median, tol)
        assertEquals(p.tp2, sum.tp2.median, tol)
        assertTrue(sum.quality > 0.8)
        if (expect != null) assertEquals(expect, a.orientation.source)
        return a
    }

    @Test fun restingWithPauses() { check(BreathPattern(1.6, 0.5, 2.2, 1.0), 0.25, 1) }

    @Test fun noPauses() { check(BreathPattern(1.8, 0.0, 2.4, 0.0), 0.25, 2) }

    @Test fun slowBreathing() { check(BreathPattern(4.0, 0.6, 5.5, 1.4), 0.35, 3) }

    @Test fun fastBreathing() { check(BreathPattern(1.0, 0.2, 1.4, 0.4), 0.2, 4) }

    @Test fun orientationWithoutCalibration() {
        val a = check(BreathPattern(1.6, 0.4, 2.4, 0.8), 0.25, 5, useCal = false, expect = OrientationSource.PATTERN)
        assertTrue(a.orientation.confident)
    }

    /** Ti quasi uguale a Te: decidono la pausa più lunga dopo l'espirazione e l'espirazione passiva. */
    @Test fun orientationWhenTiEqualsTe() {
        for (seed in 10..14) {
            val a = check(BreathPattern(2.0, 0.2, 2.1, 0.8), 0.3, seed, useCal = false, passive = true,
                expect = OrientationSource.PATTERN)
            assertTrue(a.orientation.confident)
        }
    }

    /** Respiro perfettamente simmetrico: nessun indizio, l'analisi deve dichiararsi incerta. */
    @Test fun symmetricBreathIsNotConfident() {
        val s = synth(BreathPattern(2.0, 0.5, 2.0, 0.5), 120.0, 20, jitter = 0.0)
        val a = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az)!!
        assertEquals(OrientationSource.PATTERN, a.orientation.source)
        assertTrue("punteggio ${a.orientation.score}", !a.orientation.confident)
    }

    /** Biofeedback: il verso si ricava dalla guida che l'utente segue (con un po' di ritardo). */
    @Test fun orientationFromGuide() {
        val p = BreathPattern(2.5, 0.5, 2.5, 0.5) // simmetrico: dalla sola forma non si deciderebbe
        for (seed in 30..33) {
            val s = synth(p, 60.0, seed, jitter = 0.0)
            val gt = DoubleArray(s.t.size) { s.t[it] - 0.4 } // l'utente segue con 0,4 s di ritardo
            val a = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, guideT = gt, guideLevel = s.vol)!!
            assertEquals(OrientationSource.GUIDE, a.orientation.source)
            val dot = a.axis[0] * s.inspDir[0] + a.axis[1] * s.inspDir[1] + a.axis[2] * s.inspDir[2]
            assertTrue("verso sbagliato ($dot)", dot > 0.8)
        }
    }

    @Test fun calibrationDirection() {
        // 4 s a riposo, poi un respiro profondo di 3 s
        val p = BreathPattern(3.0, 1.0, 3.0, 10.0)
        val s = synth(p, 12.0, 6, tiltDeg = 2.0, jitter = 0.0)
        // riposo = fase finale del ciclo precedente non disponibile: usiamo la pausa espiratoria
        val shift = 4.0
        val t = DoubleArray(s.t.size) { s.t[it] + shift }
        val tt = DoubleArray(s.t.size + 200) { if (it < 200) it * 0.02 else t[it - 200] }
        fun ext(x: DoubleArray) = DoubleArray(tt.size) { if (it < 200) x[0] else x[it - 200] }
        val dir = BreathAnalyzer.deepBreathDirection(tt, ext(s.ax), ext(s.ay), ext(s.az), 1.0, 3.9, 4.0, 9.0)
        println("dir=${dir?.toList()} atteso=${s.inspDir.toList()}")
        assertNotNull(dir)
        val dot = dir!![0] * s.inspDir[0] + dir[1] * s.inspDir[1] + dir[2] * s.inspDir[2]
        assertTrue("direzione $dot", dot > 0.8)
    }
}
