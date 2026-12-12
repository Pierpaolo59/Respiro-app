package it.respiro.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class Summary(
    val rr: Double,      // atti al minuto
    val ti: Double,      // inspirazione (s)
    val tp1: Double,     // pausa dopo inspirazione (s)
    val te: Double,      // espirazione (s)
    val tp2: Double,     // pausa dopo espirazione (s)
    val cycles: Int
)

fun movAvg(x: DoubleArray, w: Int): DoubleArray {
    val n = x.size
    val h = w / 2
    val pre = DoubleArray(n + 1)
    for (i in 0 until n) pre[i + 1] = pre[i] + x[i]
    return DoubleArray(n) { i ->
        val a = max(0, i - h)
        val b = min(n, i + h + 1)
        (pre[b] - pre[a]) / (b - a)
    }
}

fun median(a: List<Double>): Double {
    val b = a.sorted()
    val m = b.size / 2
    return if (b.size % 2 == 1) b[m] else (b[m - 1] + b[m]) / 2
}

/** t: secondi, x: accelerazione proiettata sulla direzione della gravità. */
fun analyze(t: DoubleArray, x: DoubleArray): Summary? {
    val n = x.size
    if (n < 100 || t[n - 1] <= t[0]) return null
    val fs = (n - 1) / (t[n - 1] - t[0])

    // banda circa 0,12–3 Hz: media breve meno media lunga
    val lo = movAvg(x, max(1, (0.3 * fs).roundToInt()))
    val slow = movAvg(x, max(1, (8 * fs).roundToInt()))
    val s = DoubleArray(n) { lo[it] - slow[it] }

    val d = DoubleArray(n)
    for (i in 1 until n - 1) d[i] = (s[i + 1] - s[i - 1]) * fs / 2
    val dd = d.copyOfRange(1, n - 1)
    val mean = dd.average()
    val sd = sqrt(dd.sumOf { (it - mean) * (it - mean) } / dd.size)
    val thr = 0.15 * sd
    val dist = (1.5 * fs).roundToInt()

    // picchi (P) e valli (V) locali
    val ev = ArrayList<Pair<Int, Char>>()
    for (i in dist until n - dist) {
        var isMax = true
        var isMin = true
        for (k in -dist..dist) {
            if (k == 0) continue
            if (s[i + k] >= s[i]) isMax = false
            if (s[i + k] <= s[i]) isMin = false
            if (!isMax && !isMin) break
        }
        if (isMax) ev.add(i to 'P') else if (isMin) ev.add(i to 'V')
    }

    // inizio e fine del plateau (pendenza bassa) attorno a un estremo
    fun plat(i: Int): IntArray {
        var a = i
        var b = i
        while (a > 0 && i - a < dist && abs(d[a]) < thr) a--
        while (b < n - 1 && b - i < dist && abs(d[b]) < thr) b++
        return intArrayOf(a, b)
    }

    val ti = ArrayList<Double>()
    val tp1 = ArrayList<Double>()
    val te = ArrayList<Double>()
    val tp2 = ArrayList<Double>()
    val tot = ArrayList<Double>()

    for (k in 0 until ev.size - 2) {
        val (a, ka) = ev[k]
        val (b, kb) = ev[k + 1]
        val (c, kc) = ev[k + 2]
        if (ka != 'V' || kb != 'P' || kc != 'V') continue
        val pa = plat(a)
        val pb = plat(b)
        val pc = plat(c)
        val vTi = (pb[0] - pa[1]) / fs
        val vTp1 = (pb[1] - pb[0]) / fs
        val vTe = (pc[0] - pb[1]) / fs
        val vTp2 = (pc[1] - pc[0]) / fs
        if (vTi < 0.3 || vTe < 0.3 || vTp1 < 0 || vTp2 < 0) continue
        ti.add(vTi)
        tp1.add(vTp1)
        te.add(vTe)
        tp2.add(vTp2)
        tot.add(vTi + vTp1 + vTe + vTp2)
    }

    if (tot.size < 2) return null
    val ttot = median(tot)
    return Summary(60.0 / ttot, median(ti), median(tp1), median(te), median(tp2), tot.size)
}
