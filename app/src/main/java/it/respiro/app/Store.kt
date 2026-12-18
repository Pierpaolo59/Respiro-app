package it.respiro.app

import android.content.Context
import it.respiro.app.core.BreathPattern
import it.respiro.app.core.Cycle
import it.respiro.app.core.Summary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Valori di partenza misurati nell'analisi iniziale. */
data class Baseline(
    val date: Long,
    val rr: Double,
    val ti: Double, val tp1: Double, val te: Double, val tp2: Double,
    val ttotCv: Double,
    val ie: Double,
    val duty: Double,
    val pauseIn: Double,
    val pauseOut: Double,
    val cycles: Int,
    val quality: Double,
    val orientation: String = "",  // come è stato riconosciuto l'inizio dell'inspirazione
    val reliable: Boolean = true
) {
    fun pattern() = BreathPattern(ti, tp1, te, tp2)

    /** Valori impostati a mano invece che misurati con la prova. */
    val manual get() = orientation == MANUAL

    fun toJson(): JSONObject = JSONObject()
        .put("date", date).put("rr", rr).put("ti", ti).put("tp1", tp1).put("te", te).put("tp2", tp2)
        .put("ttotCv", ttotCv).put("ie", ie).put("duty", duty).put("pauseIn", pauseIn).put("pauseOut", pauseOut)
        .put("cycles", cycles).put("quality", quality).put("orientation", orientation).put("reliable", reliable)

    companion object {
        fun from(s: Summary, orientation: String, reliable: Boolean) = Baseline(
            System.currentTimeMillis(), s.rr, s.ti.median, s.tp1.median, s.te.median, s.tp2.median,
            s.ttot.cv, s.ieRatio.median, s.duty.median, s.pauseInFraction, s.pauseOutFraction,
            s.validCycles, s.quality, orientation, reliable
        )

        const val MANUAL = "manuale"

        /**
         * Valori di partenza scelti a mano: il ritmo [rr] e, per le fasi, le proporzioni
         * dell'ultima prova [from] (o proporzioni tipiche se non c'è ancora una prova).
         */
        fun manual(rr: Double, from: Baseline?): Baseline {
            val src = from?.pattern() ?: BreathPattern(1.7, 0.2, 2.3, 0.8)
            val f = (60.0 / rr) / src.ttot
            val p = BreathPattern(src.ti * f, src.tp1 * f, src.te * f, src.tp2 * f)
            return Baseline(
                System.currentTimeMillis(), rr, p.ti, p.tp1, p.te, p.tp2,
                from?.ttotCv ?: 0.0, p.te / p.ti, p.ti / p.ttot,
                from?.pauseIn ?: 0.0, from?.pauseOut ?: 0.0, from?.cycles ?: 0, from?.quality ?: 0.0,
                MANUAL, true
            )
        }

        fun fromJson(o: JSONObject) = Baseline(
            o.getLong("date"), o.getDouble("rr"), o.getDouble("ti"), o.getDouble("tp1"), o.getDouble("te"),
            o.getDouble("tp2"), o.getDouble("ttotCv"), o.getDouble("ie"), o.getDouble("duty"),
            o.getDouble("pauseIn"), o.getDouble("pauseOut"), o.getInt("cycles"), o.getDouble("quality"),
            o.optString("orientation", ""), o.optBoolean("reliable", true)
        )
    }
}

