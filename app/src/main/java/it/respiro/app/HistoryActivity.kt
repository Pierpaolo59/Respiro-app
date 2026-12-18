package it.respiro.app

import android.app.Activity
import android.os.Bundle
import org.json.JSONObject
import kotlin.math.abs

/**
 * "I tuoi progressi": carica le prove e i training salvati, con data e ora, e mostra
 * con grafici semplici se il respiro è diventato più calmo nel tempo.
 */
class HistoryActivity : Activity() {

    private val dayMs = 86_400_000.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        val tests = store.tests()
        val arr = store.sessions()
        val sessions = (0 until arr.length()).map { arr.getJSONObject(it) }.sortedBy { it.getLong("date") }

        val col = screen()
        col.addView(heading("I tuoi progressi"))

        // 1. la risposta in una frase
        col.addView(card().apply {
            addView(label(summary(tests, sessions), 17f).apply { typeface = Fonts.light })
        })

        // 2. l'ultima prova, in parole semplici
        tests.lastOrNull()?.let { b ->
            col.addView(label("La tua ultima prova", 18f, true).apply { setPadding(0, dp(12), 0, 0) })
            col.addView(card().apply {
                addView(muted(dateText(b.date), 13f))
                addView(label(fmt(b.rr), 48f).apply { typeface = Fonts.thin })
                addView(muted("respiri al minuto: un respiro ogni ${fmt(60 / b.rr, 1)} secondi", 14f))
                addView(label(
                    "Inspiri per ${fmt(b.ti, 1)} s, poi una pausa di ${fmt(b.tp1, 1)} s.\n" +
                        "Espiri per ${fmt(b.te, 1)} s, poi una pausa di ${fmt(b.tp2, 1)} s.\n" +
                        "Respiri misurati: ${b.cycles}." +
                        (if (!b.reliable) "\nPochi respiri chiari: se puoi, ripeti la prova." else ""), 15f
                ).apply { typeface = Fonts.light; setPadding(0, dp(8), 0, 0) })
            })
        }

