package it.respiro.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var speaker: Speaker
    private lateinit var baselineText: TextView
    private lateinit var voiceText: TextView
    private lateinit var musicText: TextView
    private lateinit var feedbackBtn: android.widget.Button
    private lateinit var screenText: TextView
    private lateinit var soundBtn: android.widget.Button
    private lateinit var visualBtn: android.widget.Button
    private var preview: SoundEngine? = null
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        speaker = Speaker(this)
        val col = screen()
        // nome dell'app con il simbolo di calma accanto
        col.addView(android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.simbolo)
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(64), dp(64))
            })
            addView(heading("MoveBreath", 38f))
        })
        col.addView(muted(
            "1. Prova: l'app ascolta il tuo respiro abituale. Tu respiri come sempre.\n" +
                "2. Biofeedback: un suono ti guida a rallentare il respiro, poco alla volta. " +
                "Quando ci riesci, senti la musica.", 15f
        ))
        col.addView(button("Come funziona", primary = false) { startActivity(Intent(this, HowToActivity::class.java)) })
        col.addView(button("1 · Prova del respiro") { startActivity(Intent(this, AnalysisActivity::class.java)) })
        feedbackBtn = button("2 · Biofeedback") { startActivity(Intent(this, BiofeedbackActivity::class.java)) }
        col.addView(feedbackBtn)
        col.addView(button("3 · I tuoi progressi", primary = false) {
            startActivity(Intent(this, HistoryActivity::class.java))
        })
        col.addView(button("Schermo grande (PC, tablet o TV)", primary = false) {
            startActivity(Intent(this, ScreenActivity::class.java))
        })
        screenText = muted("", 14f).apply { gravity = android.view.Gravity.CENTER }
        col.addView(screenText)

        col.addView(card().apply {
            addView(label("Valori di partenza", 18f, true))
            baselineText = label("", 15f).apply { typeface = Fonts.light }
            addView(baselineText)
        })

        col.addView(card().apply {
            addView(label("Guida", 18f, true))
            addView(stepper("Durata della prova", store.analysisSeconds.toDouble(), 60.0, 300.0, 30.0,
                { "${it.toInt()} s" }) { store.analysisSeconds = it.toInt() })
            addView(stepper("Frequenza obiettivo", store.finalRr, 4.0, 12.0, 0.5,
                { "${fmt(it)}/min" }) { store.finalRr = it })
            addView(stepper("Rallentamento per livello", store.stepRr, 0.25, 1.0, 0.25,
                { fmt(it, 2) }) { store.stepRr = it })
            addView(stepper("Durata della sessione", store.sessionMinutes.toDouble(), 3.0, 30.0, 1.0,
                { "${it.toInt()} min" }) { store.sessionMinutes = it.toInt() })
            addView(checkBox("Suono guida durante il biofeedback", store.guideTone) { store.guideTone = it })
            soundBtn = button("", primary = false) { pickSound() }
            addView(soundBtn)
            visualBtn = button("", primary = false) {
                store.visual = if (store.visual == "frattale") "cerchio" else "frattale"
                refreshGuide()
            }
            addView(visualBtn)
            addView(muted(
                "Tutti i suoni salgono quando inspiri e scendono quando espiri. " +
                    "Il frattale è un'immagine lenta che si apre e si chiude con il respiro, al posto del cerchio.", 12f
            ))
        })

        col.addView(card().apply {
            addView(label("Voce", 18f, true))
            addView(checkBox("Indicazioni vocali", store.voice) { store.voice = it })
            voiceText = muted("", 14f)
            addView(voiceText)
            addView(button("Ascolta la voce", primary = false) { speaker.say(Prompt.TEST) })
            addView(button("Scegli la voce di sintesi (di riserva)", primary = false) { pickVoice() })
            addView(button("Usa frasi registrate da una cartella", primary = false) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
            })
            addView(button("Torna alla voce inclusa", primary = false) {
                store.voiceFolder = ""
                speaker.shutdown()
                speaker = Speaker(this@MainActivity)
                refreshVoice()
            })
            addView(muted(
                "L'app usa già una voce registrata. Per usarne un'altra registra le frasi " +
                    "(una per file, con il nome indicato nell'elenco delle frasi) e mettile in una cartella " +
                    "(formati mp3, m4a, ogg o wav). Le frasi mancanti usano quelle incluse o la voce di sintesi.", 12f
            ))
        })

        col.addView(card().apply {
            addView(label("Musica di premio", 18f, true))
            musicText = muted("", 14f)
            addView(musicText)
            addView(button("Archi (integrati)", primary = false) {
                store.rewardMode = "archi"; refreshMusic()
            })
            addView(button("Scegli un brano dal telefono", primary = false) {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                }
                startActivityForResult(i, REQ_MUSIC)
            })
            addView(muted(
                "Con un brano scelto, la musica cresce dolcemente quando respiri a ritmo con la guida " +
                    "e sfuma quando ti fermi; ogni volta riprende da dove era rimasta.", 12f
            ))
        })

        col.addView(muted("Dati di ogni registrazione (CSV): ${store.dir().absolutePath}", 11f))
    }

    private fun refreshGuide() {
        val g = GuideSound.of(store.guideSound)
        soundBtn.text = "Suono guida: ${g.label}"
        visualBtn.text = "Immagine della guida: " + if (store.visual == "frattale") "frattale" else "cerchio"
    }

    /** Scelta del suono guida: toccandone uno si sente un respiro di prova. */
    private fun pickSound() {
        val all = GuideSound.values()
        val names = all.map { "${it.label}: ${it.hint}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Suono guida (si sente un respiro di prova)")
            .setItems(names) { _, which ->
                store.guideSound = all[which].key
                refreshGuide()
                playPreview(all[which])
            }
            .show()
    }

    /** Un respiro di prova: 3 s inspirazione, 1 s pausa, 4 s espirazione. */
    private fun playPreview(g: GuideSound) {
        ui.removeCallbacksAndMessages(null)
        preview?.stop()
        val s = SoundEngine().apply { guideSound = g }
        preview = s
        s.start()
        val t0 = android.os.SystemClock.uptimeMillis()
        val step = object : Runnable {
            override fun run() {
                val t = (android.os.SystemClock.uptimeMillis() - t0) / 1000.0
                when {
                    t < 3 -> s.setGuide(true, (1 - kotlin.math.cos(Math.PI * t / 3)) / 2, true)
                    t < 4 -> s.setGuide(true, 1.0, false)
                    t < 8 -> s.setGuide(true, (1 + kotlin.math.cos(Math.PI * (t - 4) / 4)) / 2, true)
                    t < 8.5 -> s.setGuide(false, 0.0, false)
                    else -> { s.stop(); if (preview === s) preview = null; return }
                }
                ui.postDelayed(this, 30)
            }
        }
        ui.post(step)
    }

    private fun voiceLabel(v: Voice, i: Int): String {
        val q = when {
            v.quality >= Voice.QUALITY_VERY_HIGH -> "qualità molto alta"
            v.quality >= Voice.QUALITY_HIGH -> "qualità alta"
            else -> "qualità normale"
        }
        val net = if (v.isNetworkConnectionRequired) ", richiede internet" else ""
        return "Voce ${i + 1} ($q$net)"
    }

    private fun pickVoice() {
        val voices = speaker.italianVoices()
        if (voices.isEmpty()) {
            Toast.makeText(this, "Nessuna voce italiana installata. Installa i dati vocali italiani dalle impostazioni di sintesi vocale.", Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
            return
        }
        val names = voices.mapIndexed { i, v -> voiceLabel(v, i) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Scegli la voce (si sente un esempio)")
            .setItems(names) { _, which ->
                store.voiceName = voices[which].name
                speaker.chooseVoice(voices[which].name)
                speaker.saySynth(Prompt.TEST)
                refreshVoice()
            }
            .show()
    }

    @Deprecated("API di Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        when (requestCode) {
            REQ_FOLDER -> {
                store.voiceFolder = uri.toString()
                speaker.shutdown()
                speaker = Speaker(this)
                refreshVoice()
            }
            REQ_MUSIC -> {
                store.rewardMode = "file"
                store.rewardUri = uri.toString()
                store.rewardName = displayName(uri)
                refreshMusic()
            }
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "brano scelto"

    private fun refreshVoice() {
        val rec = speaker.recordedCount()
        val total = allLines().size - 1
        val inApp = speaker.bundledCount()
        voiceText.text = when {
            store.voiceFolder.isNotEmpty() -> "Frasi dalla tua cartella: $rec su $total. Le altre usano le registrazioni incluse."
            inApp >= total -> "Voce registrata inclusa nell'app."
            else -> "Voce registrata per $inApp frasi su $total; le altre con la voce di sintesi."
        }
    }

    private fun refreshMusic() {
        musicText.text = if (store.rewardMode == "file" && store.rewardUri.isNotEmpty()) {
            "In uso: ${store.rewardName}"
        } else {
            "In uso: archi lenti integrati"
        }
    }

    private fun refreshScreen() {
        if (!store.bigScreen) {
            screenText.text = ""
            return
        }
        screenText.text = bigScreenStatus(this)
    }

    override fun onResume() {
        super.onResume()
        if (store.bigScreen) BigScreen.start(this)
        refreshScreen()
        refreshGuide()
        Live.home()
        refreshVoice()
        refreshMusic()
        val b = store.baseline
        baselineText.text = if (b == null) {
            "Nessuna prova ancora. Puoi iniziare dalla prova del respiro, oppure andare subito al biofeedback e scegliere a mano il ritmo di partenza."
        } else if (b.manual) {
            "Ritmo di partenza scelto a mano: ${fmt(b.rr)} respiri al minuto. Si cambia nella schermata del biofeedback."
        } else {
            "Prova del ${dateText(b.date)}, ${b.cycles} respiri\n" +
                "Frequenza ${fmt(b.rr)} atti/min (un respiro ogni ${fmt(60 / b.rr, 1)} s)\n" +
                "Inspirazione ${fmt(b.ti, 1)} s · pausa ${fmt(b.tp1, 1)} s\n" +
                "Espirazione ${fmt(b.te, 1)} s · pausa ${fmt(b.tp2, 1)} s" +
                (if (!b.reliable) "\nPochi respiri validi: se puoi, ripeti la prova." else "") +
                (if (b.orientation == "incerto") "\nInspirazione ed espirazione non distinte con certezza: ripeti la prova." else "")
        }
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacksAndMessages(null)
        preview?.stop(); preview = null
    }

    override fun onDestroy() {
        super.onDestroy()
        speaker.shutdown()
    }

    companion object {
        const val REQ_FOLDER = 1
        const val REQ_MUSIC = 2
    }
}
