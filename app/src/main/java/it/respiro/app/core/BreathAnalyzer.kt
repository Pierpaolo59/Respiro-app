package it.respiro.app.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Parametri dell'analisi. I valori predefiniti sono pensati per il telefono appoggiato
 * sull'addome, con l'utente sdraiato.
 */
data class AnalyzerConfig(
    val fs: Double = 25.0,          // frequenza di ricampionamento (Hz)
    val lowCut: Double = 0.03,      // passa-alto: elimina deriva e cambi di postura lenti (Hz)
    val highCut: Double = 1.2,      // passa-basso: elimina tremori, battito, rumore (Hz)
    val hysteresis: Double = 0.18,  // escursione minima tra picco e valle (frazione del range 5–95%)
    val flowFrac: Double = 0.10,    // pausa: flusso sotto il 10% del flusso di picco della fase adiacente
    val dispFrac: Double = 0.15,    // pausa: entro il 15% dell'ampiezza dal picco/valle
    val minPhase: Double = 0.35,    // durata minima di inspirazione ed espirazione (s)
    val minCycle: Double = 1.5,     // durata minima di un ciclo (s)
    val maxCycle: Double = 30.0     // durata massima di un ciclo (s)
)

/**
 * Un ciclo respiratorio completo, con i tempi assoluti (s) dei cinque confini:
 * inizio inspirazione → fine inspirazione → inizio espirazione → fine espirazione → inizio inspirazione successiva.
 */
data class Cycle(
    val onset: Double,
    val inspEnd: Double,
    val expStart: Double,
    val expEnd: Double,
    val end: Double,
    val amplitude: Double,
    val valid: Boolean
) {
    val ti get() = inspEnd - onset
    val tp1 get() = expStart - inspEnd
    val te get() = expEnd - expStart
    val tp2 get() = end - expEnd
    val ttot get() = end - onset
    val rr get() = 60.0 / ttot
}

data class Stat(val median: Double, val q1: Double, val q3: Double, val mean: Double, val sd: Double) {
    val cv get() = if (mean != 0.0) sd / abs(mean) else 0.0

    companion object {
        fun of(v: List<Double>): Stat {
            val a = v.toDoubleArray()
            val m = a.average()
            val sd = if (a.size > 1) sqrt(a.sumOf { (it - m) * (it - m) } / (a.size - 1)) else 0.0
            return Stat(quantile(a, 0.5), quantile(a, 0.25), quantile(a, 0.75), m, sd)
        }
    }
}

data class Summary(
    val rr: Double,              // frequenza respiratoria = 60 / mediana(Ttot), atti/min
    val ti: Stat,
    val tp1: Stat,
    val te: Stat,
    val tp2: Stat,
    val ttot: Stat,
    val ieRatio: Stat,           // Te/Ti per ciclo (I:E = 1 : valore)
    val duty: Stat,              // Ti/Ttot
    val amplitude: Stat,         // ampiezza relativa (unità del segnale)
    val pauseInFraction: Double, // quota di cicli con pausa post-inspiratoria ≥ 0,2 s
    val pauseOutFraction: Double,// quota di cicli con pausa post-espiratoria ≥ 0,2 s
    val validCycles: Int,
    val totalCycles: Int
) {
    val quality get() = if (totalCycles > 0) validCycles.toDouble() / totalCycles else 0.0

    /** Schema respiratorio di partenza per la sessione di biofeedback (mediane). */
    fun pattern() = BreathPattern(ti.median, tp1.median, te.median, tp2.median)
}

class Analysis(
    val t: DoubleArray,       // tempi del segnale ricampionato (s)
    val signal: DoubleArray,  // segnale respiratorio (positivo = inspirazione), normalizzato
    val flow: DoubleArray,    // derivata del segnale (flusso relativo)
    val axis: DoubleArray,    // asse principale del movimento (coordinate del telefono)
    val cycles: List<Cycle>,
    val summary: Summary?,
    val orientation: Orientation
)

/** Come è stato deciso quale verso del segnale corrisponde all'inspirazione. */
enum class OrientationSource { DEEP_BREATH, GUIDE, PATTERN }

/**
 * @param score per [OrientationSource.PATTERN]: somma di tre indizi, ciascuno tra −1 e +1
 *              (Ti più breve di Te; pausa dopo l'espirazione più lunga di quella dopo l'inspirazione;
 *              espirazione che rallenta gradualmente). Per la guida: correlazione con la guida.
 * @param confident true se la decisione è affidabile senza chiedere altro all'utente.
 */
