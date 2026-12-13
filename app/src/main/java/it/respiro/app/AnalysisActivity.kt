package it.respiro.app

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import it.respiro.app.core.Analysis
import it.respiro.app.core.BreathAnalyzer
import it.respiro.app.core.Stat
import it.respiro.app.core.Summary
import java.io.File

/**
 * Analisi iniziale: registra il respiro spontaneo e ne ricava i valori di partenza
 * (frequenza, durata delle quattro fasi, variabilità) per la sessione di biofeedback.
 */
class AnalysisActivity : Activity() {
    private enum class State { IDLE, CALIB, MEASURE, DONE }

    private lateinit var store: Store
    private lateinit var rec: Recorder
    private lateinit var sound: SoundEngine
    private lateinit var speaker: Speaker
    private lateinit var calib: Calibration

    private lateinit var startBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var status: TextView
    private lateinit var live: TextView
    private lateinit var chart: BreathChartView
    private lateinit var report: TextView

    private var state = State.IDLE
    private var measureFrom = Calibration.END
    private var duration = 120.0
    private var lastSummary: Summary? = null

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            step()
            if (state == State.CALIB || state == State.MEASURE) handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        title = "Analisi del respiro"
        store = Store(this)
        rec = Recorder(this)
        sound = SoundEngine().apply { guideEnabled = false }
        speaker = Speaker(this).apply { enabled = store.voice }
        calib = Calibration(speaker, sound)

        val col = column()
        col.addView(label(
            "Sdraiati sulla schiena e appoggia il telefono sull'addome, poco sopra l'ombelico, " +
                "con lo schermo verso l'alto. Una voce ti guiderà: all'inizio ti chiederà un respiro " +
                "profondo per la calibrazione, poi respira in modo naturale senza controllare il respiro " +
                "per ${store.analysisSeconds / 60.0} minuti. Un suono indica la fine.", 15f
        ))
        startBtn = button("Avvia l'analisi") { if (state == State.CALIB || state == State.MEASURE) finishMeasure(false) else begin() }
        col.addView(startBtn)
        status = label("", 15f)
        col.addView(status)
        chart = BreathChartView(this)
        col.addView(chart)
        col.addView(label("Azzurro: inspirazione · giallo: pausa dopo l'inspirazione · verde: espirazione · lilla: pausa dopo l'espirazione · grigio: ciclo scartato", 12f))
        live = label("", 16f)
        col.addView(live)
        report = label("", 14f).apply { typeface = android.graphics.Typeface.MONOSPACE }
        col.addView(report)
        saveBtn = button("Usa questi valori come partenza") { save() }.apply { visibility = android.view.View.GONE }
        col.addView(saveBtn)
        setContentView(ScrollView(this).apply { addView(col) })

