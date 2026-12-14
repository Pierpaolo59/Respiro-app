package it.respiro.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.DocumentsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/** Le frasi dell'app. [key] è il nome del file da usare per una registrazione propria. */
enum class Prompt(val key: String, val text: String) {
    SETTLE("comodo", "Mettiti comodo e respira come sempre."),
    DEEP_BREATH("respiro_profondo", "Ultima cosa: fai un respiro profondo."),
    ANALYSIS_DONE("fine_analisi", "Finito. Grazie."),
    STOPPED("interrotto", "Misura interrotta."),
    FOLLOW("segui", "Segui il suono."),
    SLOWER("rallentiamo", "Bene. Rallentiamo un poco."),
    GOAL("obiettivo", "Obiettivo raggiunto. Continua così."),
    EASE("piu_veloce", "Va bene così. Torniamo un po' più veloci."),
    SESSION_DONE("fine_sessione", "Finito. Ottimo lavoro."),
    TEST("prova", "Ciao. Questa è la voce che ti guiderà.")
}

/**
 * Indicazioni vocali.
 * 1. Se l'utente ha scelto una cartella di registrazioni e contiene il file della frase
 *    (es. "segui.mp3"), si usa la voce registrata: è la soluzione più naturale.
 * 2. Altrimenti la sintesi vocale del sistema, con la voce italiana di qualità più alta
 *    disponibile (le voci "di rete" di Google sono molto più naturali di quelle di base),
 *    oppure quella scelta nelle impostazioni; parlata un po' più lenta e più bassa.
 */
class Speaker(private val ctx: Context) : TextToSpeech.OnInitListener {
    private val store = Store(ctx)
    private val tts = TextToSpeech(ctx.applicationContext, this)
    private var ready = false
    private var player: MediaPlayer? = null
    private val recorded = HashMap<String, Uri>()
    var enabled = true

    init {
        loadRecordings()
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val r = tts.setLanguage(Locale.ITALIAN)
        ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        chooseVoice(store.voiceName)
        tts.setSpeechRate(0.85f)
        tts.setPitch(0.95f)
    }

    /** Voci italiane installate, dalla più naturale. */
    fun italianVoices(): List<Voice> = runCatching {
        tts.voices.orEmpty()
            .filter { it.locale.language == "it" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.latency })
    }.getOrDefault(emptyList())

    fun chooseVoice(name: String) {
        if (!ready) return
        val list = italianVoices()
        val v = list.firstOrNull { it.name == name } ?: list.firstOrNull()
        if (v != null) tts.voice = v
    }

    fun currentVoiceName(): String = runCatching { tts.voice?.name ?: "" }.getOrDefault("")

    private fun loadRecordings() {
        recorded.clear()
        val folder = store.voiceFolder
        if (folder.isEmpty()) return
        runCatching {
            val tree = Uri.parse(folder)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            ctx.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val base = name.substringBeforeLast('.').lowercase(Locale.ROOT)
                    recorded[base] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
    }

    /** Quante frasi hanno una registrazione propria. */
    fun recordedCount(): Int = Prompt.values().count { recorded.containsKey(it.key) }

    fun say(p: Prompt) {
        if (!enabled) return
        val uri = recorded[p.key]
        if (uri != null) {
            runCatching {
                player?.release()
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(ctx.applicationContext, uri)
                    prepare()
                    start()
                }
            }.onSuccess { return }
        }
        if (ready) tts.speak(p.text, TextToSpeech.QUEUE_FLUSH, null, p.key)
    }

    fun shutdown() {
        player?.release()
        tts.stop()
        tts.shutdown()
    }
}