data class Orientation(val source: OrientationSource, val score: Double, val confident: Boolean)

object BreathAnalyzer {

    /**
     * Analizza un tratto di accelerazione triassiale.
     * @param t tempi in secondi; ax, ay, az accelerazione (m/s²)
     *
     * Il verso dell'inspirazione si decide, in ordine di priorità:
     * @param inspDir direzione (3D) del movimento durante un respiro profondo, se è stato chiesto;
     * @param guideT/guideLevel traccia della guida del biofeedback (0 = fine espirazione, 1 = fine
     *        inspirazione): chi segue la guida inspira quando la guida sale;
     * altrimenti dalla forma del respiro spontaneo (vedi [Orientation]).
     */
    fun analyze(
        t: DoubleArray, ax: DoubleArray, ay: DoubleArray, az: DoubleArray,
        inspDir: DoubleArray? = null,
        cfg: AnalyzerConfig = AnalyzerConfig(),
        guideT: DoubleArray? = null,
        guideLevel: DoubleArray? = null
    ): Analysis? {
        // primo passaggio con il filtro standard per stimare la frequenza, poi il passa-basso
        // viene adattato (circa 6 volte la frequenza respiratoria): sui respiri lenti il flusso
        // è piccolo e serve più filtraggio per distinguere una vera pausa dal rumore
        val guide = if (guideT != null && guideLevel != null && guideT.size > 10) guideT to guideLevel else null
        val first = analyzeWith(t, ax, ay, az, inspDir, guide, cfg) ?: return null
        val rr = first.summary?.rr ?: return first
        val fc = (rr / 60.0 * 6.0).coerceIn(0.6, 1.5)
        if (abs(fc - cfg.highCut) < 0.1) return first
        return analyzeWith(t, ax, ay, az, inspDir, guide, cfg.copy(highCut = fc)) ?: first
    }

    private fun analyzeWith(
        t: DoubleArray, ax: DoubleArray, ay: DoubleArray, az: DoubleArray,
        inspDir: DoubleArray?, guide: Pair<DoubleArray, DoubleArray>?, cfg: AnalyzerConfig
    ): Analysis? {
        val n0 = t.size
        if (n0 < 50 || t[n0 - 1] - t[0] < 12.0) return null
        val grid = uniformGrid(t[0], t[n0 - 1], cfg.fs)
        val n = grid.size
        val lp = Biquad.lowPass(cfg.fs, cfg.highCut)
        val hp = Biquad.highPass(cfg.fs, cfg.lowCut)
        val pad = min(n - 1, (20 * cfg.fs).toInt())
        // passa-basso su ogni asse; il passa-alto serve solo a stimare l'asse principale,
        // perché sui respiri lenti deformerebbe le pause (le renderebbe in pendenza)
        val smooth = arrayOf(ax, ay, az).map { filtfilt(lp, resample(t, it, grid), pad) }
        val axes = smooth.map { filtfilt(hp, it, pad) }

        // componente principale: la direzione in cui il telefono si inclina respirando
        val cov = Array(3) { DoubleArray(3) }
        for (i in 0 until 3) for (j in 0 until 3) {
            var acc = 0.0
            val a = axes[i]
            val b = axes[j]
            for (k in 0 until n) acc += a[k] * b[k]
            cov[i][j] = acc / n
        }
        val u = principalAxis(cov)
        var orientation: Orientation? = null
        if (inspDir != null) {
            val dot = u[0] * inspDir[0] + u[1] * inspDir[1] + u[2] * inspDir[2]
            if (dot < 0) for (i in 0 until 3) u[i] = -u[i]
            orientation = Orientation(OrientationSource.DEEP_BREATH, abs(dot), abs(dot) > 0.5)
        }
        val hpProj = DoubleArray(n) { k -> axes[0][k] * u[0] + axes[1][k] * u[1] + axes[2][k] * u[2] }
        val range = quantile(hpProj, 0.95) - quantile(hpProj, 0.05)
        if (range <= 0) return null
        val raw = DoubleArray(n) { k -> smooth[0][k] * u[0] + smooth[1][k] * u[1] + smooth[2][k] * u[2] }
        detrend(raw)
        var s = DoubleArray(n) { raw[it] / range }

        if (orientation == null && guide != null) {
            val r = correlation(grid, s, guide.first, guide.second)
            if (!r.isNaN() && abs(r) >= 0.3) {
                if (r < 0) {
                    s = DoubleArray(n) { -s[it] }
                    for (i in 0 until 3) u[i] = -u[i]
                }
                orientation = Orientation(OrientationSource.GUIDE, abs(r), true)
            }
        }

        var result = segment(grid, s, cfg)
        if (orientation == null) {
            // dalla forma del respiro spontaneo; capovolgere il segnale scambia Ti↔Te e Tp1↔Tp2,
            // quindi basta valutare un verso: un punteggio negativo indica il verso opposto
            val sc = patternScore(grid, result.first, result.second)
            if (sc.isNaN()) {
                orientation = Orientation(OrientationSource.PATTERN, 0.0, false)
            } else {
                if (sc < 0) {
                    s = DoubleArray(n) { -s[it] }
                    for (i in 0 until 3) u[i] = -u[i]
                    result = segment(grid, s, cfg)
                }
                orientation = Orientation(OrientationSource.PATTERN, abs(sc), abs(sc) >= PATTERN_CONFIDENT)
            }
        }
        val (flow, cycles) = result
        return Analysis(grid, s, flow, u, cycles, summarize(cycles), orientation)
    }

