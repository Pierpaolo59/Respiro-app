package it.respiro.app

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/** Indirizzo da scrivere nel browser, o il motivo per cui non c'è. */
fun bigScreenStatus(ctx: Context): String {
    val store = Store(ctx)
    if (!store.bigScreen) return "Schermo grande spento."
    val addr = BigScreen.addresses()
    return when {
        !BigScreen.running -> "Non riesco ad attivare lo schermo grande su questo telefono."
        addr.isEmpty() -> "Il telefono non è collegato a una rete Wi-Fi. Collegalo (o attiva il suo hotspot) e torna qui."
        else -> "Sul computer scrivi nel browser:\n" + addr.joinToString("\n")
    }
}

/**
 * Riga per le schermate di prova e training: l'indirizzo da aprire sul PC se lo schermo grande è attivo,
 * altrimenti un pulsante per attivarlo. Visibile prima di premere Avvia.
 */
fun Activity.screenHint(): android.view.View {
    val store = Store(this)
    if (store.bigScreen) BigScreen.start(this)
    return if (store.bigScreen) {
        label("Schermo grande attivo. " + bigScreenStatus(this), 15f).apply { setTextColor(Palette.accent) }
    } else {
        button("Vuoi vedere tutto sul PC o sulla TV?", primary = false) {
            startActivity(android.content.Intent(this, ScreenActivity::class.java))
        }
    }
}

/**
 * Schermo grande, passo per passo: si attiva qui, poi si scrive l'indirizzo nel browser del PC.
 */
class ScreenActivity : Activity() {
    private lateinit var store: Store
    private lateinit var address: TextView
    private lateinit var toggle: android.widget.Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val col = screen()
        col.addView(heading("Schermo grande"))
        col.addView(label(
            "Vedi la guida, il tuo respiro e il risultato su un computer, un tablet o una TV, " +
                "così non devi alzare la testa per guardare il telefono.", 16f
        ).apply { typeface = Fonts.light })

        col.addView(card().apply {
            addView(label("1. Stessa rete", 18f, true))
            addView(label(
                "Collega il telefono e il computer alla stessa rete Wi-Fi di casa. " +
                    "Se non c'è il Wi-Fi, attiva l'hotspot del telefono e collega il computer all'hotspot.", 15f
            ).apply { typeface = Fonts.light })
        })
        col.addView(card().apply {
            addView(label("2. Attiva", 18f, true))
            toggle = button("") { flip() }
            addView(toggle)
        })
        col.addView(card().apply {
            addView(label("3. Scrivi l'indirizzo nel browser del computer", 18f, true))
            address = label("", 22f, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)) }
            addView(address)
            addView(muted(
                "Usa Chrome, Edge, Firefox o Safari. Scrivi l'indirizzo esattamente com'è, " +
                    "con http:// all'inizio e il numero dopo i due punti, nella barra in alto (non nella ricerca di Google).", 14f
            ))
        })
        col.addView(card().apply {
            addView(label("4. Esercitati", 18f, true))
            addView(label(
                "Torna all'app, avvia la prova o il training e appoggia il telefono sull'addome: " +
                    "sul computer vedrai tutto in grande. Il telefono deve restare con l'app aperta.", 15f
            ).apply { typeface = Fonts.light })
        })
        col.addView(card().apply {
            addView(label("Se non si apre", 18f, true))
            addView(label(
                "• Controlla che telefono e computer siano sulla stessa rete Wi-Fi (le reti \"ospiti\" spesso non lo permettono).\n" +
                    "• Controlla di aver scritto l'indirizzo con http:// e non https://.\n" +
                    "• Se il computer chiede di consentire l'accesso alla rete, rispondi sì.\n" +
                    "• Spegni e riaccendi qui \"Schermo grande\": l'indirizzo può cambiare.\n" +
                    "• Sulle reti dell'ufficio o con alcune VPN la pagina può essere bloccata: usa l'hotspot del telefono.", 15f
            ).apply { typeface = Fonts.light })
        })
        col.addView(button("Torna alla pagina iniziale", primary = false) { finish() })
    }

    private fun flip() {
        store.bigScreen = !store.bigScreen
        if (store.bigScreen) BigScreen.start(this) else BigScreen.stop()
        refresh()
    }

    private fun refresh() {
        toggle.text = if (store.bigScreen) "Schermo grande attivo · tocca per spegnere" else "Attiva lo schermo grande"
        address.text = if (store.bigScreen) bigScreenStatus(this).removePrefix("Sul computer scrivi nel browser:\n")
        else "(compare qui dopo il passo 2)"
    }

    override fun onResume() {
        super.onResume()
        if (store.bigScreen) BigScreen.start(this)
        refresh()
    }
}
