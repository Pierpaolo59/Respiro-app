package it.respiro.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import java.io.File

/** Array di double che cresce. */
class DoubleBuf {
    var data = DoubleArray(4096)
        private set
    var size = 0
        private set

    fun add(v: Double) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun clear() { size = 0 }
    operator fun get(i: Int) = data[i]
}

class Snapshot(val t: DoubleArray, val ax: DoubleArray, val ay: DoubleArray, val az: DoubleArray) {
    val size get() = t.size
}

/**
 * Registra l'accelerometro sui tre assi. I tempi sono in secondi dall'avvio della registrazione.
 */
class Recorder(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val lock = Any()
    private val ts = DoubleBuf()
    private val xs = DoubleBuf()
    private val ys = DoubleBuf()
    private val zs = DoubleBuf()
    private var startNs = 0L
    private var offsetNs = Long.MIN_VALUE
    var running = false
        private set

    val available get() = sensor != null

    fun start() {
        val s = sensor ?: return
        synchronized(lock) {
            ts.clear(); xs.clear(); ys.clear(); zs.clear()
            startNs = SystemClock.elapsedRealtimeNanos()
            offsetNs = Long.MIN_VALUE
            running = true
        }
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        sm.unregisterListener(this)
        synchronized(lock) { running = false }
    }

    /** Secondi trascorsi dall'avvio. */
    fun now(): Double = (SystemClock.elapsedRealtimeNanos() - startNs) * 1e-9

    override fun onSensorChanged(e: SensorEvent) {
        synchronized(lock) {
            if (!running) return
            // il timestamp dell'evento non usa sempre lo stesso orologio: lo allineiamo al primo campione
            if (offsetNs == Long.MIN_VALUE) offsetNs = SystemClock.elapsedRealtimeNanos() - e.timestamp
            val t = (e.timestamp + offsetNs - startNs) * 1e-9
            if (ts.size > 0 && t <= ts[ts.size - 1]) return
            ts.add(t)
            xs.add(e.values[0].toDouble())
            ys.add(e.values[1].toDouble())
            zs.add(e.values[2].toDouble())
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    fun snapshot(from: Double = 0.0, to: Double = Double.MAX_VALUE): Snapshot = synchronized(lock) {
        var a = 0
        while (a < ts.size && ts[a] < from) a++
        var b = a
        while (b < ts.size && ts[b] <= to) b++
        Snapshot(
            ts.data.copyOfRange(a, b), xs.data.copyOfRange(a, b),
            ys.data.copyOfRange(a, b), zs.data.copyOfRange(a, b)
        )
    }

    fun sampleCount(): Int = synchronized(lock) { ts.size }

    fun writeCsv(file: File) {
        val s = snapshot()
        file.bufferedWriter().use { w ->
            w.write("tempo_s,ax,ay,az\n")
            for (i in 0 until s.size) {
                w.write("%.4f,%.5f,%.5f,%.5f\n".format(java.util.Locale.US, s.t[i], s.ax[i], s.ay[i], s.az[i]))
            }
        }
    }
}
