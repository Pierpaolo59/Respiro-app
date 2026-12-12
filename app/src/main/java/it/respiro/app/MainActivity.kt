package it.respiro.app

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.sqrt

class MainActivity : Activity(), SensorEventListener {

    private val lock = Any()
    private val ts = ArrayList<Double>()
    private val xs = ArrayList<Double>()
    private val calib = ArrayList<DoubleArray>()
    private var g0: DoubleArray? = null
    private var t0 = -1.0
    private var running = false

    private lateinit var sm: SensorManager
    private var acc: Sensor? = null
    private lateinit var button: Button
    private lateinit var status: TextView
    private lateinit var result: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sm = getSystemService(SENSOR_SERVICE) as SensorManager
        acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        button = Button(this)
        button.text = "Avvia"
        button.setOnClickListener { toggle() }

        status = TextView(this)
        status.textSize = 15f

        result = TextView(this)
        result.textSize = 18f
        result.setPadding(0, 24, 0, 0)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(40, 40, 40, 40)
        root.addView(button)
        root.addView(status)
        root.addView(result)
        setContentView(root)

        status.text = if (acc == null) {
            "Accelerometro non disponibile su questo telefono."
        } else {
            "Pronto. Appoggia il telefono sull'addome, da sdraiato, poi premi Avvia."
        }
    }

    private fun toggle() {
        val sensor = acc ?: return
        if (running) stopMeasure() else startMeasure(sensor)
    }

    private fun startMeasure(sensor: Sensor) {
        synchronized(lock) {
            ts.clear()
            xs.clear()
            calib.clear()
            g0 = null
            t0 = -1.0
            running = true
        }
        sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        button.text = "Ferma"
        status.text = "Calibrazione: tieni fermo il telefono per 2 secondi…"
        handler.post(tick)
    }

    private fun stopMeasure() {
        sm.unregisterListener(this)
        synchronized(lock) { running = false }
        handler.removeCallbacks(tick)
        button.text = "Avvia"
        status.text = "Misura fermata."
    }

    override fun onPause() {
        super.onPause()
        if (running) stopMeasure()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val t = event.timestamp * 1e-9
        val v = doubleArrayOf(
            event.values[0].toDouble(),
            event.values[1].toDouble(),
            event.values[2].toDouble()
        )
        synchronized(lock) {
            if (!running) return
            if (t0 < 0) t0 = t
            val g = g0
            if (g == null) {
                // calibrazione: direzione della gravità nei primi 2 secondi
                calib.add(v)
                if (t - t0 >= 2.0) {
                    g0 = DoubleArray(3) { i -> calib.map { it[i] }.average() }
                    calib.clear()
                }
                return
            }
            val gm = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
            val proj = (v[0] * g[0] + v[1] * g[1] + v[2] * g[2]) / gm - gm
            ts.add(t)
            xs.add(proj)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun update() {
        val pair = synchronized(lock) {
            if (!running || g0 == null || ts.isEmpty()) {
                null
            } else {
                val tEnd = ts.last()
                while (ts.isNotEmpty() && ts[0] < tEnd - 90) {
                    ts.removeAt(0)
                    xs.removeAt(0)
                }
                val from = ts.indexOfFirst { it >= tEnd - 60 }.coerceAtLeast(0)
                val tt = ts.subList(from, ts.size).toDoubleArray()
                val xx = xs.subList(from, xs.size).toDoubleArray()
                Pair(analyze(tt, xx), "campioni ${ts.size}, durata ${(tEnd - ts[0]).toInt()} s")
            }
        } ?: return

        val sum = pair.first
        status.text = "Misura in corso: ${pair.second}"
        result.text = if (sum == null) {
            "Servono almeno 2 respiri completi (circa 20 secondi)."
        } else {
            "Frequenza: ${"%.1f".format(sum.rr)} atti/min\n" +
                "Inspirazione Ti: ${"%.2f".format(sum.ti)} s\n" +
                "Pausa Tp1: ${"%.2f".format(sum.tp1)} s\n" +
                "Espirazione Te: ${"%.2f".format(sum.te)} s\n" +
                "Pausa Tp2: ${"%.2f".format(sum.tp2)} s\n" +
                "I:E = 1 : ${"%.2f".format(sum.te / sum.ti)}\n" +
                "Cicli validi: ${sum.cycles}"
        }
    }
}
