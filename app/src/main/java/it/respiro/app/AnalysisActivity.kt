package it.respiro.app

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import it.respiro.app.core.Analysis
import it.respiro.app.core.BreathAnalyzer
import it.respiro.app.core.OrientationSource
import it.respiro.app.core.Stat
import it.respiro.app.core.Summary
import java.io.File

/**
 * Analisi iniziale: registra il respiro abituale della persona, senza chiederle nulla,
 * e ne ricava i valori di partenza per il biofeedback.
 *
 * 1. Ambientamento (30 s, non conteggiati): la persona si sistema e respira come sempre.
 * 2. Misura (durata scelta nelle impostazioni).
 * 3. Solo se dal respiro non si capisce con sicurezza quando si inspira: un respiro profondo finale.
 */
class AnalysisActivity : Activity() {
    private enum class State { IDLE, SETTLE, MEASURE, CHECK, DONE }

    private lateinit var store: Store
    private lateinit var rec: Recorder
    private lateinit var sound: SoundEngine
    private lateinit var speaker: Speaker
    private lateinit var check: DeepBreathCheck

    private lateinit var startBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var status: TextView
    private lateinit var live: TextView
    private lateinit var chart: BreathChartView
    private lateinit var report: TextView

    private var state = State.IDLE
    private var measureFrom = SETTLE_SEC
    private var measureTo = SETTLE_SEC
    private var duration = 120.0
    private var lastSummary: Summary? = null
    private var lastOrientation = ""

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            step()
            if (active()) handler.postDelayed(this, 1000)
        }
    }

    private fun active() = state == State.SETTLE || state == State.MEASURE || state == State.CHECK

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        title = "Analisi del respiro"
        store = Store(this)
        rec = Recorder(this)
        sound = SoundEngine().apply { guideEnabled = false }
        speaker = Speaker(this).apply { enabled = store.voice }
        check = DeepBreathCheck(speaker, sound)

        val minutes = (SETTLE_SEC + store.analysisSeconds) / 60.0
        val col = column()
        col.addView(label("Come fare", 18f, true))
        col.addView(label(
            "1. Sdraiati sulla schiena.\n" +
                "2. Appoggia il telefono sull'addome, sopra l'ombelico.\n" +
                "3. Premi Avvia.\n" +
                "4. Respira come fai sempre. Non devi cambiare niente.\n\n" +
                "Dura circa ${fmt(minutes, 1)} minuti. Un suono ti dirà quando è finita.", 16f
        ))
        startBtn = button("Avvia") { if (active()) finishMeasure(false) else begin() }
        col.addView(startBtn)
        status = label("", 16f)
        col.addView(status)
        chart = BreathChartView(this)
        col.addView(chart)
        col.addView(label(
            "Colori: azzurro inspirazione, giallo pausa dopo l'inspirazione, verde espirazione, " +
                "lilla pausa dopo l'espirazione, grigio respiro scartato.", 12f
        ))
        live = label("", 15f)
        col.addView(live)
        report = label("", 14f).apply { typeface = android.graphics.Typeface.MONOSPACE }
        col.addView(report)
        saveBtn = button("Usa questi valori come partenza") { save() }.apply { visibility = View.GONE }
        col.addView(saveBtn)
        setContentView(ScrollView(this).apply { addView(col) })

        if (!rec.available) {
            status.text = "Questo telefono non ha l'accelerometro."
            startBtn.isEnabled = false
        }
    }

    private fun begin() {
        duration = store.analysisSeconds.toDouble()
        lastSummary = null
        check.reset()
        saveBtn.visibility = View.GONE
        report.text = ""
        live.text = ""
        rec.start()
        sound.start()
        state = State.SETTLE
        startBtn.text = "Interrompi"
        status.text = "Mettiti comodo e respira come sempre."
        speaker.say("Mettiti comodo e respira come sempre.")
        handler.post(tick)
    }

    private fun step() {
        val t = rec.now()
        when (state) {
            State.SETTLE -> {
                status.text = "Mettiti comodo e respira come sempre."
                if (t >= SETTLE_SEC) {
                    state = State.MEASURE
                    measureFrom = t
                }
            }
            State.MEASURE -> {
                val el = t - measureFrom
                val rem = (duration - el).coerceAtLeast(0.0).toInt()
                status.text = "Misura in corso. Mancano %d:%02d".format(rem / 60, rem % 60)
                val a = analyze(maxOf(measureFrom, t - 90), null)
                if (a != null) {
                    chart.setData(a.t, a.signal, a.cycles)
                    live.text = a.summary?.let { liveText(it) } ?: ""
                }
                if (el >= duration) endOfMeasure(t)
            }
            State.CHECK -> {
                status.text = check.message
                if (check.update(t, rec)) finishMeasure(true)
            }
            else -> {}
        }
    }

    /** Fine della misura: se il verso dell'inspirazione è incerto chiede un respiro profondo, altrimenti chiude. */
    private fun endOfMeasure(t: Double) {
        measureTo = t
        state = State.CHECK // da qui in poi l'analisi usa solo i dati fino a measureTo
        val a = analyze(measureFrom, null)
        if (a != null && a.summary != null && !a.orientation.confident) {
            check.begin(t)
            status.text = check.message
        } else {
            finishMeasure(true)
        }
    }

    private fun analyze(from: Double, inspDir: DoubleArray?): Analysis? {
        val to = if (state == State.MEASURE) Double.MAX_VALUE else measureTo
        val s = rec.snapshot(from, to)
        return BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, inspDir)
    }

    private fun liveText(s: Summary) =
        "Frequenza ${fmt(s.rr)} atti/min\n" +
            "Ti ${fmt(s.ti.median, 2)} s · Tp1 ${fmt(s.tp1.median, 2)} s · " +
            "Te ${fmt(s.te.median, 2)} s · Tp2 ${fmt(s.tp2.median, 2)} s"

    private fun finishMeasure(complete: Boolean) {
        handler.removeCallbacks(tick)
        val prev = state
        if (prev == State.MEASURE) measureTo = rec.now()
        state = State.DONE
        rec.stop()
        startBtn.text = "Ripeti"
        if (prev == State.SETTLE) {
            status.text = "Interrotta prima dell'inizio della misura."
            sound.stop()
            return
        }
        sound.bell()
        speaker.say(if (complete) "Finito. Grazie." else "Misura interrotta.")
        handler.postDelayed({ sound.stop() }, 3000)

        val a = analyze(measureFrom, if (prev == State.CHECK) check.inspDir else null)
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
        if (a == null || s == null) {
            status.text = "Non ho riconosciuto abbastanza respiri. Controlla che il telefono sia ben appoggiato e riprova."
            live.text = ""
            return
        }
        lastOrientation = when {
            a.orientation.source == OrientationSource.DEEP_BREATH && a.orientation.confident -> "respiro profondo finale"
            a.orientation.confident -> "respiro spontaneo"
            else -> "incerto"
        }
        status.text = "Misura completata."
        live.text = liveText(s)
        report.text = reportText(s, a) + "\n\nFile salvati in ${dir.absolutePath}"
        saveBtn.visibility = View.VISIBLE
        if (s.validCycles >= 5 && s.quality >= 0.6) {
            save()
        } else {
            saveBtn.text = "Usa comunque questi valori come partenza"
            report.append("\n\nAttenzione: solo ${s.validCycles} respiri validi. I valori potrebbero non essere affidabili.")
        }
    }

    private fun save() {
        val s = lastSummary ?: return
        store.baseline = Baseline.from(s, lastOrientation)
        saveBtn.visibility = View.GONE
        report.append("\n\n✓ Salvati come valori di partenza per il biofeedback.")
    }

    private fun row(name: String, st: Stat, d: Int = 2) =
        "%-6s %7s %7s %7s %6s%%\n".format(
            name, fmt(st.median, d), fmt(st.q1, d) + "–", fmt(st.q3, d), fmt(st.cv * 100, 0)
        )

    private fun reportText(s: Summary, a: Analysis): String {
        val sb = StringBuilder()
        sb.append("VALORI DI PARTENZA\n")
        sb.append("Frequenza respiratoria: ${fmt(s.rr)} atti/min\n")
        sb.append("Durata del ciclo:       ${fmt(s.ttot.median, 2)} s (variabilità ${fmt(s.ttot.cv * 100, 0)}%)\n")
        sb.append("Rapporto I:E:           1 : ${fmt(s.ieRatio.median, 2)}\n")
        sb.append("Ti/Ttot:                ${fmt(s.duty.median * 100, 0)}%\n")
        sb.append("Respiri validi:         ${s.validCycles} su ${s.totalCycles}\n\n")
        sb.append("fase   mediana  interv. interq.  CV\n")
        sb.append(row("Ti", s.ti))
        sb.append(row("Tp1", s.tp1))
        sb.append(row("Te", s.te))
        sb.append(row("Tp2", s.tp2))
        sb.append(row("Ttot", s.ttot))
        sb.append("\nPausa dopo l'inspirazione (≥0,2 s) nel ${fmt(s.pauseInFraction * 100, 0)}% dei respiri\n")
        sb.append("Pausa dopo l'espirazione (≥0,2 s) nel ${fmt(s.pauseOutFraction * 100, 0)}% dei respiri\n")
        sb.append("\nInizio dell'inspirazione riconosciuto da: $lastOrientation")
        if (!a.orientation.confident) {
            sb.append("\nLa frequenza è affidabile. Inspirazione ed espirazione, e le due pause, potrebbero essere scambiate.")
        }
        return sb.toString()
    }

    override fun onPause() {
        super.onPause()
        if (active()) finishMeasure(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        rec.stop()
        sound.stop()
        speaker.shutdown()
    }

    companion object {
        const val SETTLE_SEC = 30.0
    }
}
