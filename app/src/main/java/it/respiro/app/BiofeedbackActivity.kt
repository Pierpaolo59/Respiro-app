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
import android.widget.Toast
import it.respiro.app.core.BreathAnalyzer
import it.respiro.app.core.Coach
import it.respiro.app.core.CoachConfig
import it.respiro.app.core.CoachEventType
import it.respiro.app.core.Cycle
import it.respiro.app.core.Pacer
import it.respiro.app.core.Phase
import it.respiro.app.core.median
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Sessione di biofeedback: una guida (cerchio + tono) parte dal respiro misurato nell'analisi
 * iniziale e rallenta gradualmente. Ogni respiro viene misurato con l'accelerometro; quando
 * l'utente segue la guida e la sua frequenza scende, un suono piacevole lo premia.
 */
class BiofeedbackActivity : Activity() {
    private enum class State { IDLE, CALIB, RUN, DONE }

    private lateinit var store: Store
    private lateinit var baseline: Baseline
    private lateinit var rec: Recorder
    private lateinit var sound: SoundEngine
    private lateinit var speaker: Speaker
    private lateinit var calib: Calibration

    private lateinit var startBtn: Button
    private lateinit var pacerView: PacerView
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var chart: BreathChartView
    private lateinit var report: TextView

    private var state = State.IDLE
    private var pacer: Pacer? = null
    private var coach: Coach? = null
    private var runFrom = 0.0
    private var sessionSec = 600.0
    private var lastEnd = 0.0
    private var lastSecond = -1
    private val breaths = ArrayList<Cycle>()
    private val guideT = DoubleBuf()
    private val guideL = DoubleBuf()
    private var lastGuideSample = -1.0
    private var lastCycles: List<Cycle> = emptyList()