        // 3. andamento prova dopo prova
        if (tests.size >= 2) {
            col.addView(label("Come cambia il tuo respiro, prova dopo prova", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
            col.addView(muted(
                "Un punto per ogni prova, in ordine. Se la linea scende, a riposo respiri più lentamente: è il progresso che cerchiamo. " +
                    "Tocca un punto per vedere la data.", 13f
            ))
            val xs = DoubleArray(tests.size) { (it + 1).toDouble() }
            col.addView(LineChartView(this).apply {
                series = listOf(Series("prove", xs, tests.map { it.rr }.toDoubleArray(), ChartColors.you))
                yUnit = "resp/min"
                xFormat = ::provaLabel
                tooltipX = { x -> tests.getOrNull(x.toInt() - 1)?.let { "prova ${x.toInt()}, ${dateText(it.date)}" } ?: "" }
            })
            // durata di un respiro: inspirazione ed espirazione (con le pause), per vedere cosa si allunga
            col.addView(muted("Quanto dura ogni respiro (secondi): più alto = respiro più lungo e lento.", 13f).apply { setPadding(0, dp(8), 0, 0) })
            col.addView(LineChartView(this).apply {
                series = listOf(
                    Series("inspirazione", xs, tests.map { it.ti + it.tp1 }.toDoubleArray(), ChartColors.guide, dashed = true),
                    Series("espirazione", xs, tests.map { it.te + it.tp2 }.toDoubleArray(), ChartColors.you)
                )
                yUnit = "s"
                xFormat = ::provaLabel
                tooltipX = { x -> tests.getOrNull(x.toInt() - 1)?.let { "prova ${x.toInt()}, ${dateText(it.date)}" } ?: "" }
            })
        }

        // 4. ogni training: da dove sei partito e dove sei arrivato
        val done = sessions.filter { !it.isNull("endRr") }
        if (done.isNotEmpty()) {
            col.addView(label("I tuoi training", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
            col.addView(muted(
                "Per ogni training: il ritmo all'inizio e quello alla fine. " +
                    "Quando la linea \"fine\" sta sotto \"inizio\", il respiro si è calmato.", 13f
            ))
            val t0 = done.first().getLong("date")
            val xs = done.map { (it.getLong("date") - t0) / dayMs }.toDoubleArray()
            col.addView(LineChartView(this).apply {
                series = listOf(
                    Series("inizio", xs, done.map { startOf(it) }.toDoubleArray(), ChartColors.guide, dashed = true),
                    Series("fine", xs, done.map { it.getDouble("endRr") }.toDoubleArray(), ChartColors.you)
                )
                yUnit = "resp/min"
                xFormat = { dayText((t0 + it * dayMs).toLong()) }
                tooltipX = { dateText((t0 + it * dayMs).toLong()) }
            })
        }

        // 5. elenco con data e ora
        col.addView(label("Elenco", 18f, true).apply { setPadding(0, dp(16), 0, 0) })
        col.addView(card().apply {
            val items = ArrayList<Pair<Long, String>>()
            for (b in tests) items.add(b.date to "Prova: ${fmt(b.rr)} respiri al minuto")
            for (o in sessions) {
                val end = if (o.isNull("endRr")) "–" else fmt(o.getDouble("endRr"))
                val min = o.optDouble("minutes", 0.0)
                items.add(o.getLong("date") to "Training di ${fmt(min, 0)} min: da ${fmt(startOf(o))} a $end respiri al minuto")
            }
            if (items.isEmpty()) addView(muted("Ancora niente. Fai la prova del respiro per iniziare.", 15f))
            for ((d, t) in items.sortedByDescending { it.first }) {
                addView(muted(dateText(d), 12f))
                addView(label(t, 15f).apply { typeface = Fonts.light; setPadding(0, 0, 0, dp(8)) })
            }
        })
        col.addView(button("Torna alla pagina iniziale", primary = false) { finish() })
    }

    /** Etichetta dell'asse: solo sui numeri interi (la metà tra due prove resta vuota). */
    private fun provaLabel(x: Double): String =
        if (abs(x - Math.round(x)) < 0.01) "prova ${Math.round(x)}" else ""

    private fun startOf(o: JSONObject) = o.optDouble("startRr", o.getDouble("baselineRr"))

    private fun summary(tests: List<Baseline>, sessions: List<JSONObject>): String {
        val sb = StringBuilder()
        when {
            tests.isEmpty() -> sb.append("Non hai ancora fatto una prova del respiro. Inizia da lì: serve per misurare il tuo ritmo.")
            tests.size == 1 -> sb.append(
                "Hai fatto una prova: ${fmt(tests[0].rr)} respiri al minuto. " +
                    "Ripetila nei prossimi giorni, sempre a riposo, per vedere se cambia."
            )
            else -> {
                // confronto tra le prime e le ultime prove (media di due, per non dipendere da una sola)
                val k = if (tests.size >= 4) 2 else 1
                val first = tests.take(k).map { it.rr }.average()
                val last = tests.takeLast(k).map { it.rr }.average()
                val diff = last - first
                sb.append(
                    when {
                        diff <= -0.5 -> "Il tuo respiro a riposo è più lento di prima: da ${fmt(first)} a ${fmt(last)} respiri al minuto. È un buon segno di calma."
                        diff >= 0.5 -> "Il tuo respiro a riposo è un po' più veloce di prima: da ${fmt(first)} a ${fmt(last)} respiri al minuto. Può dipendere dalla giornata: continua ad allenarti."
                        else -> "Il tuo respiro a riposo è rimasto simile: circa ${fmt(last)} respiri al minuto."
                    }
                )
            }
        }
        val done = sessions.filter { !it.isNull("endRr") }
        if (done.isNotEmpty()) {
            val drop = done.map { startOf(it) - it.getDouble("endRr") }.average()
            val n = if (done.size == 1) "Durante il training" else "Durante i ${done.size} training"
            sb.append("\n\n")
            sb.append(
                if (drop >= 0.3) "$n il tuo respiro si è calmato in media di ${fmt(drop)} respiri al minuto."
                else if (abs(drop) < 0.3) "$n il tuo ritmo è rimasto in media simile."
                else "$n il ritmo in media non è sceso: prova sessioni più lunghe o un obiettivo più vicino."
            )
        }
        return sb.toString()
    }
}
