package it.respiro.app

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView

/** Il testo della scheda "Come funziona": ogni paragrafo è una frase da leggere ad alta voce. */
object HowTo {
    class Section(val title: String, val paragraphs: List<Line>)

    val sections = listOf(
        Section("A cosa serve", listOf(
            Line("cf_01", "MoveBreath ti aiuta a respirare più lentamente e con calma. Un respiro lento e regolare aiuta molte persone a sentirsi più rilassate."),
            Line("cf_02", "Non devi cambiare tutto subito. L'app parte dal tuo modo di respirare e ti accompagna, piano piano, verso un ritmo più lento.")
        )),
        Section("Come funziona", listOf(
            Line("cf_03", "Il telefono, appoggiato sull'addome, sente il movimento del respiro: si alza quando inspiri e si abbassa quando espiri."),
            Line("cf_04", "Prima fai la prova: per qualche minuto respiri come sempre, e l'app misura il tuo ritmo."),
            Line("cf_05", "Poi fai il training: un suono ti guida. Quando sale, inspira. Quando scende, espira. Quando resta fermo, fai una pausa."),
            Line("cf_06", "La guida parte dal tuo ritmo e rallenta poco alla volta. Se respiri già più lentamente, la guida ti segue. Non ti chiede mai di andare più veloce."),
            Line("cf_07", "Quando riesci a seguire la guida senti una musica dolce: è il segnale che stai andando bene.")
        )),
        Section("Come si usa", listOf(
            Line("cf_08", "Sdraiati sulla schiena, in un posto tranquillo. Appoggia il telefono sull'addome, sopra l'ombelico, con lo schermo verso l'alto."),
            Line("cf_09", "Premi Avvia e, se vuoi, chiudi gli occhi. La voce ti dice cosa fare: non serve guardare lo schermo."),
            Line("cf_10", "Fai la prova la prima volta, e poi ogni tanto, per esempio una volta alla settimana. Il training si può fare ogni giorno, anche per pochi minuti."),
            Line("cf_11", "Nella scheda I tuoi progressi trovi i grafici delle prove e dei training, con la data e l'ora. Così vedi se, col tempo, il tuo respiro diventa più lento.")
        )),
        Section("Con uno schermo grande", listOf(
            Line("cf_12", "Se vuoi vedere la guida e il tuo respiro senza alzare la testa, puoi seguirli sul computer o sulla televisione. Il telefono e il computer devono essere collegati alla stessa rete Wi-Fi."),
            Line("cf_13", "Nella schermata della prova o del biofeedback tocca Vuoi vedere tutto sul PC o sulla TV, e segui i passi. Attivalo: sul telefono compare un indirizzo che inizia con http. Scrivilo nella barra del browser del computer, e vedrai tutto in grande.")
        )),
        Section("Attenzione", listOf(
            Line("cf_14", "Se ti gira la testa o senti fastidio, torna a respirare come ti viene naturale. Non forzare mai il respiro.")
        ))
    )

    fun lines(): List<Line> = sections.flatMap { it.paragraphs }
}

/** Scheda "Come funziona": parole semplici, da leggere o da ascoltare. */
class HowToActivity : Activity() {
    private lateinit var speaker: Speaker
    private lateinit var listenBtn: Button
    private val views = ArrayList<TextView>()
    private var reading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        speaker = Speaker(this) // qui la voce è sempre attiva: è l'utente a chiedere di ascoltare
        val col = screen()
        col.addView(heading("Come funziona"))
        listenBtn = button("Ascolta") { if (reading) stopReading() else read(0) }
        col.addView(listenBtn)
        col.addView(muted("Tocca un paragrafo per ascoltarlo da lì.", 13f))
        val all = HowTo.lines()
        for (sec in HowTo.sections) {
            col.addView(card().apply {
                addView(label(sec.title, 19f, true))
                for (p in sec.paragraphs) {
                    val i = all.indexOf(p)
                    val v = label(p.text, 17f).apply {
                        typeface = Fonts.light
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        setOnClickListener { read(i) }
                    }
                    views.add(v)
                    addView(v)
                }
            })
        }
        col.addView(button("Torna alla pagina iniziale", primary = false) { finish() })
    }

    private fun read(from: Int) {
        val all = HowTo.lines()
        reading = true
        listenBtn.text = "Ferma la lettura"
        speaker.sayAll(all.drop(from), synth = true, onLine = { highlight(from + it) }, onEnd = { stopReading() })
    }

    private fun stopReading() {
        speaker.stop()
        reading = false
        listenBtn.text = "Ascolta"
        highlight(-1)
    }

    /** Evidenzia il paragrafo che si sta ascoltando. */
    private fun highlight(i: Int) {
        views.forEachIndexed { k, v ->
            v.background = if (k == i) GradientDrawable().apply {
                cornerRadius = dp(10).toFloat(); setColor(Palette.alpha(Palette.accent, 40))
            } else null
            v.setTextColor(if (k == i || i < 0) Palette.text else Palette.alpha(Palette.text, 170))
        }
    }

    override fun onPause() {
        super.onPause()
        if (reading) stopReading()
    }

    override fun onDestroy() {
        super.onDestroy()
        speaker.shutdown()
    }
}