class Store(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("respiro", Context.MODE_PRIVATE)

    var analysisSeconds: Int
        get() = p.getInt("analysisSeconds", 120)
        set(v) = p.edit().putInt("analysisSeconds", v).apply()
    var finalRr: Double
        get() = p.getFloat("finalRr", 6f).toDouble()
        set(v) = p.edit().putFloat("finalRr", v.toFloat()).apply()
    var stepRr: Double
        get() = p.getFloat("stepRr", 0.5f).toDouble()
        set(v) = p.edit().putFloat("stepRr", v.toFloat()).apply()
    var sessionMinutes: Int
        get() = p.getInt("sessionMinutes", 10)
        set(v) = p.edit().putInt("sessionMinutes", v).apply()
    var guideTone: Boolean
        get() = p.getBoolean("guideTone", true)
        set(v) = p.edit().putBoolean("guideTone", v).apply()
    var guideSound: String
        get() = p.getString("guideSound", "tono") ?: "tono"
        set(v) = p.edit().putString("guideSound", v).apply()
    /** Immagine della guida: "cerchio" (predefinita) o "frattale". */
    var visual: String
        get() = p.getString("visual", "cerchio") ?: "cerchio"
        set(v) = p.edit().putString("visual", v).apply()
    var bigScreen: Boolean
        get() = p.getBoolean("bigScreen", false)
        set(v) = p.edit().putBoolean("bigScreen", v).apply()
    var voice: Boolean
        get() = p.getBoolean("voice", true)
        set(v) = p.edit().putBoolean("voice", v).apply()

    /** Nome della voce di sintesi scelta (vuoto = la più naturale disponibile). */
    var voiceName: String
        get() = p.getString("voiceName", "") ?: ""
        set(v) = p.edit().putString("voiceName", v).apply()
    /** Cartella con le frasi registrate (URI SAF), vuoto = nessuna. */
    var voiceFolder: String
        get() = p.getString("voiceFolder", "") ?: ""
        set(v) = p.edit().putString("voiceFolder", v).apply()
    /** Musica di premio: "archi" (integrata) oppure "file". */
    var rewardMode: String
        get() = p.getString("rewardMode", "archi") ?: "archi"
        set(v) = p.edit().putString("rewardMode", v).apply()
    var rewardUri: String
        get() = p.getString("rewardUri", "") ?: ""
        set(v) = p.edit().putString("rewardUri", v).apply()
    var rewardName: String
        get() = p.getString("rewardName", "") ?: ""
        set(v) = p.edit().putString("rewardName", v).apply()

    var baseline: Baseline?
        get() = p.getString("baseline", null)?.let { runCatching { Baseline.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = p.edit().putString("baseline", v?.toJson()?.toString()).apply()

    fun addSession(o: JSONObject) {
        val a = sessions()
        a.put(o)
        while (a.length() > 50) a.remove(0)
        p.edit().putString("sessions", a.toString()).apply()
    }

    /** Storico delle prove del respiro (valori di partenza di ogni prova). */
    fun addTest(b: Baseline) {
        val a = runCatching { JSONArray(p.getString("tests", "[]")) }.getOrDefault(JSONArray())
        a.put(b.toJson())
        while (a.length() > 200) a.remove(0)
        p.edit().putString("tests", a.toString()).apply()
    }

    fun tests(): List<Baseline> {
        val a = runCatching { JSONArray(p.getString("tests", "[]")) }.getOrDefault(JSONArray())
        val out = ArrayList<Baseline>()
        for (i in 0 until a.length()) runCatching { out.add(Baseline.fromJson(a.getJSONObject(i))) }
        // prove fatte prima dello storico: c'è almeno l'ultima
        if (out.isEmpty()) baseline?.takeIf { !it.manual }?.let { out.add(it) }
        return out.sortedBy { it.date }
    }

    fun sessions(): JSONArray = runCatching { JSONArray(p.getString("sessions", "[]")) }.getOrDefault(JSONArray())

    fun dir(): File = (ctx.getExternalFilesDir(null) ?: ctx.filesDir).also { it.mkdirs() }

    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun writeCycles(file: File, cycles: List<Cycle>, t0: Double = 0.0) {
        file.bufferedWriter().use { w ->
            w.write("inizio_s,Ti_s,Tp1_s,Te_s,Tp2_s,Ttot_s,frequenza_atti_min,ampiezza,valido\n")
            for (c in cycles) {
                w.write(
                    "%.2f,%.3f,%.3f,%.3f,%.3f,%.3f,%.2f,%.3f,%d\n".format(
                        Locale.US, c.onset - t0, c.ti, c.tp1, c.te, c.tp2, c.ttot, c.rr, c.amplitude, if (c.valid) 1 else 0
                    )
                )
            }
        }
    }
}

fun fmt(v: Double, d: Int = 1): String = "%.${d}f".format(v)
fun dayText(ms: Long): String = SimpleDateFormat("d/M", Locale.ITALIAN).format(Date(ms))
fun dateText(ms: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ITALIAN).format(Date(ms))
