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
    private lateinit var startInfo: TextView
    private lateinit var lastTestBtn: Button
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
    private lateinit var resultCard: LinearLayout
    private lateinit var resultText: TextView
    private lateinit var resultChart: LineChartView
    private lateinit var detailsBtn: Button
    private val traceMin = DoubleBuf()   // minuto della sessione
    private val traceRr = DoubleBuf()    // frequenza di quel respiro
    private val traceGuide = DoubleBuf() // frequenza della guida in quel momento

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
    // frasi dette una volta sola per sessione e testi per lo schermo grande
    private var explained = false
    private var halfSaid = false
    private var lastMinuteSaid = false
    private var liveStatus = ""
    private var liveYou = ""
    private var liveInfo = ""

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
        // si parte dagli ultimi valori salvati; senza nessuna prova, da un ritmo tipico modificabile
        baseline = store.baseline ?: Baseline.manual(DEFAULT_RR, null)
        rec = Recorder(this)
        sound = SoundEngine().apply {
            guideEnabled = store.guideTone
            guideSound = GuideSound.of(store.guideSound)
        }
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
            startInfo = label("", 15f).apply { typeface = Fonts.light }
            addView(startInfo)
            addView(button("Cambia il ritmo di partenza", primary = false) { editStart() })
            lastTestBtn = button("Usa i valori dell'ultima prova", primary = false) {
                lastTest()?.let { this@BiofeedbackActivity.baseline = it; store.baseline = it; refreshStart() }
            }
            addView(lastTestBtn)
            addView(screenHint())
        }
        col.addView(howTo)
        startBtn = button("Avvia") { if (state == State.SETTLE || state == State.RUN) end(false) else begin() }
        col.addView(startBtn)
        pacerView = if (store.visual == "frattale") FractalView(this) else PacerView(this)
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
        // a fine sessione: una frase semplice e un grafico, i numeri tecnici solo a richiesta
        resultCard = card().apply { visibility = View.GONE }
        resultText = label("", 17f).apply { typeface = Fonts.light }
        resultChart = LineChartView(this).apply {
            yUnit = "resp/min"
            xFormat = { "${fmt(it, 0)} min" }
            tooltipX = { "minuto ${fmt(it, 1)}" }
        }
        resultCard.addView(resultText)
        resultCard.addView(resultChart)
        resultCard.addView(muted(
            "La linea \"tu\" mostra il ritmo del tuo respiro durante il training, " +
                "la linea \"guida\" il ritmo proposto. Se scendono, il respiro si è calmato.", 12f
        ))
        col.addView(resultCard)
        report = label("", 14f).apply { visibility = View.GONE }
        detailsBtn = button("Dettagli", primary = false) {
            val show = report.visibility != View.VISIBLE
            report.visibility = if (show) View.VISIBLE else View.GONE
            detailsBtn.text = if (show) "Nascondi i dettagli" else "Dettagli"
        }.apply { visibility = View.GONE }
        col.addView(detailsBtn)
        col.addView(report)
        homeBtn = button("Torna alla pagina iniziale", primary = false) { finish() }
        col.addView(homeBtn)
        col.addView(button("I tuoi progressi", primary = false) {
            startActivity(android.content.Intent(this, HistoryActivity::class.java))
        })
        pacerView.set(null, "Premi Avvia")
        refreshStart()
        if (!rec.available) {
            status.text = "Questo telefono non ha l'accelerometro."
            startBtn.isEnabled = false
        }
    }

    private fun lastTest(): Baseline? = store.tests().lastOrNull { !it.manual }

    /** Da dove parte la guida, in parole semplici. */
    private fun refreshStart() {
        val b = baseline
        val from = when {
            b.manual && store.baseline == null -> "un ritmo tipico (non hai ancora fatto la prova: puoi cambiarlo qui sotto)"
            b.manual -> "il ritmo che hai scelto"
            else -> "la tua ultima prova, del ${dateText(b.date)}"
        }
        startInfo.text = "La guida parte da ${fmt(b.rr)} respiri al minuto ($from) " +
            "e rallenta poco alla volta fino a ${fmt(minOf(store.finalRr, b.rr))}. " +
            "Quando ci riesci senti la musica. Dura ${store.sessionMinutes} minuti."
        val last = lastTest()
        lastTestBtn.visibility = if (b.manual && last != null) View.VISIBLE else View.GONE
        last?.let { lastTestBtn.text = "Usa i valori dell'ultima prova (${fmt(it.rr)})" }
    }

    /** Ritmo di partenza scelto a mano, senza rifare la prova. */
    private fun editStart() {
        var rr = baseline.rr
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(muted("Respiri al minuto da cui parte la guida. Le durate di inspirazione, " +
                "espirazione e pause seguono le proporzioni della tua ultima prova.", 14f))
            addView(stepper("Partenza", rr, 4.0, 20.0, 0.5, { fmt(it) }) { rr = it })
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Ritmo di partenza")
            .setView(box)
            .setPositiveButton("Usa questo") { _, _ ->
                baseline = Baseline.manual(rr, lastTest() ?: baseline)
                store.baseline = baseline
                refreshStart()
            }
            .setNegativeButton("Annulla", null)
            .show()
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
        resultCard.visibility = View.GONE
        detailsBtn.visibility = View.GONE
        report.visibility = View.GONE
        traceMin.clear(); traceRr.clear(); traceGuide.clear()
        explained = false; halfSaid = false; lastMinuteSaid = false
        liveStatus = Prompt.SETTLE.text; liveYou = ""; liveInfo = ""
        Live.reset()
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
                if (!explained && t >= EXPLAIN_AT && state == State.SETTLE) {
                    explained = true
                    speaker.say(Prompt.GUIDE_HOWTO)
                }
                val rem = (SETTLE_SEC - t).coerceAtLeast(0.0).toInt()
                status.text = "Mettiti comodo e respira come sempre."
                pacerView.set(null, "La guida parte tra $rem s")
                if (state == State.SETTLE) Live.publish(
                    "training", "Training", status.text.toString(),
                    caption = "La guida parte tra $rem s", force = false
                )
            }
            State.RUN -> {
                val p = pacer!!
                val st = p.state(t)
                sound.setGuide(true, st.level, st.phase == Phase.INHALE || st.phase == Phase.EXHALE)
                pacerView.set(st, "un respiro ogni ${fmt(st.pattern.ttot, 1)} s")
                Live.publish(
                    "training", "Training", liveStatus, pacer = st, visual = store.visual,
                    caption = "un respiro ogni ${fmt(st.pattern.ttot, 1)} s",
                    guide = fmt(coach!!.level), you = liveYou, info = liveInfo, force = false
                )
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
                val events = c.onBreath(cy.ttot, cy.end)
                // se nello stesso respiro si raggiunge l'obiettivo, si dice solo "Obiettivo raggiunto"
                // (altrimenti "Rallentiamo" verrebbe troncata subito)
                val goal = events.any { it.type == CoachEventType.FINAL_REACHED }
                for (ev in events) when (ev.type) {
                    CoachEventType.ON_TARGET -> reward?.onTarget(ev.value.toInt())
                    CoachEventType.REDUCTION -> reward?.reduction()
                    CoachEventType.LEVEL_UP -> {
                        pacer!!.setRate(ev.value)
                        reward?.levelUp()
                        if (!goal) speaker.say(Prompt.SLOWER)
                    }
                    CoachEventType.FOLLOW -> {
                        // la persona era già più lenta: la guida la segue
                        pacer!!.setRate(ev.value)
                        reward?.levelUp()
                        if (!goal) speaker.say(Prompt.SLOWER)
                    }
                    CoachEventType.FINAL_REACHED -> speaker.say(Prompt.GOAL)
                }
                traceMin.add((cy.end - runFrom) / 60.0)
                traceRr.add(cy.rr)
                traceGuide.add(c.level)
            }
            chart.setData(a.t, a.signal, a.cycles)
            chart.setGuide(gT, gL)
            Live.publishTrace(a.t, a.signal, a.cycles, gT, gL, 40.0)
        }
        val rem = (sessionSec - el).coerceAtLeast(0.0).toInt()
        status.text = "Tempo rimanente %d:%02d".format(rem / 60, rem % 60)
        val meas = c.rollingRr
        guideValue.text = fmt(c.level)
        yourValue.text = if (meas.isNaN()) "–" else fmt(meas)
        info.text = "Respiri a ritmo: ${c.onTargetCount} su ${c.breaths}"
        liveStatus = status.text.toString()
        liveYou = yourValue.text.toString().takeIf { it != "–" } ?: ""
        liveInfo = info.text.toString()
        // indicazioni a voce per chi tiene gli occhi chiusi
        if (!halfSaid && el >= sessionSec / 2 && sessionSec >= 240) {
            halfSaid = true
            speaker.say(Prompt.HALF)
        }
        if (!lastMinuteSaid && sessionSec - el <= 60 && sessionSec >= 180) {
            lastMinuteSaid = true
            speaker.say(Prompt.LAST_MINUTE)
        }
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
            Live.publish("fine", "Training", status.text.toString())
            return
        }
        sound.bell()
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

        val verdict = showResult(endRr)
        speaker.sayAll(listOf((if (complete) Prompt.SESSION_DONE else Prompt.STOPPED).line(), verdict.line()))
        Live.publish("fine", "Training", if (complete) "Training finito." else "Training interrotto.", result = resultText.text.toString())
        report.text = "RISULTATO DELLA SESSIONE\n" +
            "Durata: ${fmt(dur / 60)} min, respiri misurati: ${c.breaths}\n" +
            "Frequenza di partenza della guida: ${fmt(startRr)} atti/min (prova: ${fmt(baseline.rr)})\n" +
            "Guida più lenta raggiunta: ${fmt(c.lowestLevel)} atti/min\n" +
            "Tua frequenza negli ultimi 2 minuti: ${if (endRr.isNaN()) "–" else fmt(endRr)} atti/min\n" +
            "Respiri a ritmo con la guida: ${fmt(onPct, 0)}%\n\n" +
            "File salvati in ${dir.absolutePath}"
    }

    /** Grafico e frase semplice di fine sessione; restituisce la frase da dire a voce. */
    private fun showResult(endRr: Double): Prompt {
        val n = traceRr.size
        resultCard.visibility = View.VISIBLE
        detailsBtn.visibility = View.VISIBLE
        if (n < 2) {
            resultText.text = "Il training è stato troppo breve per vedere com'è andata. La prossima volta prova a restare almeno qualche minuto."
            resultChart.series = emptyList()
            return Prompt.RESULT_SHORT
        }
        // ritmo "tu": mediana degli ultimi 3 respiri, per una linea più leggibile
        val smooth = DoubleArray(n) { i ->
            val a = maxOf(0, i - 2)
            median((a..i).map { traceRr[it] })
        }
        val xs = traceMin.data.copyOf(n)
        resultChart.series = listOf(
            Series("guida", xs, traceGuide.data.copyOf(n), ChartColors.guide, dashed = true, dots = false, step = true),
            Series("tu", xs, smooth, ChartColors.you, dots = false)
        )
        Live.publishResult(xs, traceGuide.data.copyOf(n), smooth)
        val first = median((0 until minOf(3, n)).map { traceRr[it] })
        val last = if (!endRr.isNaN()) endRr else smooth.last()
        val c = coach!!
        val sb = StringBuilder()
        sb.append(
            when {
                first - last >= 0.5 -> "Hai iniziato a ${fmt(first)} respiri al minuto e hai finito a ${fmt(last)}: il tuo respiro si è calmato."
                last - first >= 0.5 -> "Hai iniziato a ${fmt(first)} respiri al minuto e hai finito a ${fmt(last)}: oggi il respiro è rimasto un po' veloce. Va bene così, conta la costanza."
                else -> "Il tuo ritmo è rimasto stabile, intorno a ${fmt(last)} respiri al minuto."
            }
        )
        if (c.breaths > 0) sb.append("\nHai seguito la guida in ${c.onTargetCount} respiri su ${c.breaths}.")
        resultText.text = sb.toString()
        return when {
            first - last >= 0.5 -> Prompt.RESULT_CALMER
            last - first >= 0.5 -> Prompt.RESULT_FASTER
            else -> Prompt.RESULT_STABLE
        }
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
        const val DEFAULT_RR = 12.0
        const val EXPLAIN_AT = 6.0 // dopo "Mettiti comodo...", la spiegazione della guida
    }
}
