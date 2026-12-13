package it.respiro.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var baselineText: TextView
    private lateinit var historyText: TextView
    private lateinit var feedbackBtn: android.widget.Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val col = column()
        col.addView(label("Respiro", 26f, true))
        col.addView(label(
            "Due passi:\n" +
                "1. Analisi: l'app ascolta il tuo respiro abituale. Tu respiri come sempre.\n" +
                "2. Biofeedback: un suono ti guida a rallentare il respiro, poco alla volta. " +
                "Quando ci riesci, senti un suono di premio.", 15f
        ))
        col.addView(button("1 · Analisi iniziale") { startActivity(Intent(this, AnalysisActivity::class.java)) })
        feedbackBtn = button("2 · Sessione di biofeedback") { startActivity(Intent(this, BiofeedbackActivity::class.java)) }
        col.addView(feedbackBtn)

        col.addView(label("Valori di partenza", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
        baselineText = label("", 15f)
        col.addView(baselineText)

        col.addView(label("Impostazioni", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
        col.addView(stepper("Durata analisi", store.analysisSeconds.toDouble(), 60.0, 300.0, 30.0,
            { "${it.toInt()} s" }) { store.analysisSeconds = it.toInt() })
        col.addView(stepper("Frequenza obiettivo", store.finalRr, 4.0, 12.0, 0.5,
            { "${fmt(it)}/min" }) { store.finalRr = it })
        col.addView(stepper("Riduzione per livello", store.stepRr, 0.25, 1.0, 0.25,
            { fmt(it, 2) }) { store.stepRr = it })
        col.addView(stepper("Durata sessione", store.sessionMinutes.toDouble(), 3.0, 30.0, 1.0,
            { "${it.toInt()} min" }) { store.sessionMinutes = it.toInt() })
        col.addView(CheckBox(this).apply {
            text = "Tono guida durante il biofeedback"
            isChecked = store.guideTone
            setOnCheckedChangeListener { _, v -> store.guideTone = v }
        })
        col.addView(CheckBox(this).apply {
            text = "Indicazioni vocali"
            isChecked = store.voice
            setOnCheckedChangeListener { _, v -> store.voice = v }
        })

        col.addView(label("Ultime sessioni", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
        historyText = label("", 14f)
        col.addView(historyText)
        col.addView(label("I dati grezzi e i cicli di ogni registrazione sono salvati come CSV in:\n${store.dir().absolutePath}", 12f))
        setContentView(ScrollView(this).apply { addView(col, LinearLayout.LayoutParams(-1, -2)) })
    }

    override fun onResume() {
        super.onResume()
        val b = store.baseline
        feedbackBtn.isEnabled = b != null
        baselineText.text = if (b == null) {
            "Nessuna analisi ancora. Esegui prima l'analisi iniziale."
        } else {
            "Misurati il ${dateText(b.date)} su ${b.cycles} respiri\n" +
                "Frequenza: ${fmt(b.rr)} atti/min (variabilità ${fmt(b.ttotCv * 100, 0)}%)\n" +
                "Ti ${fmt(b.ti, 2)} s · Tp1 ${fmt(b.tp1, 2)} s · Te ${fmt(b.te, 2)} s · Tp2 ${fmt(b.tp2, 2)} s\n" +
                "I:E = 1 : ${fmt(b.ie, 2)}" +
                if (b.orientation == "incerto") "\nInspirazione ed espirazione non distinte con certezza: ripeti l'analisi." else ""
        }
        val a = store.sessions()
        historyText.text = if (a.length() == 0) "Nessuna sessione." else buildString {
            for (i in a.length() - 1 downTo maxOf(0, a.length() - 5)) {
                val o = a.getJSONObject(i)
                val end = if (o.isNull("endRr")) "–" else fmt(o.getDouble("endRr"))
                append("${dateText(o.getLong("date"))}: ${fmt(o.getDouble("baselineRr"))} → $end atti/min, " +
                    "guida fino a ${fmt(o.getDouble("lowestGuideRr"))}, a ritmo ${fmt(o.getDouble("onTargetPct"), 0)}%\n")
            }
        }
    }
}