    /** Sopra questo punteggio (massimo 3) il verso dedotto dal respiro spontaneo è considerato sicuro. */
    const val PATTERN_CONFIDENT = 1.0

    /**
     * Punteggio a favore del verso attuale (positivo) o di quello opposto (negativo), da tre indizi
     * tipici del respiro a riposo:
     * 1. l'inspirazione dura meno dell'espirazione (Ti/(Ti+Te) < 0,5);
     * 2. la pausa dopo l'espirazione è più lunga di quella dopo l'inspirazione;
     * 3. l'espirazione è passiva: il flusso massimo arriva presto e poi rallenta gradualmente,
     *    mentre nell'inspirazione il flusso massimo arriva più tardi.
     */
    fun patternScore(t: DoubleArray, flow: DoubleArray, cycles: List<Cycle>): Double {
        val v = cycles.filter { it.valid }
        if (v.size < 3) return Double.NaN
        val duty = median(v.map { it.ti / (it.ti + it.te) })
        val dPause = median(v.map { it.tp2 - it.tp1 })
        val posI = ArrayList<Double>()
        val posE = ArrayList<Double>()
        for (c in v) {
            posI.add(peakPosition(t, flow, c.onset, c.inspEnd, +1))
            posE.add(peakPosition(t, flow, c.expStart, c.expEnd, -1))
        }
        val vote1 = ((0.5 - duty) / 0.08).coerceIn(-1.0, 1.0)
        val vote2 = (dPause / 0.3).coerceIn(-1.0, 1.0)
        val vote3 = ((median(posI) - median(posE)) / 0.15).coerceIn(-1.0, 1.0)
        return vote1 + vote2 + vote3
    }

    /** Posizione (0..1) del flusso massimo (sign=+1) o minimo (sign=−1) dentro una fase. */
    private fun peakPosition(t: DoubleArray, flow: DoubleArray, a: Double, b: Double, sign: Int): Double {
        var best = Double.NEGATIVE_INFINITY
        var tb = a
        for (k in t.indices) {
            if (t[k] < a) continue
            if (t[k] > b) break
            val f = sign * flow[k]
            if (f > best) { best = f; tb = t[k] }
        }
        return if (b > a) (tb - a) / (b - a) else 0.5
    }