    private val handler = Handler(Looper.getMainLooper())
    private val frame = object : Runnable {
        override fun run() {
            onFrame()
            if (state == State.CALIB || state == State.RUN) handler.postDelayed(this, 33)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        title = "Biofeedback"
        store = Store(this)
        val b = store.baseline
        if (b == null) {
            Toast.makeText(this, "Prima esegui l'analisi iniziale.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        baseline = b
        rec = Recorder(this)
        sound = SoundEngine().apply { guideEnabled = store.guideTone }
        speaker = Speaker(this).apply { enabled = store.voice }
        calib = Calibration(speaker, sound)

        val col = column()
        col.addView(label(
            "Partenza: ${fmt(b.rr)} atti/min (Ti ${fmt(b.ti, 1)} s, pausa ${fmt(b.tp1, 1)} s, " +
                "Te ${fmt(b.te, 1)} s, pausa ${fmt(b.tp2, 1)} s). Obiettivo: ${fmt(store.finalRr)} atti/min, " +
                "riducendo di ${fmt(store.stepRr, 2)} alla volta. Durata ${store.sessionMinutes} min.\n" +
                "Il tono sale mentre inspiri, resta fermo e più piano nelle pause, scende mentre espiri. " +
                "Quando il tuo respiro rallenta senti un suono di premio.", 14f
        ))
        startBtn = button("Avvia la sessione") { if (state == State.CALIB || state == State.RUN) end(false) else begin() }
        col.addView(startBtn)
        pacerView = PacerView(this)
        col.addView(pacerView)
        status = label("", 15f)
        col.addView(status)
        info = label("", 16f, true)
        col.addView(info)
        chart = BreathChartView(this).apply { windowSec = 40.0 }
        col.addView(chart)
        col.addView(label("Linea continua: il tuo respiro · tratteggio: la guida", 12f))
        report = label("", 15f)
        col.addView(report)
        setContentView(ScrollView(this).apply { addView(col) })
        pacerView.set(null, "Premi Avvia")
        if (!rec.available) {
            status.text = "Accelerometro non disponibile su questo telefono."
            startBtn.isEnabled = false
        }
    }

    private fun begin() {
        sessionSec = store.sessionMinutes * 60.0
        breaths.clear()
        guideT.clear(); guideL.clear()
        lastGuideSample = -1.0
        lastEnd = 0.0
        lastSecond = -1
        report.text = ""
        info.text = ""
        val startRr = baseline.rr
        val finalRr = minOf(store.finalRr, startRr)
        pacer = Pacer(baseline.pattern(), startRr)
        coach = Coach(CoachConfig(baselineRr = baseline.rr, startRr = startRr, finalRr = finalRr, step = store.stepRr))
        rec.start()
        sound.start()
        calib.begin()
        state = State.CALIB
        startBtn.text = "Termina"
        handler.post(frame)
    }

    private fun onFrame() {
        val t = rec.now()
        val sec = t.toInt()
        when (state) {
            State.CALIB -> {
                if (sec != lastSecond) {
                    lastSecond = sec
                    if (calib.update(t, rec)) {
                        state = State.RUN
                        runFrom = t
                        lastEnd = t
                        pacer!!.start(t)
                        coach!!.start(t)
                        speaker.say("Segui il suono. Sale mentre inspiri, scende mentre espiri.")
                    }
                }
                status.text = calib.message()
                pacerView.set(null, "Calibrazione")
            }
            State.RUN -> {
                val p = pacer!!
                val st = p.state(t)
                sound.setGuide(true, st.level, st.phase == Phase.INHALE || st.phase == Phase.EXHALE)
                pacerView.set(st, "guida ${fmt(st.rr)} atti/min")
                if (t - lastGuideSample >= 0.1) {
                    lastGuideSample = t
                    guideT.add(t); guideL.add(st.level)
                }
                if (sec != lastSecond) {
                    lastSecond = sec
                    everySecond(t)
                }
            }
            else -> {}
        }
    }

    private fun everySecond(t: Double) {
        val c = coach!!
        val el = t - runFrom
        val s = rec.snapshot(maxOf(0.0, t - 60))
        val a = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, calib.inspDir)
        if (a != null) {
            lastCycles = a.cycles
            // respiri appena conclusi; gli ultimi 1,5 s non sono ancora stabili
            for (cy in a.cycles) {
                if (!cy.valid || cy.onset < runFrom - 1 || cy.end <= lastEnd + 0.3 || cy.end > t - 1.5) continue
                lastEnd = cy.end
                breaths.add(cy)
                for (ev in c.onBreath(cy.ttot, cy.end)) when (ev.type) {
                    CoachEventType.ON_TARGET -> sound.breathNote(ev.value.toInt())
                    CoachEventType.REDUCTION -> sound.reduction()
                    CoachEventType.LEVEL_UP -> {
                        pacer!!.setRate(ev.value)
                        sound.levelUp()
                        speaker.say("Molto bene. Rallentiamo a ${speakRr(ev.value)} respiri al minuto.")
                    }
                    CoachEventType.FINAL_REACHED -> speaker.say("Hai raggiunto l'obiettivo. Mantieni questo ritmo.")
                    CoachEventType.EASE -> {
                        pacer!!.setRate(ev.value)
                        speaker.say("Nessun problema, torniamo a ${speakRr(ev.value)} respiri al minuto.")
                    }
                }
            }
            chart.setData(a.t, a.signal, a.cycles)
            chart.setGuide(guideT.data.copyOf(guideT.size), guideL.data.copyOf(guideL.size))
        }
        val rem = (sessionSec - el).coerceAtLeast(0.0).toInt()
        status.text = "Tempo rimanente %d:%02d".format(rem / 60, rem % 60)
        val meas = c.rollingRr
        info.text = "Guida: ${fmt(c.level)} atti/min · Tu: ${if (meas.isNaN()) "–" else fmt(meas)} atti/min\n" +
            "Respiri a ritmo: ${c.onTargetCount} su ${c.breaths} · serie attuale ${c.streak}"
        if (el >= sessionSec) end(true)
    }

    private fun speakRr(v: Double): String {
        val whole = Math.floor(v).toInt()
        val frac = v - whole
        return when {
            frac < 0.01 -> "$whole"
            kotlin.math.abs(frac - 0.5) < 0.01 -> "$whole e mezzo"
            else -> fmt(v, 2)
        }
    }

    private fun end(complete: Boolean) {
        handler.removeCallbacks(frame)
        val wasRunning = state == State.RUN
        state = State.DONE
        rec.stop()
        sound.setGuide(false, 0.0, false)
        startBtn.text = "Nuova sessione"
        pacerView.set(null, "Sessione terminata")
        if (!wasRunning) {
            sound.stop()
            status.text = "Sessione interrotta durante la calibrazione."
            return
        }
        sound.bell()
        speaker.say(if (complete) "Sessione completata. Ottimo lavoro." else "Sessione terminata.")
        handler.postDelayed({ sound.stop() }, 3000)

        val c = coach!!
        val stamp = store.stamp()
        val dir = store.dir()
        runCatching { rec.writeCsv(File(dir, "biofeedback_${stamp}_grezzi.csv")) }
        runCatching { store.writeCycles(File(dir, "biofeedback_${stamp}_cicli.csv"), breaths, runFrom) }
        runCatching {
            File(dir, "biofeedback_${stamp}_guida.csv").bufferedWriter().use { w ->
                w.write("tempo_s,livello_guida\n")
                for (i in 0 until guideT.size) w.write("%.2f,%.3f\n".format(Locale.US, guideT[i] - runFrom, guideL[i]))
            }
        }

        val dur = rec.now() - runFrom
        val tail = breaths.filter { it.end >= breaths.lastOrNull()?.end?.minus(120) ?: 0.0 }
        val endRr = if (tail.size >= 2) 60.0 / median(tail.map { it.ttot }) else Double.NaN
        val onPct = if (c.breaths > 0) 100.0 * c.onTargetCount / c.breaths else 0.0
        val o = JSONObject()
            .put("date", System.currentTimeMillis())
            .put("minutes", dur / 60)
            .put("baselineRr", baseline.rr)
            .put("lowestGuideRr", c.lowestLevel)
            .put("endRr", if (endRr.isNaN()) JSONObject.NULL else endRr)
            .put("bestRr", c.best)
            .put("breaths", c.breaths)
            .put("onTargetPct", onPct)
        store.addSession(o)

        report.text = "RISULTATO DELLA SESSIONE\n" +
            "Durata: ${fmt(dur / 60)} min, respiri misurati: ${c.breaths}\n" +
            "Frequenza di partenza: ${fmt(baseline.rr)} atti/min\n" +
            "Guida più lenta raggiunta: ${fmt(c.lowestLevel)} atti/min\n" +
            "Tua frequenza negli ultimi 2 minuti: ${if (endRr.isNaN()) "–" else fmt(endRr)} atti/min\n" +
            "Respiri a ritmo con la guida: ${fmt(onPct, 0)}%\n\n" +
            "File salvati in ${dir.absolutePath}"
    }

    override fun onPause() {
        super.onPause()
        if (state == State.CALIB || state == State.RUN) end(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::rec.isInitialized) return
        handler.removeCallbacksAndMessages(null)
        rec.stop()
        sound.stop()
        speaker.shutdown()
    }
}
