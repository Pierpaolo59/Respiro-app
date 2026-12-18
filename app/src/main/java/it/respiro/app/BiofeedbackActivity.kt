package it.respiro.app

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.net.Uri
import android.widget.LinearLayout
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
    private enum class State { IDLE, SETTLE, RUN, DONE }

    private lateinit var store: Store
    private lateinit var baseline: Baseline
    private lateinit var rec: Recorder
    private lateinit var sound: SoundEngine
    private lateinit var speaker: Speaker
    private var reward: Reward? = null

    private lateinit var howTo: View
    private lateinit var startBtn: Button
    private lateinit var pacerView: PacerView
    private lateinit var status: TextView
    private lateinit var values: View
    private lateinit var guideValue: TextView
    private lateinit var yourValue: TextView
    private lateinit var info: TextView
    private lateinit var chart: BreathChartView
    private lateinit var legend: View
    private lateinit var report: TextView
    private lateinit var homeBtn: Button

    private var state = State.IDLE
    private var pacer: Pacer? = null
    private var coach: Coach? = null
    private var startRr = 0.0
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
            if (state == State.SETTLE || state == State.RUN) handler.postDelayed(this, 33)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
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

        val col = screen()
        col.addView(heading("Biofeedback"))
        howTo = card().apply {
            addView(label("Come fare", 18f, true))
            addView(label(
                "1. Sdraiati e appoggia il telefono sull'addome, come nella prova.\n" +
                    "2. Premi Avvia.\n" +
                    "3. Segui il suono: quando sale inspiri, quando scende espiri. " +
                    "Quando resta fermo, fai una pausa.", 16f
            ))
            addView(muted(
                "La guida parte dal tuo respiro (${fmt(b.rr)} atti/min, prova del ${dateText(b.date)}) " +
                    "e rallenta poco alla volta fino a ${fmt(minOf(store.finalRr, b.rr))} atti/min. " +
                    "Quando ci riesci senti la musica. Dura ${store.sessionMinutes} minuti.", 14f
            ))
        }
        col.addView(howTo)
        startBtn = button("Avvia") { if (state == State.SETTLE || state == State.RUN) end(false) else begin() }
        col.addView(startBtn)
        pacerView = PacerView(this)
        col.addView(pacerView)
        status = label("", 16f).apply { typeface = Fonts.light; gravity = android.view.Gravity.CENTER }
        col.addView(status)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (g, gv) = bigValue("guida, atti/min")
        val (y, yv) = bigValue("tu, atti/min")
        row.addView(g); row.addView(y)
        guideValue = gv; yourValue = yv
        values = card().apply { addView(row); visibility = View.GONE }
        col.addView(values)
        info = muted("", 14f).apply { gravity = android.view.Gravity.CENTER }
        col.addView(info)
        chart = BreathChartView(this).apply { windowSec = 40.0; heightRatio = 0.55 }
        col.addView(chart)
        legend = muted("Linea bianca: il tuo respiro · tratteggio: la guida", 12f)
        col.addView(legend)
        report = label("", 15f)
        col.addView(report)
        homeBtn = button("Torna alla pagina iniziale", primary = false) { finish() }
        col.addView(homeBtn)
        pacerView.set(null, "Premi Avvia")
        if (!rec.available) {
            status.text = "Questo telefono non ha l'accelerometro."
            startBtn.isEnabled = false
        }
    }

    private fun makeReward(): Reward {
        if (store.rewardMode == "file" && store.rewardUri.isNotEmpty()) {
            val f = FileReward(this, Uri.parse(store.rewardUri))
            if (f.ok) return f
            f.release()
            Toast.makeText(this, "Non riesco ad aprire il brano scelto: uso gli archi.", Toast.LENGTH_LONG).show()
        }
        return StringsReward(sound)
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
        reward?.release()
        reward = makeReward()
        rec.start()
        sound.start()
        state = State.SETTLE
        howTo.visibility = View.GONE
        homeBtn.visibility = View.GONE
        values.visibility = View.VISIBLE
        guideValue.text = "–"; yourValue.text = "–"
        speaker.say(Prompt.SETTLE)
        startBtn.text = "Termina"
        handler.post(frame)
    }

    /**
     * Frequenza di partenza: quella della prova, ma mai più veloce del respiro di adesso.
     * Durante l'ambientamento l'app ascolta il respiro: se oggi è già più lento della prova,
     * la guida parte da lì.
     */
    private fun chooseStartRr(): Double {
        val s = rec.snapshot()
        val now = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az)?.summary
        val rr = now?.takeIf { it.validCycles >= 2 }?.rr
        return if (rr != null && rr < baseline.rr) rr else baseline.rr
    }

    private fun onFrame() {
        val t = rec.now()
        val sec = t.toInt()
        when (state) {
            State.SETTLE -> {
                if (t >= SETTLE_SEC) {
                    startRr = chooseStartRr()
                    val finalRr = minOf(store.finalRr, startRr)
                    pacer = Pacer(baseline.pattern(), startRr).also { it.start(t) }
                    coach = Coach(
                        CoachConfig(baselineRr = startRr, startRr = startRr, finalRr = finalRr, step = store.stepRr)
                    ).also { it.start(t) }
                    state = State.RUN
                    runFrom = t
                    lastEnd = t
                    speaker.say(Prompt.FOLLOW)
                }
                val rem = (SETTLE_SEC - t).coerceAtLeast(0.0).toInt()
                status.text = "Mettiti comodo e respira come sempre."
                pacerView.set(null, "La guida parte tra $rem s")
            }
            State.RUN -> {
                val p = pacer!!
                val st = p.state(t)
                sound.setGuide(true, st.level, st.phase == Phase.INHALE || st.phase == Phase.EXHALE)
                pacerView.set(st, "un respiro ogni ${fmt(st.pattern.ttot, 1)} s")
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
        // il verso dell'inspirazione si ricava dalla guida che la persona sta seguendo
        val gT = guideT.data.copyOf(guideT.size)
        val gL = guideL.data.copyOf(guideL.size)
        val a = BreathAnalyzer.analyze(s.t, s.ax, s.ay, s.az, guideT = gT, guideLevel = gL)
        if (a != null) {
            lastCycles = a.cycles
            // respiri appena conclusi; gli ultimi 1,5 s non sono ancora stabili
            for (cy in a.cycles) {
                if (!cy.valid || cy.onset < runFrom - 1 || cy.end <= lastEnd + 0.3 || cy.end > t - 1.5) continue
                lastEnd = cy.end
                breaths.add(cy)
                for (ev in c.onBreath(cy.ttot, cy.end)) when (ev.type) {
                    CoachEventType.ON_TARGET -> reward?.onTarget(ev.value.toInt())
                    CoachEventType.REDUCTION -> reward?.reduction()
                    CoachEventType.LEVEL_UP -> {
                        pacer!!.setRate(ev.value)
                        reward?.levelUp()
                        speaker.say(Prompt.SLOWER)
                    }
                    CoachEventType.FINAL_REACHED -> speaker.say(Prompt.GOAL)
                    CoachEventType.EASE -> {
                        pacer!!.setRate(ev.value)
                        speaker.say(Prompt.EASE)
                    }
                }
            }
            chart.setData(a.t, a.signal, a.cycles)
            chart.setGuide(gT, gL)
        }
        val rem = (sessionSec - el).coerceAtLeast(0.0).toInt()
        status.text = "Tempo rimanente %d:%02d".format(rem / 60, rem % 60)
        val meas = c.rollingRr
        guideValue.text = fmt(c.level)
        yourValue.text = if (meas.isNaN()) "–" else fmt(meas)
        info.text = "Respiri a ritmo: ${c.onTargetCount} su ${c.breaths}"
        if (el >= sessionSec) end(true)
    }


    private fun end(complete: Boolean) {
        handler.removeCallbacks(frame)
        val wasRunning = state == State.RUN
        state = State.DONE
        rec.stop()
        sound.setGuide(false, 0.0, false)
        startBtn.text = "Nuova sessione"
        homeBtn.visibility = View.VISIBLE
        howTo.visibility = View.VISIBLE
        pacerView.set(null, "Sessione terminata")
        if (!wasRunning) {
            sound.stop()
            reward?.release(); reward = null
            status.text = "Sessione interrotta prima di iniziare."
            return
        }
        sound.bell()
        speaker.say(if (complete) Prompt.SESSION_DONE else Prompt.STOPPED)
        handler.postDelayed({ sound.stop(); reward?.release(); reward = null }, 6000)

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
            .put("startRr", startRr)
            .put("lowestGuideRr", c.lowestLevel)
            .put("endRr", if (endRr.isNaN()) JSONObject.NULL else endRr)
            .put("bestRr", c.best)
            .put("breaths", c.breaths)
            .put("onTargetPct", onPct)
        store.addSession(o)

        report.text = "RISULTATO DELLA SESSIONE\n" +
            "Durata: ${fmt(dur / 60)} min, respiri misurati: ${c.breaths}\n" +
            "Frequenza di partenza della guida: ${fmt(startRr)} atti/min (prova: ${fmt(baseline.rr)})\n" +
            "Guida più lenta raggiunta: ${fmt(c.lowestLevel)} atti/min\n" +
            "Tua frequenza negli ultimi 2 minuti: ${if (endRr.isNaN()) "–" else fmt(endRr)} atti/min\n" +
            "Respiri a ritmo con la guida: ${fmt(onPct, 0)}%\n\n" +
            "File salvati in ${dir.absolutePath}"
    }

    override fun onPause() {
        super.onPause()
        if (state == State.SETTLE || state == State.RUN) end(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::rec.isInitialized) return
        handler.removeCallbacksAndMessages(null)
        rec.stop()
        sound.stop()
        reward?.release()
        speaker.shutdown()
    }

    companion object {
        const val SETTLE_SEC = 30.0
    }
}