        if (!rec.available) {
            status.text = "Accelerometro non disponibile su questo telefono."
            startBtn.isEnabled = false
        }
    }

    private fun begin() {
        duration = store.analysisSeconds.toDouble()
        lastSummary = null
        saveBtn.visibility = android.view.View.GONE
        report.text = ""
        live.text = ""
        rec.start()
        sound.start()
        calib.begin()
        state = State.CALIB
        startBtn.text = "Interrompi"
        status.text = calib.message()
        handler.post(tick)
    }

    private fun step() {
        val t = rec.now()
        when (state) {
            State.CALIB -> {
                if (calib.update(t, rec)) {
                    state = State.MEASURE
                    measureFrom = t
                    speaker.say("Inizia l'analisi. Respira in modo naturale.")
                }
                status.text = calib.message()
            }
            State.MEASURE -> {
                val el = t - measureFrom
                status.text = "Analisi in corso: ${el.toInt()} di ${duration.toInt()} s " +
                    "(${rec.sampleCount()} campioni)"
                val a = analyze(maxOf(measureFrom, t - 90))
                if (a != null) {
                    chart.setData(a.t, a.signal, a.cycles)
                    live.text = a.summary?.let { liveText(it) } ?: "Servono almeno 2 respiri completi…"
                }
                if (el >= duration) finishMeasure(true)
            }
            else -> {}
        }
    }

    private fun analyze(from: Double): Analysis? {
        val s = rec.snapshot(from)
        return BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, calib.inspDir)
    }

    private fun liveText(s: Summary) =
        "Frequenza ${fmt(s.rr)} atti/min · Ti ${fmt(s.ti.median, 2)} s · Tp1 ${fmt(s.tp1.median, 2)} s · " +
            "Te ${fmt(s.te.median, 2)} s · Tp2 ${fmt(s.tp2.median, 2)} s"

    private fun finishMeasure(complete: Boolean) {
        handler.removeCallbacks(tick)
        val wasMeasuring = state == State.MEASURE
        state = State.DONE
        rec.stop()
        startBtn.text = "Ripeti l'analisi"
        if (!wasMeasuring) {
            status.text = "Analisi interrotta durante la calibrazione."
            sound.stop()
            return
        }
        sound.bell()
        speaker.say(if (complete) "Analisi completata." else "Analisi interrotta.")
        handler.postDelayed({ sound.stop() }, 3000)

        val a = analyze(measureFrom)
        val stamp = store.stamp()
        val dir = store.dir()
        runCatching { rec.writeCsv(File(dir, "analisi_${stamp}_grezzi.csv")) }
        if (a != null) {
            chart.windowSec = minOf(60.0, a.t.last() - a.t.first())
            chart.setData(a.t, a.signal, a.cycles)
            runCatching { store.writeCycles(File(dir, "analisi_${stamp}_cicli.csv"), a.cycles, measureFrom) }
        }
        val s = a?.summary
        lastSummary = s
        if (s == null) {
            status.text = "Non sono stati riconosciuti abbastanza respiri. Controlla la posizione del telefono e riprova."
            live.text = ""
            return
        }
        status.text = "Analisi completata. File salvati in ${dir.absolutePath}"
        live.text = liveText(s)
        report.text = reportText(s, a!!.orientedByCalibration)
        saveBtn.visibility = android.view.View.VISIBLE
        val reliable = s.validCycles >= 5 && s.quality >= 0.6
        if (reliable) {
            save()
        } else {
            saveBtn.text = "Usa comunque questi valori come partenza"
            report.append("\n\nAttenzione: pochi cicli validi (${s.validCycles}); i valori potrebbero non essere affidabili.")
        }
    }

    private fun save() {
        val s = lastSummary ?: return
        store.baseline = Baseline.from(s)
        saveBtn.visibility = android.view.View.GONE
        report.append("\n\n✓ Salvati come valori di partenza per il biofeedback.")
    }

    private fun row(name: String, st: Stat, d: Int = 2) =
        "%-6s %7s %7s %7s %6s%%\n".format(
            name, fmt(st.median, d), fmt(st.q1, d) + "–", fmt(st.q3, d), fmt(st.cv * 100, 0)
        )

    private fun reportText(s: Summary, oriented: Boolean): String {
        val sb = StringBuilder()
        sb.append("VALORI DI PARTENZA\n")
        sb.append("Frequenza respiratoria: ${fmt(s.rr)} atti/min\n")
        sb.append("Durata del ciclo:       ${fmt(s.ttot.median, 2)} s (variabilità ${fmt(s.ttot.cv * 100, 0)}%)\n")
        sb.append("Rapporto I:E:           1 : ${fmt(s.ieRatio.median, 2)}\n")
        sb.append("Ti/Ttot:                ${fmt(s.duty.median * 100, 0)}%\n")
        sb.append("Cicli validi:           ${s.validCycles} su ${s.totalCycles}\n\n")
        sb.append("fase   mediana  interv. interq.  CV\n")
        sb.append(row("Ti", s.ti))
        sb.append(row("Tp1", s.tp1))
        sb.append(row("Te", s.te))
        sb.append(row("Tp2", s.tp2))
        sb.append(row("Ttot", s.ttot))
        sb.append("\nPausa dopo l'inspirazione (≥0,2 s) nel ${fmt(s.pauseInFraction * 100, 0)}% dei cicli\n")
        sb.append("Pausa dopo l'espirazione (≥0,2 s) nel ${fmt(s.pauseOutFraction * 100, 0)}% dei cicli\n")
        if (!oriented) sb.append("\nCalibrazione non riuscita: il verso dell'inspirazione è stato stimato dalla forma del respiro.")
        return sb.toString()
    }

    override fun onPause() {
        super.onPause()
        if (state == State.CALIB || state == State.MEASURE) finishMeasure(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        rec.stop()
        sound.stop()
        speaker.shutdown()
    }
}
