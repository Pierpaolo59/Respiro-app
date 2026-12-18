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
 * Indicazioni vocali, in ordine di priorità:
 * 1. una cartella di registrazioni scelta dall'utente nelle impostazioni (es. "segui.m4a");
 * 2. le registrazioni incluse nell'app (assets/voce/<chiave>.mp3), usate per impostazione predefinita;
 * 3. altrimenti la sintesi vocale del sistema, con la voce italiana di qualità più alta
 *    disponibile (le voci "di rete" di Google sono molto più naturali di quelle di base),
 *    oppure quella scelta nelle impostazioni; parlata un po' più lenta e più bassa.
 */
class Speaker(private val ctx: Context) : TextToSpeech.OnInitListener {
    private val store = Store(ctx)
    private val tts = TextToSpeech(ctx.applicationContext, this)
    private var ready = false
    private var player: MediaPlayer? = null
    private val recorded = HashMap<String, Uri>()
    private val bundled: Set<String> = runCatching {
        ctx.assets.list("voce").orEmpty().map { it.substringBeforeLast('.').lowercase(Locale.ROOT) }.toSet()
    }.getOrDefault(emptySet())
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

    /** Quante frasi hanno una registrazione inclusa nell'app. */
    fun bundledCount(): Int = Prompt.values().count { bundled.contains(it.key) }

    fun say(p: Prompt) {
        if (!enabled) return
        recorded[p.key]?.let { uri -> if (play { setDataSource(ctx.applicationContext, uri) }) return }
        if (bundled.contains(p.key)) {
            val ok = play {
                ctx.assets.openFd("voce/${p.key}.mp3").use { fd ->
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                }
            }
            if (ok) return
        }
        if (ready) tts.speak(p.text, TextToSpeech.QUEUE_FLUSH, null, p.key)
    }

    /** Solo la voce di sintesi (per provare la voce di riserva). */
    fun saySynth(p: Prompt) {
        player?.release(); player = null
        if (ready) tts.speak(p.text, TextToSpeech.QUEUE_FLUSH, null, p.key)
    }

    /** Riproduce una registrazione; false se non si riesce ad aprirla (si userà la sintesi). */
    private fun play(source: MediaPlayer.() -> Unit): Boolean = runCatching {
        player?.release()
        player = null
        if (ready) tts.stop()
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            source()
            prepare()
            start()
        }
    }.onFailure { player?.release(); player = null }.isSuccess

    fun shutdown() {
        player?.release()
        tts.stop()
        tts.shutdown()
    }
}
