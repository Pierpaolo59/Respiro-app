package it.respiro.app.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Filtro biquadratico (forma diretta II trasposta), coefficienti RBJ. */
class Biquad(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double
) {
    fun run(x: DoubleArray): DoubleArray {
        val y = DoubleArray(x.size)
        if (x.isEmpty()) return y
        // stato iniziale a regime per un ingresso costante pari a x[0]
        val dc = (b0 + b1 + b2) / (1 + a1 + a2)
        val y0 = dc * x[0]
        var z2 = b2 * x[0] - a2 * y0
        var z1 = b1 * x[0] - a1 * y0 + z2
        for (i in x.indices) {
            val v = x[i]
            val out = b0 * v + z1
            z1 = b1 * v - a1 * out + z2
            z2 = b2 * v - a2 * out
            y[i] = out
        }
        return y
    }

    companion object {
        private val Q = 1 / sqrt(2.0) // Butterworth

        fun lowPass(fs: Double, fc: Double): Biquad {
            val w = 2 * PI * fc / fs
            val c = cos(w)
            val al = sin(w) / (2 * Q)
            val a0 = 1 + al
            return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
        }

        fun highPass(fs: Double, fc: Double): Biquad {
            val w = 2 * PI * fc / fs
            val c = cos(w)
            val al = sin(w) / (2 * Q)
            val a0 = 1 + al
            return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
        }
    }
}

/** Filtraggio avanti-indietro (fase nulla) con estensione per riflessione dispari ai bordi. */
fun filtfilt(f: Biquad, x: DoubleArray, pad: Int): DoubleArray {
    val n = x.size
    if (n < 3) return x.copyOf()
    val p = min(max(pad, 0), n - 1)
    val ext = DoubleArray(n + 2 * p)
    for (i in 0 until p) ext[i] = 2 * x[0] - x[p - i]
    System.arraycopy(x, 0, ext, p, n)
    for (i in 0 until p) ext[n + p + i] = 2 * x[n - 1] - x[n - 2 - i]
    var y = f.run(ext)
    y.reverse()
    y = f.run(y)
    y.reverse()
    return y.copyOfRange(p, p + n)
}

/** Ricampiona (interpolazione lineare) su una griglia uniforme a frequenza fs. */
fun resample(t: DoubleArray, x: DoubleArray, grid: DoubleArray): DoubleArray {
    val out = DoubleArray(grid.size)
    var j = 0
    for (i in grid.indices) {
        val g = grid[i]
        while (j < t.size - 2 && t[j + 1] < g) j++
        val dt = t[j + 1] - t[j]
        val u = if (dt > 0) ((g - t[j]) / dt).coerceIn(0.0, 1.0) else 0.0
        out[i] = x[j] + u * (x[j + 1] - x[j])
    }
    return out
}

fun uniformGrid(t0: Double, t1: Double, fs: Double): DoubleArray {
    val n = ((t1 - t0) * fs).toInt() + 1
    return DoubleArray(max(n, 0)) { t0 + it / fs }
}

fun quantile(a: DoubleArray, q: Double): Double {
    if (a.isEmpty()) return Double.NaN
    val b = a.sortedArray()
    val pos = q * (b.size - 1)
    val i = pos.toInt().coerceIn(0, b.size - 1)
    val k = min(i + 1, b.size - 1)
    return b[i] + (pos - i) * (b[k] - b[i])
}

fun median(a: List<Double>): Double = quantile(a.toDoubleArray(), 0.5)

/** Primo autovettore (componente principale) di una matrice 3x3 simmetrica. */
fun principalAxis(cov: Array<DoubleArray>): DoubleArray {
    // parte dall'asse con varianza maggiore per evitare vettori iniziali ortogonali
    var best = 0
    for (i in 1..2) if (cov[i][i] > cov[best][best]) best = i
    var v = DoubleArray(3) { if (it == best) 1.0 else 0.3 }
    repeat(200) {
        val w = DoubleArray(3) { r -> cov[r][0] * v[0] + cov[r][1] * v[1] + cov[r][2] * v[2] }
        val nrm = sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2])
        if (nrm == 0.0) return v
        v = DoubleArray(3) { w[it] / nrm }
    }
    return v
}
