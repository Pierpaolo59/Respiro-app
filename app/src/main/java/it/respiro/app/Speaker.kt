package it.respiro.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    SESSION_DONE("fine_sessione", "Finito. Ottimo lavoro."),
    TEST("prova", "Ciao. Questa è la voce che ti guiderà."), // quando si accendono le indicazioni vocali
    // per usare l'app senza guardare lo schermo
    LISTEN("ascolto", "Ora ascolto il tuo respiro. Continua a respirare come sempre."),
    GUIDE_HOWTO("spiega_guida", "Quando il suono sale, inspira. Quando scende, espira. Quando resta fermo, fai una pausa."),
    HALF("meta", "Sei a metà."),
    LAST_MINUTE("ultimo_minuto", "Ultimo minuto."),
    TEST_OK("esito_prova", "La prova è fatta. Il training partirà dal tuo ritmo di oggi."),
    TEST_REPEAT("esito_prova_ripeti", "Ho raccolto pochi dati chiari. Se puoi, ripeti la prova."),
    TEST_NONE("esito_prova_nulla", "Non ho riconosciuto abbastanza respiri. Controlla che il telefono sia appoggiato bene sull'addome e ripeti la prova."),
    RESULT_CALMER("esito_calmo", "Il tuo respiro si è calmato. Ben fatto."),
    RESULT_STABLE("esito_stabile", "Il tuo ritmo è rimasto stabile."),
    RESULT_FASTER("esito_veloce", "Oggi il respiro è rimasto un po' veloce. Va bene così: conta la costanza."),
    RESULT_SHORT("esito_breve", "Il training è stato breve. La prossima volta prova a restare qualche minuto in più.");

    fun line() = Line(key, text)
}

/** Una frase da dire: [key] è il nome del file audio (senza estensione). */
data class Line(val key: String, val text: String)

/** Tutte le frasi che l'app può dire (ognuna ha la sua registrazione in assets/voce). */
fun allLines(): List<Line> = Prompt.values().map { it.line() } + HowTo.lines()

/**
 * Indicazioni vocali: le registrazioni incluse nell'app (assets/voce/<chiave>.mp3).
 * Solo se manca la registrazione, la sintesi vocale del sistema con la voce italiana di qualità
 * più alta disponibile, parlata un po' più lenta e più bassa (durante gli esercizi no: vedi [synthOk]).
 */
class Speaker(private val ctx: Context) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashMap<String, () -> Unit>()
    private var gen = 0
    private val tts = TextToSpeech(ctx.applicationContext, this)
    private var ready = false
    private var player: MediaPlayer? = null
    private val bundled: Set<String> = runCatching {
        ctx.assets.list("voce").orEmpty().map { it.substringBeforeLast('.').lowercase(Locale.ROOT) }.toSet()
    }.getOrDefault(emptySet())
    var enabled = true

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val r = tts.setLanguage(Locale.ITALIAN)
        ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        chooseVoice()
        tts.setSpeechRate(0.85f)
        tts.setPitch(0.95f)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = finished(id)
            @Deprecated("API di TextToSpeech")
            override fun onError(id: String?) = finished(id)
        })
    }

    private fun finished(id: String?) {
        val cb = synchronized(pending) { pending.remove(id ?: return) } ?: return
        main.post(cb)
    }

    /** Voci italiane installate, dalla più naturale. */
    private fun italianVoices(): List<Voice> = runCatching {
        tts.voices.orEmpty()
            .filter { it.locale.language == "it" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.latency })
    }.getOrDefault(emptyList())

    private fun chooseVoice() {
        if (!ready) return
        italianVoices().firstOrNull()?.let { tts.voice = it }
    }

    fun say(p: Prompt) {
        if (!enabled) return
        gen++
        speak(p.line(), null, synthOk())
    }

    /**
     * Durante gli esercizi la voce di sintesi si usa solo se non c'è nessuna voce registrata:
     * mescolare due voci disorienta. Una frase non ancora registrata resta scritta sullo schermo.
     */
    private fun synthOk() = bundled.isEmpty()

    /**
     * Dice le frasi una dopo l'altra, con una breve pausa tra l'una e l'altra.
     * [onLine] riceve l'indice della frase che inizia; [onEnd] arriva alla fine (non se interrotta).
     */
    fun sayAll(lines: List<Line>, synth: Boolean = synthOk(), onLine: (Int) -> Unit = {}, onEnd: () -> Unit = {}) {
        if (!enabled) return
        val my = ++gen
        fun next(i: Int) {
            if (my != gen) return
            if (i >= lines.size) { onEnd(); return }
            onLine(i)
            speak(lines[i], { main.postDelayed({ next(i + 1) }, GAP_MS) }, synth)
        }
        next(0)
    }

    /** Ferma la voce e la lettura in corso. */
    fun stop() {
        gen++
        player?.release(); player = null
        synchronized(pending) { pending.clear() }
        if (ready) tts.stop()
    }

    private fun speak(l: Line, onDone: (() -> Unit)?, synth: Boolean) {
        if (bundled.contains(l.key)) {
            val ok = play(onDone) {
                ctx.assets.openFd("voce/${l.key}.mp3").use { fd ->
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                }
            }
            if (ok) return
        }
        if (!ready || !synth) { onDone?.let { main.postDelayed(it, if (synth) 1500 else 0) }; return }
        val id = "${l.key}#${System.nanoTime()}"
        if (onDone != null) synchronized(pending) { pending[id] = onDone }
        tts.speak(l.text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /** Riproduce una registrazione; false se non si riesce ad aprirla (si userà la sintesi). */
    private fun play(onDone: (() -> Unit)? = null, source: MediaPlayer.() -> Unit): Boolean = runCatching {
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
            if (onDone != null) setOnCompletionListener { onDone() }
            start()
        }
    }.onFailure { player?.release(); player = null }.isSuccess

    companion object {
        const val GAP_MS = 700L
    }

    fun shutdown() {
        gen++
        player?.release()
        tts.stop()
        tts.shutdown()
    }
}