    /** Correlazione tra il segnale e la guida interpolata sugli stessi tempi (solo dove si sovrappongono). */
    private fun correlation(t: DoubleArray, s: DoubleArray, gt: DoubleArray, gl: DoubleArray): Double {
        val a = ArrayList<Double>()
        val b = ArrayList<Double>()
        var j = 0
        for (k in t.indices) {
            if (t[k] < gt[0] || t[k] > gt[gt.size - 1]) continue
            while (j < gt.size - 2 && gt[j + 1] < t[k]) j++
            val dt = gt[j + 1] - gt[j]
            val w = if (dt > 0) ((t[k] - gt[j]) / dt).coerceIn(0.0, 1.0) else 0.0
            a.add(s[k]); b.add(gl[j] + w * (gl[j + 1] - gl[j]))
        }
        if (a.size < 500) return Double.NaN // servono almeno ~20 s di sovrapposizione (25 Hz)
        val ma = a.average()
        val mb = b.average()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) {
            val x = a[i] - ma; val y = b[i] - mb
            sab += x * y; saa += x * x; sbb += y * y
        }
        return if (saa > 0 && sbb > 0) sab / kotlin.math.sqrt(saa * sbb) else Double.NaN
    }

    /** Rimuove la retta di regressione (deriva lineare nella finestra). */
    private fun detrend(x: DoubleArray) {
        val n = x.size
        val mi = (n - 1) / 2.0
        val mx = x.average()
        var num = 0.0
        var den = 0.0
        for (i in 0 until n) { num += (i - mi) * (x[i] - mx); den += (i - mi) * (i - mi) }
        val b = if (den > 0) num / den else 0.0
        for (i in 0 until n) x[i] -= mx + b * (i - mi)
    }

    private data class Ext(val idx: Int, val peak: Boolean)

    /** Picchi e valli alternati con isteresi (algoritmo "zig-zag"). */
    private fun zigzag(s: DoubleArray, h: Double): List<Ext> {
        val out = ArrayList<Ext>()
        var mode = 0
        var hi = 0
        var lo = 0
        var cand = 0
        for (i in 1 until s.size) {
            when (mode) {
                0 -> {
                    if (s[i] > s[hi]) hi = i
                    if (s[i] < s[lo]) lo = i
                    if (s[i] - s[lo] > h) {
                        if (lo > 0) out.add(Ext(lo, false))
                        mode = 1; cand = i
                    } else if (s[hi] - s[i] > h) {
                        if (hi > 0) out.add(Ext(hi, true))
                        mode = -1; cand = i
                    }
                }
                1 -> if (s[i] > s[cand]) cand = i else if (s[cand] - s[i] > h) {
                    out.add(Ext(cand, true)); mode = -1; cand = i
                }
                -1 -> if (s[i] < s[cand]) cand = i else if (s[i] - s[cand] > h) {
                    out.add(Ext(cand, false)); mode = 1; cand = i
                }
            }
        }
        return out
    }

    private fun segment(t: DoubleArray, s: DoubleArray, cfg: AnalyzerConfig): Pair<DoubleArray, List<Cycle>> {
        val n = s.size
        val fs = cfg.fs
        val flow = DoubleArray(n)
        for (i in 1 until n - 1) flow[i] = (s[i + 1] - s[i - 1]) * fs / 2
        if (n > 1) { flow[0] = flow[1]; flow[n - 1] = flow[n - 2] }

        val h = cfg.hysteresis * (quantile(s, 0.95) - quantile(s, 0.05))
        val ext = zigzag(s, h)
        if (ext.size < 3) return flow to emptyList()

        // per ogni estremo: confini sinistro e destro della pausa (tempi interpolati)
        val left = DoubleArray(ext.size)
        val right = DoubleArray(ext.size)
        for (j in ext.indices) {
            val i = ext[j].idx
            val prev = if (j > 0) ext[j - 1].idx else -1
            val next = if (j < ext.size - 1) ext[j + 1].idx else -1
            fun peakFlow(a: Int, b: Int): Double {
                var m = 0.0
                for (k in a..b) m = max(m, abs(flow[k]))
                return m
            }
            val fPrev = if (prev >= 0) peakFlow(prev, i) else -1.0
            val fNext = if (next >= 0) peakFlow(i, next) else -1.0
            val thrL = cfg.flowFrac * (if (fPrev > 0) fPrev else fNext)
            val thrR = cfg.flowFrac * (if (fNext > 0) fNext else fPrev)
            val aPrev = if (prev >= 0) abs(s[i] - s[prev]) else -1.0
            val aNext = if (next >= 0) abs(s[i] - s[next]) else -1.0
            val amp = when {
                aPrev > 0 && aNext > 0 -> min(aPrev, aNext)
                aPrev > 0 -> aPrev
                else -> aNext
            }
            val lim = cfg.dispFrac * amp
            val lo = if (prev >= 0) prev else 0
            val hiB = if (next >= 0) next else n - 1

            var k = i
            while (k - 1 > lo && abs(flow[k - 1]) < thrL && abs(s[k - 1] - s[i]) < lim) k--
            left[j] = edgeTime(t, flow, k - 1, k, thrL)
            k = i
            while (k + 1 < hiB && abs(flow[k + 1]) < thrR && abs(s[k + 1] - s[i]) < lim) k++
            right[j] = edgeTime(t, flow, k + 1, k, thrR)
        }

        val cycles = ArrayList<Cycle>()
        for (j in 0 until ext.size - 2) {
            if (ext[j].peak || !ext[j + 1].peak || ext[j + 2].peak) continue
            val amp = s[ext[j + 1].idx] - (s[ext[j].idx] + s[ext[j + 2].idx]) / 2
            val c = Cycle(right[j], left[j + 1], right[j + 1], left[j + 2], right[j + 2], amp, true)
            cycles.add(c)
        }
        if (cycles.isEmpty()) return flow to cycles

        // controllo di plausibilità: durate e ampiezze anomale (movimenti, colpi di tosse…)
        val medAmp = median(cycles.map { it.amplitude })
        val checked = cycles.map { c ->
            val ok = c.ti >= cfg.minPhase && c.te >= cfg.minPhase &&
                c.tp1 >= 0 && c.tp2 >= 0 &&
                c.ttot in cfg.minCycle..cfg.maxCycle &&
                c.amplitude >= 0.3 * medAmp && c.amplitude <= 3.0 * medAmp
            if (ok) c else c.copy(valid = false)
        }
        return flow to checked
    }

    /**
     * Tempo in cui |flusso| attraversa la soglia tra il campione "out" (sopra soglia) e il campione
     * "inside" (sotto soglia), con interpolazione lineare.
     */
    private fun edgeTime(t: DoubleArray, flow: DoubleArray, out: Int, inside: Int, thr: Double): Double {
        if (out < 0 || out >= t.size) return t[inside]
        val fo = abs(flow[out])
        val fi = abs(flow[inside])
        if (fo <= thr || fo == fi) return t[inside]
        val u = ((fo - thr) / (fo - fi)).coerceIn(0.0, 1.0)
        return t[out] + u * (t[inside] - t[out])
    }

    fun summarize(cycles: List<Cycle>): Summary? {
        val v = cycles.filter { it.valid }
        if (v.size < 2) return null
        val ttot = Stat.of(v.map { it.ttot })
        return Summary(
            rr = 60.0 / ttot.median,
            ti = Stat.of(v.map { it.ti }),
            tp1 = Stat.of(v.map { it.tp1 }),
            te = Stat.of(v.map { it.te }),
            tp2 = Stat.of(v.map { it.tp2 }),
            ttot = ttot,
            ieRatio = Stat.of(v.map { it.te / it.ti }),
            duty = Stat.of(v.map { it.ti / it.ttot }),
            amplitude = Stat.of(v.map { it.amplitude }),
            pauseInFraction = v.count { it.tp1 >= 0.2 }.toDouble() / v.size,
            pauseOutFraction = v.count { it.tp2 >= 0.2 }.toDouble() / v.size,
            validCycles = v.size,
            totalCycles = cycles.size
        )
    }

    /**
     * Direzione 3D del movimento durante un respiro profondo di calibrazione:
     * differenza tra il punto di massima escursione nella finestra del respiro e la media a riposo.
     * Restituisce null se l'escursione è troppo piccola per essere affidabile.
     */
    fun deepBreathDirection(
        t: DoubleArray, ax: DoubleArray, ay: DoubleArray, az: DoubleArray,
        restFrom: Double, restTo: Double, breathFrom: Double, breathTo: Double,
        fs: Double = 25.0
    ): DoubleArray? {
        if (t.size < 20) return null
        val grid = uniformGrid(t[0], t[t.size - 1], fs)
        val lp = Biquad.lowPass(fs, 1.0)
        val f = arrayOf(ax, ay, az).map { filtfilt(lp, resample(t, it, grid), (5 * fs).toInt()) }
        val rest = DoubleArray(3)
        var nr = 0
        for (k in grid.indices) if (grid[k] in restFrom..restTo) {
            for (i in 0 until 3) rest[i] += f[i][k]
            nr++
        }
        if (nr == 0) return null
        for (i in 0 until 3) rest[i] = rest[i] / nr
        var best = -1.0
        var dir: DoubleArray? = null
        for (k in grid.indices) if (grid[k] in breathFrom..breathTo) {
            val d = DoubleArray(3) { f[it][k] - rest[it] }
            val m = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            if (m > best) { best = m; dir = d }
        }
        // sotto ~0,02 m/s² (circa 0,1° di inclinazione) non c'è un movimento riconoscibile
        if (best < 0.02 || dir == null) return null
        return DoubleArray(3) { dir!![it] / best }
    }
}
